package com.ordersystem.payment.provider;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The outside world: Stripe, Razorpay, a bank, whatever.
 *
 * It can fail in two very different ways, and it's important to keep them apart:
 *
 *   PaymentDeclinedException     - a real "no" (card declined, not enough money).
 *                                  Retrying won't help. Fail the payment.
 *
 *   ProviderUnavailableException - the provider is down / timing out.
 *                                  Might work in a second. Worth retrying.
 */
public interface PaymentProvider {

    /**
     * @param idempotencyKey real providers accept one of these too, so that if
     *                       WE retry, they don't charge the card twice.
     * @return the provider's transaction reference
     */
    String charge(String idempotencyKey, String customerId, BigDecimal amount);

    default String charge(UUID orderId, String customerId, BigDecimal amount) {
        return charge(orderId.toString(), customerId, amount);
    }
}
