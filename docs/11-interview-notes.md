# 11. Interview notes

Questions I'd expect about this project, with the answer I'd give. Practise saying these out loud, in your own words. Don't memorise them word for word.

---

## The 60-second pitch

> "It's an order system split into order, inventory and payment services, each with its own Postgres, talking through Kafka. Placing an order runs an orchestrated saga: reserve stock, charge payment, confirm, and if payment fails the stock reservation is compensated. To make that reliable I used the transactional outbox so a DB change and its message are always saved together, an inbox table so consumers are idempotent under Kafka's at-least-once delivery, and an Idempotency-Key on the API so client retries don't create duplicate orders. The payment call is wrapped in a Resilience4j retry and circuit breaker, failed messages go to dead letter topics, and everything exposes Prometheus metrics with a Grafana dashboard. It's all tested against real Postgres and Kafka using Testcontainers, and runs with one docker compose command."

---

## Design

**Why not just call the services over REST?**
With REST, if inventory is down the order request fails immediately, and the order service has to know about and wait for every downstream service. With Kafka the command waits in the topic until inventory is back, and other services can subscribe to order events later without changing the order service. The cost is that everything is eventually consistent, so the API returns 202 + PENDING and the client polls.

**Why a saga and not a distributed transaction (2PC / XA)?**
2PC needs every participant to support it and holds locks across services while waiting for the coordinator. If the coordinator dies, everyone's stuck holding locks. Kafka doesn't take part in XA anyway. Sagas give up isolation (other requests can see the in-between state, like stock being reserved) in exchange for availability and loose coupling.

**Orchestration or choreography? Why?**
Orchestration. The whole flow is in one class, so it's easy to read, change and debug. The downside is the orchestrator knows about every step. For a short flow with one clear owner, that's the right trade. With many teams and steps, I'd consider choreography or a workflow engine like Temporal.

**Why is payment the last step?**
Because it's the hardest to undo. Releasing reserved stock is just a counter going back up. A refund costs money and confuses customers. You put the step that's hardest to compensate as late as possible.

**What's the difference between a command and an event?**
A command asks one specific service to do something and can be rejected ("ReserveStock"). An event states a fact that already happened ("StockReserved") and anyone can listen. I used separate topics for each to make that clear.

---

## Reliability

**What's the dual write problem and how does the outbox solve it?**
Writing to the DB and to Kafka separately can't be atomic. One can succeed and the other fail. With the outbox I only write to the DB: the business change and the message row in the same transaction. A poller then publishes the rows to Kafka and marks them sent.

**What delivery guarantee does your outbox give?**
At-least-once. If the app crashes after Kafka acks but before the row is marked as published, it's sent again. Consumers handle that by de-duplicating on message id.

**How do you handle duplicate messages?**
Every message has a unique id header. Each consumer inserts that id into a `processed_messages` table with `ON CONFLICT DO NOTHING`, in the same transaction as the work. If the insert affected 0 rows, it's a duplicate, so skip. Because it's the same transaction, a failed handler rolls back the "processed" mark too, so the retry gets another go.

**What if you run two instances of the order service? Won't both publish the same outbox rows?**
The publisher selects with `FOR UPDATE SKIP LOCKED`. Instance A locks its batch, instance B skips those rows and takes the next ones. No duplicates, no blocking.

**How do you keep messages for one order in order?**
The Kafka key is the order id, so they all go to the same partition, and Kafka guarantees order within a partition. The publisher also stops at the first failure in a batch instead of skipping ahead.

**How does the Idempotency-Key work? What about two identical requests at the same time?**
First I look up the key. If it exists, return that order. Otherwise insert. The column has a unique constraint, so if two requests race past the lookup, only one insert wins. The other catches the constraint violation and returns the winner's order. I also store a hash of the body, so reusing a key for a different request gets a 422.

**What happens if two customers buy the last laptop at the same time?**
`InventoryItem` has a `@Version` column. Both read available = 1, the first save wins, the second gets an optimistic lock exception. The Kafka error handler retries it, it now sees 0 available and rejects the order. No overselling.

**What happens if a message can never be processed?**
The error handler retries with exponential backoff for about 15 seconds, then sends it to a dead letter topic (`<topic>-dlt`) so it doesn't block the partition. Messages that obviously can't work (bad JSON, missing headers) skip the retries and go straight to the DLT.

---

## Resilience

**Explain your retry and circuit breaker setup.**
The provider call has a retry (3 attempts, exponential backoff from 200ms) only for `ProviderUnavailableException`. Declines are never retried. Around it is a circuit breaker over the last 10 calls: if 50% fail (with at least 5 calls), it opens for 10 seconds and fails fast with no calls to the provider, then half-opens and lets 2 test calls through.

**Why shouldn't a decline open the circuit?**
The provider is healthy, it just said no. If declines counted, a few customers with empty accounts would cut off payments for everyone.

**Why is `ResilientPaymentClient` a separate class?**
The annotations work through a Spring proxy. A call from within the same class bypasses the proxy, so the annotations would do nothing. Same issue as `@Transactional` self-invocation.

**What does the gateway do when a service is down?**
Each route has its own circuit breaker and a 5s time limit. On failure or timeout it forwards to a fallback that returns a 503 Problem Details response. Since each route has its own breaker, one dead service doesn't affect the others.

---

## Testing

**How do you test the saga without running all services?**
Each service's integration test plays the other services. For the order service, the test reads the commands it sends from Kafka and replies with fake inventory and payment events, then checks the order's final status.

**Why Testcontainers instead of H2?**
The outbox and inbox use Postgres-specific SQL (`SKIP LOCKED`, `ON CONFLICT`). H2 would either fail or behave differently. Testcontainers runs the same Postgres and Kafka versions as production.

**How do you avoid flaky async tests?**
No `Thread.sleep`. The tests poll for the expected Kafka message or use Awaitility to wait for a DB condition, with a timeout. They return as soon as the condition holds.

---

## "What would you change for production?"

Good answers show you know the limits of what you built:

- **Saga timeout**: a job that cancels orders stuck in PENDING too long.
- **CDC (Debezium) instead of polling** for the outbox at high volume.
- **Move the provider call out of the DB transaction** so a slow provider doesn't hold connections.
- **Schema Registry with Avro/Protobuf** so event schema changes are checked for compatibility.
- **Distributed tracing** with OpenTelemetry across HTTP and Kafka.
- **Kafka with 3 brokers**, replication factor 3, `min.insync.replicas=2`.
- **Prices from a catalog service**, not the client.
- **Security**: OAuth2 / JWT at the gateway, mTLS or SASL for Kafka.
- **Kubernetes** with readiness/liveness probes (already exposed via actuator).

---

## Numbers worth knowing for this project

- 4 services + 1 shared library, 5 topics (+ 5 DLTs), 3 partitions each
- Outbox polls every 500ms, batches of 50
- Retry: 3 attempts, 200ms → 400ms
- Circuit breaker: window 10, min 5 calls, 50% threshold, 10s open
- Kafka consumer retry: exponential from 0.5s up to 15s total, then DLT
- 28 tests: 6 unit, 22 integration
