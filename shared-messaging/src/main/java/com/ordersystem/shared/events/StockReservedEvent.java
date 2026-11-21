package com.ordersystem.shared.events;

import java.util.UUID;

/** Inventory service: every item in the order is now on hold. */
public record StockReservedEvent(UUID orderId) {
}
