package com.ordersystem.shared.events;

import java.util.UUID;

/**
 * Payment service: money was taken successfully.
 * paymentId lets you find the payment row later (GET /api/payments/order/{orderId}).
 */
public record PaymentCompletedEvent(UUID orderId, UUID paymentId) {
}
