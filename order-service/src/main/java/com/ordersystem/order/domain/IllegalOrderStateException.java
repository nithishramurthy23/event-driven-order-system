package com.ordersystem.order.domain;

import java.util.UUID;

/**
 * Thrown when something tries to move an order in a way the state machine
 * doesn't allow, e.g. confirming an order that was already cancelled.
 *
 * If this ever fires from a Kafka listener it means messages arrived in a
 * strange order or a bug sent the wrong event. The Kafka error handler retries
 * it a few times and then parks the message in the dead letter topic, so
 * someone can look at it instead of the order silently ending up wrong.
 */
public class IllegalOrderStateException extends RuntimeException {

    public IllegalOrderStateException(UUID orderId, OrderStatus current, String action) {
        super("Cannot " + action + " order " + orderId + " because it is " + current);
    }
}
