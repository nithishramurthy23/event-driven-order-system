# 06. Resilience

"Resilience" here means: when something we depend on is slow or broken, we fail in a controlled way instead of falling over.

There are four tools in this project: retry, circuit breaker, timeout, dead letter topic.

## Two kinds of failure

This is the most important idea in this doc. Before adding any retry, ask: **will trying again help?**

| Kind | Example | Retry? |
|---|---|---|
| **Transient / technical** | timeout, 503, connection reset | Yes, it might work in a second |
| **Business / permanent** | card declined, invalid data | No, it'll fail the same way every time |

In the payment service these are two different exceptions:
- `ProviderUnavailableException`: retried, counted by the circuit breaker
- `PaymentDeclinedException`: not retried, and **doesn't** count as a circuit breaker failure (the provider is working fine, it just said no)

If you mix these up, you either retry things pointlessly or you open the circuit because lots of customers have empty bank accounts.

## Retry (payment service)

From `payment-service/src/main/resources/application.yml`:

```yaml
resilience4j.retry.instances.paymentProvider:
  max-attempts: 3                       # 1 try + 2 retries
  wait-duration: 200ms
  enable-exponential-backoff: true
  exponential-backoff-multiplier: 2     # waits 200ms, then 400ms
  retry-exceptions: [ProviderUnavailableException]
  ignore-exceptions: [PaymentDeclinedException]
```

**Exponential backoff** means each wait is longer than the last. If the provider is overloaded, hammering it with instant retries makes things worse. Backing off gives it room.

## Circuit breaker (payment service)

A retry helps with blips. But if the provider is properly down, retrying every request 3 times just makes every request 3x slower, ties up threads, and keeps hitting a service that's already struggling.

A circuit breaker watches the recent calls and, if too many fail, stops calling for a while.

```
          failure rate >= 50%
 CLOSED  ───────────────────────>  OPEN
 (normal)                          (fail fast, don't call the provider)
    ^                                 │
    │ test calls ok                   │ after 10 seconds
    │                                 v
    └──────────────────────────  HALF_OPEN
          test calls fail ──>OPEN   (let 2 test calls through)
```

```yaml
resilience4j.circuitbreaker.instances.paymentProvider:
  sliding-window-size: 10                 # look at the last 10 calls
  minimum-number-of-calls: 5              # don't judge until we have at least 5
  failure-rate-threshold: 50              # open if 50% or more failed
  wait-duration-in-open-state: 10s
  permitted-number-of-calls-in-half-open-state: 2
```

When the circuit is open, calls fail instantly with `CallNotPermittedException`. `PaymentService` treats that like "provider unavailable" and fails the payment, which cancels the order.

### How retry and circuit breaker stack

Resilience4j applies them as `Retry( CircuitBreaker( call ) )`. Every individual attempt is recorded by the circuit breaker. So one request with 3 failed attempts counts as 3 failures. The test `circuitOpensAfterRepeatedFailures` shows this: after 5 failed attempts the circuit opens in the middle of the second request's retries.

### The proxy gotcha

`@Retry` and `@CircuitBreaker` work through a Spring AOP proxy. If you call an annotated method from **inside the same class**, the call doesn't go through the proxy and the annotations do nothing. That's why [`ResilientPaymentClient`](../payment-service/src/main/java/com/ordersystem/payment/provider/ResilientPaymentClient.java) is its own bean. Same thing as `@Transactional` self-invocation, and a very common interview question.

## Timeouts and circuit breakers in the gateway

Each route in the gateway has its own circuit breaker and a 5 second timeout (`api-gateway/src/main/resources/application.yml`). If a service is down or too slow, the gateway forwards to [`FallbackController`](../api-gateway/src/main/java/com/ordersystem/gateway/FallbackController.java) and the client gets a fast, clean 503.

Because each route has its own breaker, the payment service being down doesn't affect `/api/orders`. That's called **bulkheading**: a failure in one part doesn't sink the whole ship.

GET requests to inventory are also retried once on 502/503, since GETs are safe to repeat. POSTs aren't retried by the gateway. The client retries those with the same idempotency key instead.

## Kafka consumer errors and the dead letter topic

What if a Kafka listener throws? Configured in [`MessagingConfig`](../shared-messaging/src/main/java/com/ordersystem/shared/kafka/MessagingConfig.java):

1. Retry the message with exponential backoff: 0.5s, 1s, 2s, 4s, 5s... for up to 15 seconds total.
2. Still failing? Publish it to `<topic>-dlt` (e.g. `inventory.commands-dlt`) and move on to the next message.

Why not retry forever? Because Kafka processes a partition in order. One broken message retrying forever blocks every message behind it on that partition. The DLT gets it out of the way but keeps it around so a human can look at it, fix the cause, and replay it.

Some messages will **never** work: bad JSON, a missing header. Those throw `PoisonMessageException`, which is marked as not retryable and goes straight to the DLT.

A good example of a retry that does help: two orders try to reserve the last laptop at the same moment. Both read `available = 1`. The first save wins. The second fails with an optimistic lock exception (the `@Version` column changed). The error handler retries it, and this time it reads `available = 0` and rejects cleanly. No overselling, and no special code for it.

## Try it yourself

See "break things on purpose" in [02-running-it-locally.md](02-running-it-locally.md). Set `PAYMENT_PROVIDER_FAILURE_RATE` to `0.9`, place orders, and watch the circuit breaker panel in Grafana.
