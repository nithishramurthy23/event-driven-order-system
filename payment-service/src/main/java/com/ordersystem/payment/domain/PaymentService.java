package com.ordersystem.payment.domain;

import com.ordersystem.payment.provider.PaymentDeclinedException;
import com.ordersystem.payment.provider.ProviderUnavailableException;
import com.ordersystem.payment.provider.ResilientPaymentClient;
import com.ordersystem.shared.events.ChargePaymentCommand;
import com.ordersystem.shared.events.PaymentCompletedEvent;
import com.ordersystem.shared.events.PaymentFailedEvent;
import com.ordersystem.shared.events.Topics;
import com.ordersystem.shared.outbox.OutboxWriter;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Handles a ChargePaymentCommand and always answers with exactly one event:
 * PaymentCompletedEvent or PaymentFailedEvent.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository payments;
    private final ResilientPaymentClient paymentClient;
    private final OutboxWriter outbox;
    private final MeterRegistry meterRegistry;

    public PaymentService(PaymentRepository payments, ResilientPaymentClient paymentClient,
                          OutboxWriter outbox, MeterRegistry meterRegistry) {
        this.payments = payments;
        this.paymentClient = paymentClient;
        this.outbox = outbox;
        this.meterRegistry = meterRegistry;
    }

    public void charge(ChargePaymentCommand command) {
        // Never charge the same order twice. If we already have a result,
        // just announce it again so the saga can carry on.
        Optional<Payment> existing = payments.findByOrderId(command.orderId());
        if (existing.isPresent()) {
            log.info("Order {} was already charged ({}), re-sending the result", command.orderId(), existing.get().getStatus());
            announce(existing.get());
            return;
        }

        Payment payment;
        try {
            String reference = paymentClient.charge(command.orderId(), command.customerId(), command.amount());
            payment = Payment.completed(command.orderId(), command.customerId(), command.amount(), reference);
            log.info("Charged {} for order {} (ref {})", command.amount(), command.orderId(), reference);
        } catch (PaymentDeclinedException e) {
            payment = Payment.failed(command.orderId(), command.customerId(), command.amount(), e.getMessage());
            log.info("Payment declined for order {}: {}", command.orderId(), e.getMessage());
        } catch (ProviderUnavailableException | CallNotPermittedException e) {
            // Retries are used up, or the circuit is open. I chose to fail the payment
            // (which cancels the order) rather than keep the customer waiting forever.
            // See "Trade-offs" in the README for the other option.
            payment = Payment.failed(command.orderId(), command.customerId(), command.amount(),
                    "Payment provider unavailable, please try again later");
            log.warn("Provider unavailable for order {}: {}", command.orderId(), e.getMessage());
        }

        // Saving the payment and writing the result event happen in the same
        // transaction (the listener's), thanks to the outbox.
        payments.save(payment);
        announce(payment);
        meterRegistry.counter("payments.processed", "status", payment.getStatus().name().toLowerCase()).increment();
    }

    private void announce(Payment payment) {
        String key = payment.getOrderId().toString();
        if (payment.getStatus() == Payment.Status.COMPLETED) {
            outbox.write(Topics.PAYMENT_EVENTS, key, new PaymentCompletedEvent(payment.getOrderId(), payment.getId()));
        } else {
            outbox.write(Topics.PAYMENT_EVENTS, key, new PaymentFailedEvent(payment.getOrderId(), payment.getFailureReason()));
        }
    }
}
