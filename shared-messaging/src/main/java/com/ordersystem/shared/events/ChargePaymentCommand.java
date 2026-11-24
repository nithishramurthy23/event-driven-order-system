package com.ordersystem.shared.events;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Order service -> payment service: "charge this customer for this order".
 * The amount is worked out by the order service, so payment never has to
 * know about items or prices.
 */
public record ChargePaymentCommand(UUID orderId, String customerId, BigDecimal amount) {
}
