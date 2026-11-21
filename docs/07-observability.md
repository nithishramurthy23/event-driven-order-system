# 07. Observability

When a request goes through four services and five Kafka topics, "it's broken" isn't enough to go on. You need to see what's happening.

## How metrics get from the code to Grafana

```
your code ──> Micrometer ──> /actuator/prometheus ──> Prometheus (scrapes every 5s) ──> Grafana
```

1. **Micrometer** is the metrics library built into Spring Boot. Think of it as SLF4J, but for metrics.
2. **Actuator** exposes everything at `/actuator/prometheus` in the text format Prometheus understands. Try it: `curl localhost:8081/actuator/prometheus | grep orders_`
3. **Prometheus** pulls from each service every 5 seconds and stores the numbers as time series. Config: `infra/prometheus/prometheus.yml`.
4. **Grafana** queries Prometheus and draws the charts. The datasource and dashboard are provisioned from `infra/grafana/`, so they're there the moment Grafana starts.

## What you get for free

Spring Boot + Micrometer already give you:
- `http_server_requests_seconds`: latency and count per endpoint and status code
- JVM memory, GC, threads
- HikariCP connection pool stats
- `spring_kafka_listener_seconds`: how long each Kafka listener call takes
- Resilience4j: circuit breaker state, retry counts, failure rates

## Custom metrics I added

| Metric (as Prometheus sees it) | Type | Where | What it tells you |
|---|---|---|---|
| `orders_placed_total` | counter | OrderService | new orders accepted |
| `saga_outcomes_total{outcome, failed_step}` | counter | OrderSaga | how sagas end, and at which step they failed |
| `payments_processed_total{status}` | counter | PaymentService | completed vs failed payments |
| `outbox_pending_messages{application}` | gauge | OutboxPublisher | messages saved but not yet sent to Kafka |

A **counter** only goes up (you look at its rate). A **gauge** is a current value that can go up and down.

Every metric also has an `application` label (set in `application.yml` under `management.metrics.tags`) so you can tell services apart.

Naming note: in Java I write `orders.placed`, Micrometer turns it into `orders_placed_total` for Prometheus.

## The dashboard

Grafana → Dashboards → Order System → "Order System - Saga Overview".

| Panel | Query | What healthy looks like |
|---|---|---|
| Orders placed | `sum(rate(orders_placed_total[1m])) * 60` | follows your traffic |
| Saga outcomes | `sum by (outcome, failed_step) (rate(saga_outcomes_total[1m])) * 60` | mostly `confirmed` |
| Outbox backlog | `outbox_pending_messages` | ~0. Rising = Kafka problem |
| Payments by result | `sum by (status) (rate(payments_processed_total[1m])) * 60` | mostly `completed` |
| Circuit breaker | `resilience4j_circuitbreaker_state{name="paymentProvider"}` | `closed` = 1 |
| HTTP p95 latency | `histogram_quantile(0.95, ...)` | low and flat |
| Kafka listener time | `spring_kafka_listener_seconds` | payment is higher (it calls the provider) |
| Provider retries | `resilience4j_retry_calls_total` | mostly `successful_without_retry` |

`rate(x[1m])` means "per-second increase over the last minute". Multiplying by 60 gives per minute, which is easier to read.

## What I'd alert on in production

- `outbox_pending_messages > 100 for 5m`: messages are not reaching Kafka
- circuit breaker `open` for more than 1 minute: payment provider is down
- `saga_outcomes_total{failed_step="payment"}` rate spikes: something is wrong with payments
- anything landing in a `-dlt` topic: a message needs a human
- Kafka consumer lag growing: a service can't keep up

## Logs

Each log line includes the service name (`[order-service]`), and the saga logs every step with the order id:

```
Order 2f1c...: stock reserved, asking for payment of 899.00
Order 2f1c...: payment txn_ab12cd34 done, order CONFIRMED
```

So `docker compose logs | grep <order-id>` shows one order's whole journey across all services.

The gateway also adds an `X-Request-Id` header to every request (or keeps the client's). Next step would be **distributed tracing** with OpenTelemetry, which puts a trace id on every HTTP call *and* Kafka message so you can see one order as a single timeline in Jaeger or Tempo.
