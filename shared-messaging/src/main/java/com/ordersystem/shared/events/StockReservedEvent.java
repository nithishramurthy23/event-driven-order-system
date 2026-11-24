package com.ordersystem.shared.events;

import java.util.UUID;

/**
 * Inventory service: every item in the order is now on hold.
 * Only the order id is needed: the order service already knows what was in it.
 */
public record StockReservedEvent(UUID orderId) {
}
