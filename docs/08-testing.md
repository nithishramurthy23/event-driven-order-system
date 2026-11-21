# 08. Testing

```bash
./mvnw verify        # everything (needs Docker running for the integration tests)
./mvnw -pl order-service test -Dtest=OrderTest    # just one test class
```

28 tests in total.

## Two kinds of tests

**Unit tests** (`OrderTest`): plain JUnit, no Spring, no Docker. They test the `Order` state machine: total is calculated right, you can't confirm before stock is reserved, final states can't change. They run in milliseconds. Good for pure logic.

**Integration tests** (`*IntegrationTest`): start the real Spring Boot app against a **real Postgres and a real Kafka** running in Docker. Good for everything that involves the database, transactions, or messaging, which in this project is most of the important stuff.

## Why Testcontainers and not H2 / embedded Kafka?

The outbox uses `FOR UPDATE SKIP LOCKED` and the inbox uses `INSERT ... ON CONFLICT DO NOTHING`. H2 doesn't support those the same way. If I tested against H2, the tests could pass while production breaks.

Testcontainers starts actual Docker containers from JUnit, so the tests run against the same Postgres 16 and Kafka 3.9 as docker-compose.

## How the test setup works

Shared helpers live in `shared-messaging/src/test/java` and are packaged as a **test-jar**, so all three services reuse them (see the `test-jar` dependency in each service's `pom.xml`).

[`AbstractIntegrationTest`](../shared-messaging/src/test/java/com/ordersystem/shared/testing/AbstractIntegrationTest.java):

```java
@ServiceConnection
protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

@ServiceConnection
protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1");

static {
    POSTGRES.start();
    KAFKA.start();
}
```

- `@ServiceConnection` (Spring Boot 3.1+) wires the container's random port into `spring.datasource.url` and `spring.kafka.bootstrap-servers` automatically.
- The `static` block starts the containers **once per test run** and shares them across all test classes. Starting containers per class would add ~10s each.
- Flyway runs the real migrations on the test database, so the schema is the real schema.

[`KafkaTestSupport`](../shared-messaging/src/test/java/com/ordersystem/shared/testing/KafkaTestSupport.java) lets the test **play the other services**. It uses plain Kafka clients (not the app's `KafkaTemplate`) so the test doesn't share code with what it's testing.

```java
kafka.send(Topics.INVENTORY_EVENTS, orderId, new StockReservedEvent(orderId));             // pretend to be inventory
ChargePaymentCommand cmd = kafka.await(Topics.PAYMENT_COMMANDS, orderId, ChargePaymentCommand.class);  // what did we send?
```

## How the saga is tested

You don't need all three services running to test the saga. Each service is tested on its own, with the test standing in for the others.

**`OrderSagaIntegrationTest`**, the test is inventory and payment:
- happy path: wait for `ReserveStockCommand` → reply `StockReserved` → wait for `ChargePaymentCommand` (check amount) → reply `PaymentCompleted` → order is `CONFIRMED`
- out of stock: reply `StockRejected` → order is `CANCELLED`, no payment requested
- payment fails: reply `PaymentFailed` → `ReleaseStockCommand` is sent, order is `CANCELLED`
- duplicate: same `StockReserved` message id twice → only one `ChargePaymentCommand`

**`InventoryMessagingIntegrationTest`**, the test is the order service: reserve, reject the whole order if one line is short, unknown SKU, release, commit on confirm, duplicate command.

**`PaymentMessagingIntegrationTest`**: charge, decline, never charge the same order twice.

**`PaymentResilienceIntegrationTest`**: replaces the provider with a Mockito mock (`@MockitoBean`) and proves the Resilience4j config: transient failures are retried, declines are not, and the circuit opens after repeated failures.

**`PlaceOrderIdempotencyIntegrationTest`**: real HTTP calls with `TestRestTemplate`. Same key twice, different body, missing key, invalid body.

**`GatewayFallbackTest`**: points a route at a port with nothing on it and checks the gateway returns a clean 503 and keeps the `X-Request-Id`.

## Async tests: never `Thread.sleep()`

Kafka is async, so "send, then immediately check the DB" would be flaky. Two ways to wait properly:

- `kafka.await(...)` polls the topic until the expected message shows up (30s max).
- Awaitility for DB state: `await().atMost(10, SECONDS).until(() -> statusOf(orderId) == CONFIRMED);`

Both return the moment the condition is true, so tests are as fast as the system, and still pass on a slow CI machine.

## Tests share a database

All tests in a service use the same Postgres container. So tests use a fresh random order id each time and compare stock "before vs after" instead of hard-coding `available == 8`. That way test order doesn't matter.

## What I'd add next

- A full end-to-end test that runs all services with docker-compose (Testcontainers' `ComposeContainer`) and checks the demo scenarios.
- Contract tests for the event schemas, so a change to `ChargePaymentCommand` in one service can't silently break another.
- A small load test (Gatling or k6) to see where it breaks.
