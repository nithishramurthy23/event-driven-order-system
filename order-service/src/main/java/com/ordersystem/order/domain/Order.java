package com.ordersystem.order.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The Order aggregate.
 *
 * All status changes go through methods on this class (stockReserved(),
 * confirm(), cancel()) instead of a public setStatus(). That way the rules
 * about which transitions are allowed live in ONE place, and a bug elsewhere
 * can't jump an order from CANCELLED back to CONFIRMED.
 */
@Entity
@Table(name = "orders")
public class Order {

    @Id
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private String customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    @Column(name = "total_amount", nullable = false)
    private BigDecimal totalAmount;

    @Column(name = "failure_reason")
    private String failureReason;

    /** The key the client sent in the Idempotency-Key header. Unique in the DB. */
    @Column(name = "idempotency_key", nullable = false, unique = true)
    private String idempotencyKey;

    /** Hash of the request body, to catch the same key being reused for a different order. */
    @Column(name = "request_hash", nullable = false)
    private String requestHash;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "order_items", joinColumns = @JoinColumn(name = "order_id"))
    private List<OrderItem> items = new ArrayList<>();

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * Optimistic locking. If two threads load the same order and both try to
     * update it, the second save fails instead of silently overwriting the first.
     */
    @Version
    private long version;

    protected Order() {
        // for JPA
    }

    public static Order place(String customerId, List<OrderItem> items, String idempotencyKey, String requestHash) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("An order needs at least one item");
        }
        Order order = new Order();
        order.id = UUID.randomUUID();
        order.customerId = customerId;
        order.items = new ArrayList<>(items);
        // Add up every line. reduce() starts at ZERO and keeps adding, which is
        // the stream version of a for-loop with a running total.
        order.totalAmount = items.stream().map(OrderItem::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        order.status = OrderStatus.PENDING;
        order.idempotencyKey = idempotencyKey;
        order.requestHash = requestHash;
        order.createdAt = Instant.now();
        order.updatedAt = order.createdAt;
        return order;
    }

    /** Step 1 of the saga succeeded: inventory is holding the items. */
    public void stockReserved() {
        requireStatus(OrderStatus.PENDING, "mark stock reserved");
        changeStatus(OrderStatus.STOCK_RESERVED);
    }

    /** Step 2 succeeded: payment went through. The happy path ends here. */
    public void confirm() {
        requireStatus(OrderStatus.STOCK_RESERVED, "confirm");
        changeStatus(OrderStatus.CONFIRMED);
    }

    /** Something failed along the way. */
    public void cancel(String reason) {
        if (status.isFinal()) {
            throw new IllegalOrderStateException(id, status, "cancel");
        }
        this.failureReason = reason;
        changeStatus(OrderStatus.CANCELLED);
    }

    private void requireStatus(OrderStatus expected, String action) {
        if (status != expected) {
            throw new IllegalOrderStateException(id, status, action);
        }
    }

    private void changeStatus(OrderStatus newStatus) {
        this.status = newStatus;
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getCustomerId() {
        return customerId;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public List<OrderItem> getItems() {
        // A read-only copy, so nobody outside can add items behind the order's back.
        return List.copyOf(items);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
