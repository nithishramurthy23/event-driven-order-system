package com.ordersystem.shared.events;

import java.math.BigDecimal;
import java.util.UUID;

/** Order service -> payment service: "charge this customer for this order". */
public record ChargePaymentCommand(UUID orderId, String customerId, BigDecimal amount) {
}
