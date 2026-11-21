package com.ordersystem.order.domain;

import java.util.UUID;

public class IllegalOrderStateException extends RuntimeException {

    public IllegalOrderStateException(UUID orderId, OrderStatus current, String action) {
        super("Cannot " + action + " order " + orderId + " because it is " + current);
    }
}
