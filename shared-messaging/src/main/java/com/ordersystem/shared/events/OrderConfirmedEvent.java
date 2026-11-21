package com.ordersystem.shared.events;

import java.util.UUID;

/**
 * Order service: the saga finished happily.
 * The inventory service listens to this to turn its "reserved" stock into "sold" stock.
 * A notification or shipping service could listen to it too later.
 */
public record OrderConfirmedEvent(UUID orderId) {
}
