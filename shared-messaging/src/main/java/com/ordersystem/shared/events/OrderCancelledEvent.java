package com.ordersystem.shared.events;

import java.util.UUID;

/** Order service: the saga ended with the order cancelled. */
public record OrderCancelledEvent(UUID orderId, String reason) {
}
