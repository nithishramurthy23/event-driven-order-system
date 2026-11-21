package com.ordersystem.payment.provider;

/** Technical failure: timeout, 503, network blip. Retried, and counted by the circuit breaker. */
public class ProviderUnavailableException extends RuntimeException {

    public ProviderUnavailableException(String message) {
        super(message);
    }
}
