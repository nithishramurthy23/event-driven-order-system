package com.ordersystem.payment.provider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Pretends to be a payment provider.
 *
 * - amounts above "decline-above" are declined (so you can trigger the
 *   compensation path on purpose by ordering something expensive)
 * - "failure-rate" of calls randomly throw ProviderUnavailableException
 *   (so retries and the circuit breaker have something to do)
 */
@Component
public class FakePaymentProvider implements PaymentProvider {

    private static final Logger log = LoggerFactory.getLogger(FakePaymentProvider.class);

    private final FakeProviderProperties properties;

    public FakePaymentProvider(FakeProviderProperties properties) {
        this.properties = properties;
    }

    @Override
    public String charge(String idempotencyKey, String customerId, BigDecimal amount) {
        simulateLatency();

        if (ThreadLocalRandom.current().nextDouble() < properties.failureRate()) {
            log.warn("Fake provider: simulated outage for {}", idempotencyKey);
            throw new ProviderUnavailableException("Payment provider timed out");
        }
        if (amount.compareTo(properties.declineAbove()) > 0) {
            throw new PaymentDeclinedException("Card declined: amount " + amount + " is over the limit");
        }
        return "txn_" + UUID.randomUUID().toString().substring(0, 8);
    }

    private void simulateLatency() {
        if (properties.latencyMs() <= 0) {
            return;
        }
        try {
            Thread.sleep(properties.latencyMs());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
