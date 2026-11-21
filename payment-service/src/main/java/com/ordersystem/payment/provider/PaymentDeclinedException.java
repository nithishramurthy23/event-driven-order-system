package com.ordersystem.payment.provider;

/** Business failure: the provider said no. Not retried, doesn't trip the circuit breaker. */
public class PaymentDeclinedException extends RuntimeException {

    public PaymentDeclinedException(String message) {
        super(message);
    }
}
