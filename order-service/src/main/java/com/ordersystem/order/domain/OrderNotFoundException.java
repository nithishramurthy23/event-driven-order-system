package com.ordersystem.order.domain;

import java.util.UUID;

/**
 * The order id doesn't exist. Over HTTP this becomes a 404 (see ApiExceptionHandler).
 * Inside the saga it means an event arrived for an order we never saved,
 * which should not happen, so it ends up in the dead letter topic.
 */
public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(UUID id) {
        super("Order " + id + " not found");
    }
}
