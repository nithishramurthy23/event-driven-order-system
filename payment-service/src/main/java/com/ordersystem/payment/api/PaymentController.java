package com.ordersystem.payment.api;

import com.ordersystem.payment.domain.Payment;
import com.ordersystem.payment.domain.PaymentRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/payments")
/**
 * Read-only. Payments are only ever created by the saga through Kafka, never
 * by a client calling this API directly. This endpoint is just for looking.
 */
public class PaymentController {

    private final PaymentRepository payments;

    public PaymentController(PaymentRepository payments) {
        this.payments = payments;
    }

    public record PaymentResponse(UUID id, UUID orderId, BigDecimal amount, Payment.Status status,
                                  String providerReference, String failureReason, Instant createdAt) {
        static PaymentResponse from(Payment p) {
            return new PaymentResponse(p.getId(), p.getOrderId(), p.getAmount(), p.getStatus(),
                    p.getProviderReference(), p.getFailureReason(), p.getCreatedAt());
        }
    }

    /** Look up the payment for an order. */
    @GetMapping("/order/{orderId}")
    public ResponseEntity<PaymentResponse> byOrder(@PathVariable UUID orderId) {
        return payments.findByOrderId(orderId)
                .map(PaymentResponse::from)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
