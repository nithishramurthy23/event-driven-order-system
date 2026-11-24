package com.ordersystem.order.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data writes the SQL for these from the method names.
 * findById, save, etc. come from JpaRepository for free.
 */
public interface OrderRepository extends JpaRepository<Order, UUID> {

    /**
     * Used to spot a retried POST. The idempotency_key column has a UNIQUE
     * index, so this lookup is fast and can only ever return one order.
     */
    Optional<Order> findByIdempotencyKey(String idempotencyKey);
}
