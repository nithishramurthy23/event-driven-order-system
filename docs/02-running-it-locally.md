# 02. Running it locally

## What you need

- **Docker Desktop** (or Docker Engine + Compose v2). Give it at least 4 GB of RAM.
- **Java 21**, only if you want to run tests or services outside Docker. You don't need Maven installed, the project ships with the Maven wrapper (`./mvnw`).
- `curl`, and optionally `jq` for pretty JSON.

## Step 1: start everything

```bash
docker compose up --build -d
```

The first time this takes a few minutes, because Maven downloads all the dependencies inside the Docker build. After that it's quick.

Check everything is up:

```bash
docker compose ps
```

You should see 11 containers. The services take ~20-30 seconds to start (Flyway runs migrations, Kafka consumers join their groups). Watch the logs if you're curious:

```bash
docker compose logs -f order-service inventory-service payment-service
```

## Step 2: run the demo

```bash
./scripts/demo.sh
```

It places three orders and waits for each saga to finish:

1. **1 laptop** → `CONFIRMED`
2. **1 keyboard** (stock is 0) → `CANCELLED` by inventory
3. **3 monitors at 2500** (total 7500, over the 5000 limit) → payment declined, the reserved monitors are released, `CANCELLED`

Look at the "Stock after" output at the end. The laptop went from 10 to 9, but the monitors are back at 5. That's the compensating action working.

## Step 3: look inside

**Kafka UI** at http://localhost:8090 → Topics. Click `inventory.commands`, then Messages. You'll see the actual JSON for each `ReserveStockCommand`, and under Headers the `message-id` and `message-type`. Do the same for `payment.events` etc. It's the best way to "see" the saga.

**Grafana** at http://localhost:3000 → Dashboards → Order System. Run the demo a few times and watch the panels move.

**The databases**, if you want to peek at the outbox:

```bash
docker compose exec order-db psql -U orders -c \
  "select message_type, topic, published_at is not null as sent from outbox_messages order by created_at desc limit 10;"
```

## Step 4: try things by hand

Place an order:

```bash
KEY=$(uuidgen)
curl -s -X POST localhost:8080/api/orders \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: $KEY" \
  -d '{"customerId":"me","items":[{"sku":"PHONE-001","quantity":2,"unitPrice":300}]}'
```

Send the **exact same request again** (same `$KEY`). You get `200 OK` with the same order id and an `Idempotent-Replayed: true` header. No second order.

Now change the quantity but keep the same key. You get `422 Unprocessable Entity`, because reusing a key for a different request is a client bug.

Other endpoints:

```bash
curl localhost:8080/api/orders/<order-id>
curl localhost:8080/api/inventory
curl localhost:8080/api/inventory/LAPTOP-001
curl localhost:8080/api/payments/order/<order-id>
```

## Step 5: break things on purpose

This is where you really learn how it works.

**Kill the inventory service and place an order.**

```bash
docker compose stop inventory-service
# place an order with curl like above
curl localhost:8080/api/orders/<id>        # stays PENDING
docker compose start inventory-service
# wait ~20s
curl localhost:8080/api/orders/<id>        # now CONFIRMED (or CANCELLED)
```

Nothing was lost. The `ReserveStockCommand` sat in Kafka until the inventory service came back and picked up from its last offset.

**Kill Kafka and place an order.**

```bash
docker compose stop kafka
# place an order: you still get 202 Accepted!
docker compose exec order-db psql -U orders -c "select message_type, attempts, published_at from outbox_messages where published_at is null;"
docker compose start kafka
```

The order was saved, and the command is sitting in the outbox with `published_at` empty and `attempts` going up. When Kafka comes back, the publisher sends it and the saga continues. Watch the "Outbox backlog" panel in Grafana while you do this.

**Make the payment provider flaky.** Edit `docker-compose.yml`:

```yaml
PAYMENT_PROVIDER_FAILURE_RATE: "0.9"
```

Then `docker compose up -d payment-service` and place ~10 orders quickly. In the payment logs you'll see retries, and after enough failures the circuit breaker opens ("CircuitBreaker 'paymentProvider' is OPEN"). In Grafana the circuit breaker panel flips to `open`. After 10 seconds it goes `half_open` and tries again.

**Kill the order service and call the gateway.**

```bash
docker compose stop order-service
curl -i localhost:8080/api/orders/123
```

You get a clean `503` with a JSON body from the gateway's fallback, instead of a hanging request or a raw connection error.

## Running a service from your IDE

Handy for debugging with breakpoints.

```bash
docker compose stop order-service
```

Then run `OrderServiceApplication` from IntelliJ. The defaults in `application.yml` point at `localhost:9092` (Kafka) and `localhost:5433` (order-db), which Docker exposes. Everything else keeps running in Docker.

## Stopping

```bash
docker compose down          # stop, keep nothing (no volumes are declared, data is gone)
```
