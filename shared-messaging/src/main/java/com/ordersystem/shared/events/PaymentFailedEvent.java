package com.ordersystem.shared.events;

import java.util.UUID;

/** Payment service: the charge didn't go through. */
public record PaymentFailedEvent(UUID orderId, String reason) {
}
