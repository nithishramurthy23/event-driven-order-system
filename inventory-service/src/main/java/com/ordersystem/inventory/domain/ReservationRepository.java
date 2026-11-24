package com.ordersystem.inventory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/**
 * Reservations are looked up by order id, because the release/commit
 * commands only carry the order id, not the SKUs.
 */
public interface ReservationRepository extends JpaRepository<Reservation, UUID> {

    List<Reservation> findByOrderId(UUID orderId);

    // Only RESERVED rows are touched on release/commit. That makes both operations
    // safe to run twice: the second time there's nothing left in RESERVED.
    List<Reservation> findByOrderIdAndStatus(UUID orderId, Reservation.Status status);
}
