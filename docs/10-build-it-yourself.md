# 10. Build it yourself, step by step

The best way to really own this project is to rebuild it from an empty folder, at least once. This is the order I'd do it in. Each step ends with something you can run and see working before you move on.

Don't copy-paste the whole thing. Type it, break it, fix it. Read the matching doc when you get to each step.

---

### Step 1: one service, no Kafka (1-2 hours)

Goal: `order-service` with `POST /api/orders` and `GET /api/orders/{id}` saving to Postgres.

- Create the parent `pom.xml` with Spring Boot as parent, and the `order-service` module.
- Run just one Postgres: `docker run -p 5433:5432 -e POSTGRES_PASSWORD=orders -e POSTGRES_USER=orders -e POSTGRES_DB=orders postgres:16-alpine`
- Write the `Order` entity with `OrderStatus` and the `stockReserved()/confirm()/cancel()` methods.
- Add Flyway and write `V2__orders.sql` (or V1 for now).
- Write `OrderTest` for the state machine.

✅ Check: you can create and fetch an order with curl.

### Step 2: idempotency key (1 hour)

Read [05-idempotency.md](05-idempotency.md) first.

- Add the `Idempotency-Key` header, the unique column, and the request hash.
- Handle the race with `DataIntegrityViolationException`.

✅ Check: sending the same request twice returns the same order id.

### Step 3: Kafka + the outbox (2-3 hours)

Read [04-outbox-pattern.md](04-outbox-pattern.md) first.

- Add Kafka to a `docker-compose.yml` (just Kafka and Postgres for now).
- Create `shared-messaging` with `Topics`, the event records, `OutboxMessage`, `OutboxWriter`, `OutboxPublisher`.
- In `placeOrder()`, write a `ReserveStockCommand` to the outbox in the same transaction.

✅ Check: place an order, then look at the topic:
```bash
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 --topic inventory.commands --from-beginning --property print.headers=true
```

### Step 4: inventory service (2 hours)

- New module, its own Postgres, `InventoryItem` with `@Version`, `Reservation`, seed data.
- `@KafkaListener` on `inventory.commands`: reserve all or nothing, write `StockReservedEvent` or `StockRejectedEvent` to its outbox.
- Add the inbox (`processed_messages` + `IdempotentConsumer`).

✅ Check: placing an order changes stock in the inventory DB, and an event shows up on `inventory.events`.

### Step 5: the saga (2 hours)

Read [03-saga-pattern.md](03-saga-pattern.md) first.

- `OrderSaga` in the order service, listening to `inventory.events`.
- On `StockReserved` → order `STOCK_RESERVED`, send `ChargePaymentCommand`. On `StockRejected` → cancel.

✅ Check: order a keyboard (0 stock), it ends up `CANCELLED`.

### Step 6: payment service + compensation (2 hours)

- New module, `Payment` entity with unique `order_id`, a `FakePaymentProvider` (start with no random failures).
- Listen on `payment.commands`, publish `PaymentCompleted` / `PaymentFailed`.
- In `OrderSaga`: on `PaymentFailed` → cancel AND send `ReleaseStockCommand`. Handle the release in inventory.
- Publish `OrderConfirmedEvent` and commit reservations in inventory.

✅ Check: the three scenarios from `demo.sh` all work.

### Step 7: Kafka error handling (1 hour)

- `DefaultErrorHandler` with exponential backoff and `DeadLetterPublishingRecoverer`.
- `PoisonMessageException` as not retryable.

✅ Check: send a garbage message to `inventory.commands` with the console producer. It should land in `inventory.commands-dlt`.

### Step 8: Resilience4j (1-2 hours)

Read [06-resilience.md](06-resilience.md) first.

- Add random failures to the fake provider.
- `ResilientPaymentClient` with `@Retry` and `@CircuitBreaker`, config in YAML.
- Write `PaymentResilienceIntegrationTest`.

✅ Check: with failure rate 0.9 you see retries in the logs and the circuit opening.

### Step 9: API gateway (1 hour)

- New module with `spring-cloud-starter-gateway-server-webflux`.
- Three routes, a circuit breaker per route, `FallbackController`, `CorrelationIdFilter`.

✅ Check: stop a service and call it through the gateway, you get a 503 with JSON.

### Step 10: tests with Testcontainers (2-3 hours)

Read [08-testing.md](08-testing.md) first.

- `AbstractIntegrationTest` + `KafkaTestSupport` in the shared test-jar.
- Write the saga tests, one service at a time.

✅ Check: `./mvnw verify` is green.

### Step 11: metrics and dashboards (1-2 hours)

Read [07-observability.md](07-observability.md) first.

- Actuator + Prometheus registry in each service, custom counters and the outbox gauge.
- Prometheus and Grafana in docker-compose, with the provisioning files.

✅ Check: the Grafana dashboard moves when you run `demo.sh`.

### Step 12: Docker + CI (1 hour)

Read [09-docker-and-ci.md](09-docker-and-ci.md) first.

- Multi-stage `Dockerfile`, add the services to docker-compose.
- `.github/workflows/ci.yml`.

✅ Check: `docker compose up --build` from a fresh clone works, and the Actions tab is green.

---

Total: roughly 20 hours spread over a couple of weeks. By the end you'll be able to explain every line, which is exactly what an interviewer will test.
