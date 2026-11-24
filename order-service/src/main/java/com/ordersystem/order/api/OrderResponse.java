package com.ordersystem.order.api;

import com.ordersystem.order.domain.Order;
import com.ordersystem.order.domain.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** What we send back. Kept separate from the entity so the API doesn't change every time the table does. */
public record OrderResponse(
        UUID id,
        String customerId,
        OrderStatus status,
        BigDecimal totalAmount,
        String failureReason,
        List<Item> items,
        Instant createdAt,
        Instant updatedAt) {

    public record Item(String sku, int quantity, BigDecimal unitPrice) {
    }

    /**
     * Copies the entity into the response record. Done here, inside the service
     * layer's world, so the controller never hands a JPA entity to Jackson
     * (that's how you end up with lazy-loading errors and leaked fields).
     */
    public static OrderResponse from(Order order) {
        return new OrderResponse(
                order.getId(),
                order.getCustomerId(),
                order.getStatus(),
                order.getTotalAmount(),
                order.getFailureReason(),
                order.getItems().stream()
                        .map(i -> new Item(i.getSku(), i.getQuantity(), i.getUnitPrice()))
                        .toList(),
                order.getCreatedAt(),
                order.getUpdatedAt());
    }
}
