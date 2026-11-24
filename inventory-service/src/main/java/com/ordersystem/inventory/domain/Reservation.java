package com.ordersystem.inventory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * "Order X is holding N units of SKU Y."
 *
 * We need to remember this so that when a ReleaseStockCommand comes in,
 * we know exactly what to give back. The command itself only carries the order id.
 */
@Entity
@Table(name = "reservations")
public class Reservation {

    /**
     * RESERVED  = stock is on hold for this order
     * RELEASED  = payment failed, stock went back on the shelf
     * COMMITTED = order confirmed, stock is sold
     */
    public enum Status { RESERVED, RELEASED, COMMITTED }

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(nullable = false)
    private String sku;

    @Column(nullable = false)
    private int quantity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Reservation() {
    }

    public Reservation(UUID orderId, String sku, int quantity) {
        this.id = UUID.randomUUID();
        this.orderId = orderId;
        this.sku = sku;
        this.quantity = quantity;
        this.status = Status.RESERVED;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public void markReleased() {
        this.status = Status.RELEASED;
        this.updatedAt = Instant.now();
    }

    public void markCommitted() {
        this.status = Status.COMMITTED;
        this.updatedAt = Instant.now();
    }

    public UUID getOrderId() {
        return orderId;
    }

    public String getSku() {
        return sku;
    }

    public int getQuantity() {
        return quantity;
    }

    public Status getStatus() {
        return status;
    }
}
