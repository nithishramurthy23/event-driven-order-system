# 04. The transactional outbox

## The bug it fixes

The obvious way to save something and announce it:

```java
@Transactional
public void placeOrder(...) {
    orderRepository.save(order);
    kafkaTemplate.send("inventory.commands", command);   // <- problem
}
```

Things that can go wrong:

1. **Kafka send works, then the DB commit fails.** Inventory reserves stock for an order that doesn't exist.
2. **DB commit works, then the app crashes before sending** (or Kafka is down). The order exists but nobody ever reserves stock. It's stuck in `PENDING` forever.
3. `kafkaTemplate.send()` is async by default, so even "it didn't throw" doesn't mean the message arrived.

This is called the **dual write problem**: two systems, no shared transaction, so you can't make both writes atomic.

## The fix

Don't write to two systems. Write to **one** (the database), and move the message to Kafka afterwards.

```java
@Transactional
public void placeOrder(...) {
    orderRepository.save(order);
    outboxWriter.write("inventory.commands", orderId, command);  // just an INSERT into outbox_messages
}
```

Now the order and the message are in the same Postgres transaction. Both are saved, or neither is.

A separate background job, [`OutboxPublisher`](../shared-messaging/src/main/java/com/ordersystem/shared/outbox/OutboxPublisher.java), runs every 500ms:

```
BEGIN
  SELECT * FROM outbox_messages
  WHERE published_at IS NULL
  ORDER BY created_at
  LIMIT 50
  FOR UPDATE SKIP LOCKED;

  for each row:
    send to Kafka and WAIT for the ack
    UPDATE outbox_messages SET published_at = now()
COMMIT
```

## The table

```sql
CREATE TABLE outbox_messages (
    id            UUID PRIMARY KEY,     -- also sent as the "message-id" header
    aggregate_id  VARCHAR(100),         -- the order id, used as the Kafka key
    topic         VARCHAR(200),
    message_type  VARCHAR(200),         -- e.g. "ReserveStockCommand", sent as a header
    payload       TEXT,                 -- the JSON
    created_at    TIMESTAMPTZ,
    published_at  TIMESTAMPTZ,          -- NULL until it's been sent
    attempts      INT,
    last_error    VARCHAR(1000)
);
CREATE INDEX idx_outbox_unpublished ON outbox_messages (created_at) WHERE published_at IS NULL;
```

The index is a **partial index**: it only covers rows that haven't been sent yet. The publisher only ever queries those, so the index stays tiny even after millions of messages.

## Details that matter

**Why `FOR UPDATE SKIP LOCKED`?**
If you run two instances of the order service, both publishers poll the same table. `FOR UPDATE` locks the rows they picked. `SKIP LOCKED` means the second instance doesn't wait for those locks, it just skips those rows and takes the next ones. No duplicate sends, no blocking. Without it, you'd either get duplicates or the instances would queue up behind each other.

**Why wait for the Kafka ack (`.get()`)?**
So we only mark a row as published once Kafka has really stored it. Fire-and-forget would be faster but could mark a message as sent when it wasn't.

**Why stop at the first failure in a batch?**
Messages for the same order need to go out in order. If message 3 fails and we carry on with message 4, the consumer might see "PaymentCompleted" before "StockReserved". So we stop, keep the rows we already sent marked as published, and retry the rest on the next poll.

**What delivery guarantee does this give?**
At-least-once. If the app crashes after Kafka acks but before the `COMMIT`, the row is still unpublished and gets sent again next time. That's why every consumer has to handle duplicates ([05-idempotency.md](05-idempotency.md)). Never lost, sometimes duplicated, and duplicates are harmless.

**Ordering.** The Kafka key is the order id, so all messages for one order go to the same partition and stay in order. Messages for *different* orders can interleave, which is fine.

**Cleanup.** Once an hour, published rows older than 7 days are deleted.

**`Propagation.MANDATORY` on `OutboxWriter.write()`.** The method refuses to run without an existing transaction. If someone calls it outside one, it fails loudly instead of quietly saving the message without the business change.

## Watching it

- Grafana panel "Outbox backlog" = the `outbox_pending_messages` gauge. Should sit at 0 most of the time. If it climbs, Kafka is down or the publisher is stuck. Worth an alert.
- Stop Kafka, place an order, look at the table (commands in [02-running-it-locally.md](02-running-it-locally.md)). Start Kafka and watch the backlog drain.

## Polling vs CDC

The other common way to do this is **Change Data Capture** with Debezium: instead of polling the table, Debezium reads Postgres's write-ahead log and streams new outbox rows to Kafka.

| | Polling (this project) | Debezium / CDC |
|---|---|---|
| Extra infrastructure | none | Kafka Connect + Debezium |
| Latency | up to the poll interval (500ms) | very low |
| DB load | a query every poll | reads the WAL, very light |
| Complexity | ~100 lines of code you can read | more moving parts to run and monitor |

For learning and moderate volume, polling is perfectly fine and much easier to understand. At high volume, CDC wins.
