# 05. Idempotency

**Idempotent** = doing it twice has the same effect as doing it once.

In a distributed system, things get repeated all the time. A client retries after a timeout. Kafka redelivers after a rebalance. The outbox publisher re-sends after a crash. You can't stop the repeats, so you make sure repeats don't do any harm.

This project handles it in three places.

## 1. The HTTP API: `Idempotency-Key`

### The scenario

The mobile app sends `POST /api/orders`. The order is created, but the response gets lost (bad network, gateway timeout). The app doesn't know it worked, so it retries. Without protection: two orders, two charges, one angry customer.

### The fix

The client generates a unique key (a UUID) for each *intended* order and sends it as a header. If it retries, it sends the **same** key.

```
POST /api/orders
Idempotency-Key: 6f1c2e8a-...
```

In [`OrderService.placeOrder()`](../order-service/src/main/java/com/ordersystem/order/domain/OrderService.java):

1. Look up an order with that key. Found? Return it (`200 OK`, header `Idempotent-Replayed: true`).
2. Not found? Create the order (and the outbox row) and return `202 Accepted`.
3. The `idempotency_key` column has a **UNIQUE constraint**. If two requests with the same key arrive at the exact same moment, both pass step 1, but only one INSERT wins. The other gets a `DataIntegrityViolationException`, which we catch, and then we return the winner's order.

Step 3 is the part people often miss. A "check then insert" without a unique constraint has a race condition. The database constraint is what actually makes it safe.

### Same key, different body?

We store a SHA-256 hash of the request body next to the key. If the same key comes in with a different body (say, quantity 1 the first time and 5 the second), that's a client bug, so we return `422 Unprocessable Entity` instead of guessing which one they meant.

### Why the gateway matters here

The gateway has a 5s timeout. If the order service is slow, the gateway gives up and returns 503, but the order may still have been created. The client retries with the same key and gets that order back. The idempotency key is what makes gateway timeouts safe for POSTs.

## 2. Kafka consumers: the inbox table

### The scenario

Inventory reserves stock and the transaction commits, then the consumer crashes before committing its Kafka offset. On restart, Kafka hands it the same `ReserveStockCommand` again. Without protection, stock gets reserved twice.

### The fix

Every message has a unique `message-id` header (it's the outbox row's id). Every consumer starts like this:

```java
@KafkaListener(...)
@Transactional
public void onMessage(ConsumerRecord<String, String> record) {
    IncomingMessage message = IncomingMessage.from(record);
    if (!idempotentConsumer.firstTime(message.id())) {
        return; // seen it, skip
    }
    // ... do the work ...
}
```

`firstTime()` runs:

```sql
INSERT INTO processed_messages (message_id, processed_at)
VALUES (:id, now())
ON CONFLICT (message_id) DO NOTHING
```

and returns true if one row was inserted. The important part: it runs **in the same transaction** as the actual work.

- Work succeeds → the processed row and the stock change commit together.
- Work throws → both roll back, so the retry gets a fair second chance.

If the check ran in a separate transaction, a failure after the check would mark the message as "done" even though nothing happened.

## 3. Business-level checks

The inbox only catches the **same message** twice. What about a *different* message asking for the same thing? (For example, a bug makes the order service send two `ChargePaymentCommand`s with different message ids.)

So the services also check at the business level:

- **Payment**: `payments.order_id` is UNIQUE, and `PaymentService.charge()` first checks if a payment for that order already exists. If it does, it re-announces the existing result and doesn't call the provider again. **A customer is never charged twice for one order.**
- **Inventory**: `reserve()` checks if the order already has reservations and skips if so.
- **Order**: the state machine rejects illegal transitions (e.g. `STOCK_RESERVED` twice).
- **Payment provider**: we pass the order id as an idempotency key to the provider. Real providers like Stripe support this, so even our own retries can't double-charge.

Think of it as layers. Each one catches what the layer above might miss.

## Tests that prove it

- `PlaceOrderIdempotencyIntegrationTest`: same key twice = one order and one outbox row. Different body = 422.
- `OrderSagaIntegrationTest.duplicateEventIsHandledOnlyOnce`: the same `StockReservedEvent` delivered twice produces only one `ChargePaymentCommand`.
- `InventoryMessagingIntegrationTest.duplicateCommandReservesOnlyOnce`: stock is reserved once.
- `PaymentMessagingIntegrationTest.sameOrderIsNeverChargedTwice`: two different messages for the same order, still one payment row.
