package com.ordersystem.shared.events;

import java.util.UUID;

/** Inventory service: couldn't reserve (out of stock, unknown SKU, ...). Nothing was held. */
public record StockRejectedEvent(UUID orderId, String reason) {
}
