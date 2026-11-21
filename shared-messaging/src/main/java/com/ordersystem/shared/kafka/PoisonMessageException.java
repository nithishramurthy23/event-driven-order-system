package com.ordersystem.shared.kafka;

/**
 * Thrown for messages that are broken in a way retrying won't fix
 * (bad JSON, missing headers, unknown type). The Kafka error handler is told
 * not to retry these and sends them straight to the dead letter topic.
 */
public class PoisonMessageException extends RuntimeException {

    public PoisonMessageException(String message) {
        super(message);
    }

    public PoisonMessageException(String message, Throwable cause) {
        super(message, cause);
    }
}
