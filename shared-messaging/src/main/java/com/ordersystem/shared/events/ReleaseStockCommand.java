package com.ordersystem.shared.events;

import java.util.UUID;

/**
 * Order service -> inventory service: "give the items back".
 * This is the compensating action when payment fails after stock was reserved.
 */
public record ReleaseStockCommand(UUID orderId, String reason) {
}
