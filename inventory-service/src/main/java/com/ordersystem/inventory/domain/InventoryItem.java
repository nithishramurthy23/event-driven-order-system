package com.ordersystem.inventory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Stock for one product.
 *
 *   available = can still be sold
 *   reserved  = held for orders that are mid-saga (not paid yet)
 *
 * Flow of a unit of stock:
 *   reserve():  available -> reserved
 *   release():  reserved  -> available   (payment failed, give it back)
 *   commit():   reserved  -> gone        (order confirmed, it's sold)
 */
@Entity
@Table(name = "inventory_items")
public class InventoryItem {

    @Id
    private String sku;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private int available;

    @Column(nullable = false)
    private int reserved;

    /**
     * Optimistic locking. Two orders for the last laptop arrive at the same time:
     * both read available=1, both try to save available=0. The second save fails
     * with an OptimisticLockException, the Kafka error handler retries it, and on
     * retry it sees available=0 and rejects. No overselling.
     */
    @Version
    private long version;

    protected InventoryItem() {
    }

    public InventoryItem(String sku, String name, int available) {
        this.sku = sku;
        this.name = name;
        this.available = available;
    }

    public boolean canReserve(int quantity) {
        return available >= quantity;
    }

    public void reserve(int quantity) {
        if (!canReserve(quantity)) {
            throw new IllegalStateException("Not enough stock for " + sku);
        }
        available -= quantity;
        reserved += quantity;
    }

    public void release(int quantity) {
        reserved -= quantity;
        available += quantity;
    }

    public void commit(int quantity) {
        reserved -= quantity;
    }

    public String getSku() {
        return sku;
    }

    public String getName() {
        return name;
    }

    public int getAvailable() {
        return available;
    }

    public int getReserved() {
        return reserved;
    }
}
