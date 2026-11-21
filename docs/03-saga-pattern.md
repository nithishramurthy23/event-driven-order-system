# 03. The saga pattern

## The idea in one sentence

Instead of one big transaction, do a series of **small local transactions**, one per service, and for every step that can be undone, have a **compensating action** ready in case a later step fails.

## Our saga

| Step | Service | Action | If a LATER step fails, undo with... |
|---|---|---|---|
| 1 | order | create order as `PENDING` | mark it `CANCELLED` |
| 2 | inventory | reserve stock | **release stock** |
| 3 | payment | charge the customer | (last step, nothing after it can fail) |
| 4 | order | mark `CONFIRMED` | |

Notice payment is the **last** step that can fail. That's on purpose. Refunding money is messy (fees, delays, emails to the customer). Releasing reserved stock is just a number going back up. So you put the step that's hardest to undo as late as possible. This is sometimes called the "pivot" step: once it succeeds, the saga is going to complete.

## The order state machine

```
  PENDING ──(StockReserved)──> STOCK_RESERVED ──(PaymentCompleted)──> CONFIRMED
     │                               │
     └─(StockRejected)─┐             └─(PaymentFailed)─┐
                       v                               v
                   CANCELLED                       CANCELLED
                                              (+ ReleaseStockCommand)
```

These rules are in [`Order.java`](../order-service/src/main/java/com/ordersystem/order/domain/Order.java). There's no `setStatus()`. You can only call `stockReserved()`, `confirm()` and `cancel()`, and each one checks the current status first. If something tries an illegal move (like confirming a cancelled order) it throws, instead of quietly corrupting data.

## Orchestration vs choreography

There are two ways to run a saga.

**Choreography**: no one is in charge. Each service reacts to events from the others.
- order publishes `OrderCreated`
- inventory hears it, reserves, publishes `StockReserved`
- payment hears *that*, charges, publishes `PaymentCompleted`
- order hears that, confirms

**Orchestration**: one service (the orchestrator) tells the others what to do and listens for their answers. That's what this project does. The order service sends **commands** (`ReserveStockCommand`, `ChargePaymentCommand`) and reacts to **events** (`StockReservedEvent`, `PaymentFailedEvent`).

Why I picked orchestration:

| | Orchestration (this project) | Choreography |
|---|---|---|
| Where is the flow defined? | One class: `OrderSaga` | Spread across every service |
| Adding a step | Change the orchestrator | Change whichever services react to what |
| Debugging "why is this order stuck?" | Look at one service's logs and the order status | Follow events across all services |
| Coupling | Orchestrator knows about every step | Services only know about events |
| Good for | Flows with a clear owner and a few steps | Simple flows, or many independent teams |

For a flow with a clear owner (the order) and a few steps, orchestration is easier to reason about. If this grew to 10 steps owned by 5 teams, choreography or a workflow engine (Temporal, Camunda) would be worth a look.

## Reading OrderSaga.java

[`OrderSaga.java`](../order-service/src/main/java/com/ordersystem/order/saga/OrderSaga.java) has one `@KafkaListener` for `inventory.events` and `payment.events`. Every message goes through the same steps:

1. **Dedupe.** `idempotentConsumer.firstTime(messageId)`. If we've seen this message, stop.
2. **Route by type.** The `message-type` header says which record to parse (`StockReservedEvent` etc).
3. **Update the order.** e.g. `order.stockReserved()`.
4. **Write the next message to the outbox.** e.g. `ChargePaymentCommand`.

All four happen in **one** `@Transactional` method. So either the order moved forward AND the next command is queued, or neither happened. That's the key to the whole thing being reliable.

## The compensation path, step by step

Say someone orders 3 monitors for 7500 total.

1. Order service saves order `PENDING`, outbox gets `ReserveStockCommand`.
2. Inventory reserves 3 monitors (available 5 → 2, reserved 0 → 3), saves 3 `Reservation` rows, outbox gets `StockReservedEvent`.
3. Order service: order → `STOCK_RESERVED`, outbox gets `ChargePaymentCommand(7500)`.
4. Payment service: fake provider declines (over 5000). Saves a `FAILED` payment, outbox gets `PaymentFailedEvent`.
5. Order service: order → `CANCELLED` with reason, outbox gets **`ReleaseStockCommand`** and `OrderCancelledEvent`.
6. Inventory: finds the order's `RESERVED` reservations, gives the stock back (available 2 → 5), marks them `RELEASED`.

The inventory service needs the `reservations` table for step 6. The release command only carries the order id, so inventory has to remember what it reserved for that order.

## What happens when the order is confirmed?

The order service publishes `OrderConfirmedEvent` to `order.events`. Inventory listens and **commits** the reservation: `reserved` goes down, `available` stays where it is. The units are sold.

Without that step, "reserved" would keep growing forever.

## Things this saga doesn't handle (yet)

- **Timeouts.** If inventory never answers, the order stays `PENDING` forever. Fix: a scheduled job that finds orders `PENDING` for more than X minutes and cancels them (and sends a release, just in case).
- **Failure in a compensating action.** If `ReleaseStockCommand` keeps failing, it ends up in the dead letter topic. Someone has to look at it. Compensations must be retried until they work, they can't just give up.
- **Concurrent sagas on the same order.** Not possible here, because an order is only created once (idempotency key) and moves forward one event at a time. All messages for one order use the order id as the Kafka key, so they land on the same partition and are processed in order.
