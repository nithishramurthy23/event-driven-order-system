package com.ordersystem.inventory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

/** Stock rows, keyed by SKU. All the queries we need come from JpaRepository. */
public interface InventoryItemRepository extends JpaRepository<InventoryItem, String> {
}
