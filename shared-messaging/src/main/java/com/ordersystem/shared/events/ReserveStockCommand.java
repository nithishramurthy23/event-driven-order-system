package com.ordersystem.shared.events;

import java.util.List;
import java.util.UUID;

/** Order service -> inventory service: "hold these items for this order". */
public record ReserveStockCommand(UUID orderId, List<OrderLine> lines) {
}
