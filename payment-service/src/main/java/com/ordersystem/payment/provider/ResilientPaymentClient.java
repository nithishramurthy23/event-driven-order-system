package com.ordersystem.payment.provider;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Wraps the provider with Resilience4j.
 *
 * Why a separate class? The annotations work through a Spring proxy. If I put
 * @Retry on a method and call it from inside the same class, the call skips
 * the proxy and nothing happens. Classic Spring AOP gotcha. A separate bean
 * makes sure every call goes through the proxy.
 *
 * How the two annotations stack (Resilience4j's default order):
 *
 *   Retry( CircuitBreaker( provider.charge() ) )
 *
 *   - a call fails with ProviderUnavailableException
 *   - the circuit breaker records the failure
 *   - Retry waits 200ms, 400ms and tries again (3 attempts total)
 *   - if lots of calls keep failing, the circuit OPENS: for the next 10s every
 *     call fails instantly with CallNotPermittedException, without even
 *     touching the provider. That gives the provider room to recover and
 *     stops us piling up slow, doomed requests.
 *
 * All the numbers are in application.yml under "resilience4j".
 */
@Component
public class ResilientPaymentClient {

    private final PaymentProvider provider;

    public ResilientPaymentClient(PaymentProvider provider) {
        this.provider = provider;
    }

    @Retry(name = "paymentProvider")
    @CircuitBreaker(name = "paymentProvider")
    public String charge(UUID orderId, String customerId, BigDecimal amount) {
        return provider.charge(orderId, customerId, amount);
    }
}
