# 09. Docker and CI

## The Dockerfile

One [`Dockerfile`](../Dockerfile) builds any of the four services. docker-compose passes the module name as a build argument:

```yaml
order-service:
  build:
    context: .
    args: { MODULE: order-service }
```

It's a **multi-stage build**:

1. **build stage** (`maven:3.9-eclipse-temurin-21`): copies the whole project and runs `mvn -pl order-service -am package`. `-pl` = only this module, `-am` = "also make" the modules it depends on (`shared-messaging`).
2. **run stage** (`eclipse-temurin:21-jre`): copies just the jar. No Maven, no source code, no JDK. Smaller image, less attack surface.

Other small things:
- `RUN --mount=type=cache,target=/root/.m2` keeps Maven's download cache between builds. The second build is much faster.
- The app runs as a non-root user (`appuser`).
- `-XX:MaxRAMPercentage=75` makes the JVM size its heap from the container's memory limit instead of the host's.

## docker-compose.yml

Everything needed to run the system: Kafka, Kafka UI, three Postgres databases, four services, Prometheus and Grafana.

Things worth understanding:

**Two Kafka listeners.** Containers reach Kafka at `kafka:29092` (Docker's internal DNS). Your laptop reaches it at `localhost:9092`. Kafka has to *advertise* the right address to each client, so it has two listeners:

```yaml
KAFKA_LISTENERS: INTERNAL://:29092,EXTERNAL://:9092,CONTROLLER://:9093
KAFKA_ADVERTISED_LISTENERS: INTERNAL://kafka:29092,EXTERNAL://localhost:9092
```

This is the #1 thing people get wrong with Kafka in Docker. If you only advertise `localhost`, containers try to connect to themselves and fail.

**KRaft mode.** Kafka 3.x can run without Zookeeper. One container is both broker and controller (`KAFKA_PROCESS_ROLES: broker,controller`).

**Health checks + `depends_on: condition: service_healthy`.** Services only start once Kafka and their database actually accept connections, not just once the container exists.

**Config through environment variables.** `application.yml` has `${DB_HOST:localhost}`. Docker sets `DB_HOST=order-db`; from the IDE it falls back to `localhost`. Spring also maps env vars to properties automatically: `PAYMENT_PROVIDER_FAILURE_RATE` becomes `payment.provider.failure-rate`.

## GitHub Actions

[`.github/workflows/ci.yml`](../.github/workflows/ci.yml) runs on every push to `main` and every pull request.

**Job 1: build-and-test**
1. Check out the code
2. Install Java 21 (Temurin) with Maven cache
3. `./mvnw -B verify`: compiles everything and runs all tests, including the Testcontainers ones. GitHub's Ubuntu runners have Docker, so that just works.
4. If anything fails, upload the surefire reports so you can see why.

**Job 2: docker-images** (only if job 1 passed)
- `docker compose build`, to make sure the Dockerfile still works.

Once the repo is public, add a badge to the top of the README:

```markdown
![CI](https://github.com/<your-user>/event-driven-order-system/actions/workflows/ci.yml/badge.svg)
```

## The Maven wrapper

`./mvnw` (and `mvnw.cmd` on Windows) downloads the right Maven version the first time you run it. Nobody needs Maven installed, and everyone builds with the same version.
