# Docs

These are my notes for understanding (and explaining) every part of this project.
Read them in order the first time. Later, jump to whatever you need.

| # | Doc | What you'll get out of it |
|---|---|---|
| 01 | [The big picture](01-the-big-picture.md) | Why split into services at all, and what problems that creates |
| 02 | [Running it locally](02-running-it-locally.md) | Start everything, place orders, break things on purpose |
| 03 | [The saga pattern](03-saga-pattern.md) | How an order moves through three services without a shared transaction |
| 04 | [The outbox pattern](04-outbox-pattern.md) | How we never lose a message, even if Kafka is down |
| 05 | [Idempotency](05-idempotency.md) | How we never process the same thing twice (HTTP and Kafka) |
| 06 | [Resilience](06-resilience.md) | Retries, circuit breakers, timeouts, dead letter topics |
| 07 | [Observability](07-observability.md) | Metrics, Prometheus, Grafana, what to look at |
| 08 | [Testing](08-testing.md) | Unit vs integration tests, Testcontainers, how the saga is tested |
| 09 | [Docker and CI](09-docker-and-ci.md) | The Dockerfile, docker-compose, GitHub Actions |
| 10 | [Build it yourself](10-build-it-yourself.md) | The order I'd build this in from scratch, step by step |
| 11 | [Interview notes](11-interview-notes.md) | Questions you'll probably get about this project, and good answers |

Prefer one document? The same material (plus diagrams and code snippets) is in [guide/Event-Driven-Order-System-Guide.pdf](guide/Event-Driven-Order-System-Guide.pdf), also as a [Word file](guide/Event-Driven-Order-System-Guide.docx).

A small glossary before you start:

- **Service**: a separate Spring Boot app with its own database.
- **Command**: a message that asks one specific service to do something ("reserve stock").
- **Event**: a message that says something already happened ("stock reserved"). Anyone can listen.
- **Topic**: a named stream in Kafka. Think of it as a log that messages get appended to.
- **Partition**: a topic is split into partitions. Messages with the same key always go to the same partition, so they stay in order.
- **Consumer group**: all instances of one service share one group id. Kafka splits the partitions between them so each message is handled by one instance.
- **Offset**: a consumer's bookmark in a partition ("I've read up to message 42").
