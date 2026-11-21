package com.ordersystem.order.domain;

/**
 * The client sent an Idempotency-Key we've seen before, but with a different body.
 * That's almost always a client bug (reusing keys), so we refuse instead of guessing.
 */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException(String key) {
        super("Idempotency-Key '" + key + "' was already used for a different request");
    }
}
