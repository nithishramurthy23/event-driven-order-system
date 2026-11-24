package com.ordersystem.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** The result of trying to charge for one order. One order = at most one payment (UNIQUE order_id). */
@Entity
@Table(name = "payments")
public class Payment {

    /** There's no PENDING: a payment row is only written once we know the result. */
    public enum Status { COMPLETED, FAILED }

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false, unique = true)
    private UUID orderId;

    @Column(name = "customer_id", nullable = false)
    private String customerId;

    @Column(nullable = false)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "provider_reference")
    private String providerReference;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Payment() {
    }

    private Payment(UUID orderId, String customerId, BigDecimal amount, Status status) {
        this.id = UUID.randomUUID();
        this.orderId = orderId;
        this.customerId = customerId;
        this.amount = amount;
        this.status = status;
        this.createdAt = Instant.now();
    }

    // Two named factory methods instead of one constructor with lots of nulls.
    // Reading Payment.failed(..., reason) tells you exactly what you're creating.
    public static Payment completed(UUID orderId, String customerId, BigDecimal amount, String providerReference) {
        Payment payment = new Payment(orderId, customerId, amount, Status.COMPLETED);
        payment.providerReference = providerReference;
        return payment;
    }

    public static Payment failed(UUID orderId, String customerId, BigDecimal amount, String reason) {
        Payment payment = new Payment(orderId, customerId, amount, Status.FAILED);
        payment.failureReason = reason;
        return payment;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public String getCustomerId() {
        return customerId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public Status getStatus() {
        return status;
    }

    public String getProviderReference() {
        return providerReference;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
