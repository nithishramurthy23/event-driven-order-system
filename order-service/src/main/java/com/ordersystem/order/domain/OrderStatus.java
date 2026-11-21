package com.ordersystem.order.domain;

/**
 * The life of an order:
 *
 *   PENDING ──(stock reserved)──> STOCK_RESERVED ──(payment ok)──> CONFIRMED
 *      │                               │
 *      └──(stock rejected)──┐          └──(payment failed)──┐
 *                           v                               v
 *                       CANCELLED                       CANCELLED
 *
 * CONFIRMED and CANCELLED are final. Nothing moves out of them.
 */
public enum OrderStatus {
    PENDING,
    STOCK_RESERVED,
    CONFIRMED,
    CANCELLED;

    public boolean isFinal() {
        return this == CONFIRMED || this == CANCELLED;
    }
}
