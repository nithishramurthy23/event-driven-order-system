# Event-Driven Order System

An order system split into small Spring Boot services that talk to each other through Kafka.
Placing an order kicks off a **saga**: stock gets reserved, payment gets charged, and if anything fails along the way the earlier steps are undone.

I built this to properly understand the problems you hit once one database transaction isn't enough anymore: keeping services consistent, not losing messages, not processing them twice, and not falling over when a dependency is slow.

**Stack:** Java 21 · Spring Boot 3.5 · Spring Cloud Gateway · Apache Kafka (KRaft) · PostgreSQL (one per service) · Flyway · Resilience4j · Micrometer + Prometheus + Grafana · JUnit 5 + Testcontainers · Docker Compose · GitHub Actions

---

## What it does

```
POST /api/orders  ->  order is PENDING  ->  inventory reserves stock  ->  payment charges card  ->  order is CONFIRMED
                                                    |                              |
                                            out of stock?                  card declined?
                                                    v                              v
                                           order CANCELLED          stock released, order CANCELLED
```

Three outcomes, and you can trigger each one on purpose:

| You order... | What happens | Final status |
|---|---|---|
| A laptop for 899 | stock reserved, payment ok | `CONFIRMED` |
| A keyboard (0 in stock) | inventory says no | `CANCELLED` ("Not enough stock...") |
| 3 monitors for 7500 | stock reserved, payment declined (over the 5000 limit), **stock released again** | `CANCELLED` ("Card declined...") |

`./scripts/demo.sh` runs all three for you.

---

## Architecture

```mermaid
flowchart LR
    client([Client]) -->|HTTP| gw[API Gateway<br/>:8080]

    gw -->|/api/orders| order[Order Service<br/>saga orchestrator<br/>:8081]
    gw -->|/api/inventory| inv[Inventory Service<br/>:8082]
    gw -->|/api/payments| pay[Payment Service<br/>:8083]

    order --- odb[(orders DB)]
    inv --- idb[(inventory DB)]
    pay --- pdb[(payments DB)]

    order -- "inventory.commands" --> kafka{{Kafka}}
    order -- "payment.commands" --> kafka
    order -- "order.events" --> kafka
    kafka -- "inventory.commands<br/>order.events" --> inv
    kafka -- "payment.commands" --> pay
    inv -- "inventory.events" --> kafka
    pay -- "payment.events" --> kafka
    kafka -- "inventory.events<br/>payment.events" --> order

    pay -.->|retry + circuit breaker| provider[Payment Provider<br/>fake]

    prom[Prometheus] -.->|scrape /actuator/prometheus| order & inv & pay & gw
    graf[Grafana] -.-> prom
```

### How a single order flows

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant O as Order Service
    participant K as Kafka
    participant I as Inventory Service
    participant P as Payment Service

    C->>O: POST /api/orders (Idempotency-Key)
    Note over O: one DB transaction:<br/>save order PENDING<br/>+ ReserveStockCommand in outbox
    O-->>C: 202 Accepted (PENDING)
    O->>K: outbox publisher sends ReserveStockCommand
    K->>I: ReserveStockCommand
    Note over I: reserve all lines or none<br/>+ StockReservedEvent in outbox
    I->>K: StockReservedEvent
    K->>O: StockReservedEvent
    Note over O: order -> STOCK_RESERVED<br/>+ ChargePaymentCommand in outbox
    O->>K: ChargePaymentCommand
    K->>P: ChargePaymentCommand
    Note over P: call provider (retry, circuit breaker)<br/>+ PaymentCompletedEvent in outbox
    P->>K: PaymentCompletedEvent
    K->>O: PaymentCompletedEvent
    Note over O: order -> CONFIRMED<br/>+ OrderConfirmedEvent in outbox
    O->>K: OrderConfirmedEvent
    K->>I: OrderConfirmedEvent (reserved stock becomes sold)
    C->>O: GET /api/orders/{id}
    O-->>C: CONFIRMED
```

### The services

| Module | What it owns | Listens to | Publishes to |
|---|---|---|---|
| `api-gateway` | routing, circuit breaker per route, request ids | | |
| `order-service` | orders, the saga | `inventory.events`, `payment.events` | `inventory.commands`, `payment.commands`, `order.events` |
| `inventory-service` | stock levels, reservations | `inventory.commands`, `order.events` | `inventory.events` |
| `payment-service` | payments, the provider call | `payment.commands` | `payment.events` |
| `shared-messaging` | event records, outbox, inbox, Kafka error handling (a library, not a service) | | |

---

## The patterns, and why each one is here

Each of these has its own doc in [`docs/`](docs/README.md) with the full explanation. There's also a single 32-page guide with diagrams and code snippets: [PDF](docs/guide/Event-Driven-Order-System-Guide.pdf) · [Word](docs/guide/Event-Driven-Order-System-Guide.docx).

**Saga (orchestrated)** ([docs/03](docs/03-saga-pattern.md))
You can't have one ACID transaction across three databases. So the order is split into local steps, and each step that can be undone has a compensating action (reserve stock ↔ release stock). The order service is the orchestrator: it's the one place that decides what happens next. See [`OrderSaga.java`](order-service/src/main/java/com/ordersystem/order/saga/OrderSaga.java).

**Transactional outbox** ([docs/04](docs/04-outbox-pattern.md))
Saving to Postgres and sending to Kafka are two separate systems. If you do both directly, one can succeed while the other fails, and the services end up disagreeing. Instead every service writes its outgoing message into an `outbox_messages` table **in the same transaction** as the business change. A background publisher sends those rows to Kafka. Multiple instances can run safely thanks to `FOR UPDATE SKIP LOCKED`. See [`OutboxPublisher.java`](shared-messaging/src/main/java/com/ordersystem/shared/outbox/OutboxPublisher.java).

**Idempotency, at two levels** ([docs/05](docs/05-idempotency.md))
- *HTTP:* `POST /api/orders` requires an `Idempotency-Key` header. Retry with the same key and you get the same order back, not a second one. Same key with a different body is rejected with 422.
- *Messaging:* Kafka is at-least-once, so duplicates will happen. Every consumer records the message id in a `processed_messages` table (`INSERT ... ON CONFLICT DO NOTHING`) in the same transaction as its work. Duplicates get skipped.

**Resilience4j** ([docs/06](docs/06-resilience.md))
The payment service calls an external provider (faked here, with configurable random failures). That call has a **retry** for transient errors and a **circuit breaker** that stops calling the provider when it's clearly down. A decline is a business answer, so it's never retried. The gateway has its own circuit breaker + timeout per route, and returns a clean 503 when a service is down.

**Dead letter topics**
If a message keeps failing after ~15s of exponential backoff, it goes to `<topic>-dlt` instead of blocking the partition or being silently dropped.

**Observability** ([docs/07](docs/07-observability.md))
Every service exposes Prometheus metrics, including custom ones: orders placed, saga outcomes by failed step, outbox backlog, payments by result. Grafana comes with a dashboard already set up.

![Grafana dashboard](docs/images/grafana-dashboard.png)

---

## Running it

You need Docker. That's it (Java 21 only if you want to run things outside Docker).

```bash
git clone <this repo>
cd event-driven-order-system

docker compose up --build -d     # first build takes a few minutes (Maven downloads)
./scripts/demo.sh                # places 3 orders and shows how each one ends
```

Then have a look around:

| What | Where |
|---|---|
| API (through the gateway) | http://localhost:8080/api/orders , /api/inventory , /api/payments/order/{orderId} |
| Kafka UI (see every message) | http://localhost:8090 |
| Grafana dashboard | http://localhost:3000 (no login) |
| Prometheus | http://localhost:9090 |

Place an order by hand:

```bash
curl -i -X POST localhost:8080/api/orders \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: $(uuidgen)" \
  -d '{"customerId":"me","items":[{"sku":"PHONE-001","quantity":2,"unitPrice":300}]}'
```

Full walkthrough including how to break things on purpose: [docs/02-running-it-locally.md](docs/02-running-it-locally.md).

### Tests

```bash
./mvnw verify
```

28 tests. The integration tests spin up real Postgres and Kafka containers with Testcontainers (Docker needs to be running). No H2, no embedded Kafka, because the outbox relies on Postgres-only SQL and I want the tests to hit the real thing. More in [docs/08-testing.md](docs/08-testing.md).

---

## Trade-offs I made (and what I'd do differently at scale)

I'd rather be upfront about these than pretend the design is perfect.

- **Orchestration over choreography.** One service knows the whole flow, which is easy to read and debug. The cost is that the order service is coupled to the steps. With 10+ steps or many teams I'd think harder about this. Details in docs/03.
- **Polling outbox instead of CDC (Debezium).** Polling every 500ms is simple and has no extra infrastructure, but adds a bit of latency and DB load. Debezium reads the Postgres WAL instead and is the better choice at high volume.
- **At-least-once, not exactly-once.** True exactly-once across a database and Kafka isn't really achievable. At-least-once delivery + idempotent consumers gives the same end result and is what most real systems do.
- **The payment provider call is inside the DB transaction.** Simple, but a slow provider holds a DB connection. At scale I'd save a `PENDING` payment, commit, call the provider, then record the result in a second transaction.
- **Provider down = payment failed.** When retries are used up or the circuit is open, I fail the payment, which cancels the order. The alternative is to leave the message for later retry, which keeps the order alive but leaves the customer waiting with no answer. For a shop, a quick "try again" felt better.
- **No saga timeout yet.** If the inventory service is down for an hour, the order sits in `PENDING` for an hour. A scheduled job that cancels orders stuck longer than N minutes is the obvious next step.
- **Prices come from the client.** In a real shop they'd come from a catalog service. Kept it this way so the project stays focused on the saga.
- **Shared library for messaging.** It avoids copying the outbox code three times, but every service now depends on the same jar. That's fine in one repo. With separate teams I'd version it carefully or publish only the event schemas (e.g. Avro + Schema Registry).
- **One Kafka broker, replication factor 1.** Fine for local dev. Production would be 3+ brokers with `min.insync.replicas=2`.

## What I'd add next

- Saga timeout job for stuck orders
- Distributed tracing (OpenTelemetry + Tempo/Jaeger) so one order can be followed across all services
- Schema Registry with Avro/Protobuf instead of plain JSON
- Debezium-based outbox
- A notification service listening on `order.events`
- Kubernetes manifests / Helm chart

---

## Project layout

```
.
├── api-gateway/          Spring Cloud Gateway: routes, circuit breakers, fallback
├── order-service/        REST API + saga orchestrator
├── inventory-service/    stock + reservations
├── payment-service/      payments + Resilience4j around the provider
├── shared-messaging/     event records, outbox, inbox, Kafka config (+ test helpers)
├── infra/                Prometheus config, Grafana datasource + dashboard
├── scripts/demo.sh       runs the three saga outcomes
├── docs/                 step-by-step guides (start at docs/README.md)
├── docker-compose.yml    the whole system in one command
└── Dockerfile            one multi-stage Dockerfile for every service
```
