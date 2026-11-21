package com.ordersystem.shared.events;

import java.util.UUID;

/** Payment service: money was taken successfully. */
public record PaymentCompletedEvent(UUID orderId, UUID paymentId) {
}
