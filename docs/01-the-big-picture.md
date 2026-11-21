# 01. The big picture

## The problem

In a single Spring Boot app with one database, placing an order is easy:

```java
@Transactional
public void placeOrder(...) {
    inventory.decreaseStock(...);
    payments.charge(...);
    orders.save(...);
}
```

If anything throws, the whole thing rolls back. One database, one transaction, done.

Now split that app into three services, each with its **own** database (which is the whole point of microservices: each team owns its data and can deploy on its own). Suddenly:

1. **There's no transaction across three databases.** Stock can be reserved in the inventory DB while the payment fails in the payment DB. Nothing rolls them both back for you.
2. **Services talk over the network.** Networks are slow, drop requests, and time out. A call that "failed" might have actually worked on the other side.
3. **Messages can be lost or duplicated.** If you save to your DB and then send a Kafka message, the app can crash in between.
4. **One slow service can drag everyone down.** If payment hangs, every thread waiting on it hangs too.

This project is basically a list of the standard answers to those four problems:

| Problem | Answer in this project | Doc |
|---|---|---|
| No cross-service transaction | Saga with compensating actions | [03](03-saga-pattern.md) |
| DB write + message send aren't atomic | Transactional outbox | [04](04-outbox-pattern.md) |
| Duplicates (HTTP retries, Kafka redelivery) | Idempotency key + inbox table | [05](05-idempotency.md) |
| Slow/failing dependencies | Retry, circuit breaker, timeouts, DLT | [06](06-resilience.md) |

## Why Kafka and not REST calls between services?

The order service could just call `POST inventory/reserve` and then `POST payment/charge` over HTTP. Some systems do. But:

- If inventory is down, the order request fails right away. With Kafka, the command just waits in the topic until inventory comes back.
- The order service would need to know the address of every service it calls, and wait for each one. With Kafka it drops a message and moves on.
- Other services can listen to `order.events` later (notifications, analytics, shipping) without the order service changing at all.

The cost: things become **asynchronous**. `POST /api/orders` can't tell you "confirmed" because it doesn't know yet. That's why it returns `202 Accepted` with status `PENDING`, and the client checks `GET /api/orders/{id}` afterwards.

## Database per service

Each service has its own Postgres container (`order-db`, `inventory-db`, `payment-db`). No service is allowed to read another service's tables. If the order service needs to know about stock, it asks through Kafka.

Why be this strict? Because the moment two services share tables, you can't change one without breaking the other, and you're back to a monolith, just a slower one with more moving parts.

## Where to look in the code

Start with these four files and you'll understand 80% of the project:

1. [`OrderService.java`](../order-service/src/main/java/com/ordersystem/order/domain/OrderService.java): placing an order (order + outbox in one transaction, idempotency key)
2. [`OrderSaga.java`](../order-service/src/main/java/com/ordersystem/order/saga/OrderSaga.java): the whole saga flow in one class
3. [`InventoryService.java`](../inventory-service/src/main/java/com/ordersystem/inventory/domain/InventoryService.java): reserve / release / commit stock
4. [`OutboxPublisher.java`](../shared-messaging/src/main/java/com/ordersystem/shared/outbox/OutboxPublisher.java): how messages actually reach Kafka
