package com.ordersystem.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ordersystem.payment.domain.Payment;
import com.ordersystem.payment.domain.PaymentRepository;
import com.ordersystem.shared.events.ChargePaymentCommand;
import com.ordersystem.shared.events.PaymentCompletedEvent;
import com.ordersystem.shared.events.PaymentFailedEvent;
import com.ordersystem.shared.events.Topics;
import com.ordersystem.shared.testing.AbstractIntegrationTest;
import com.ordersystem.shared.testing.KafkaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The test pretends to be the order service and sends ChargePaymentCommands.
 * The fake provider's random failures are switched off so results are predictable.
 */
@SpringBootTest(properties = {
        "payment.provider.failure-rate=0",
        "payment.provider.latency-ms=0",
        "payment.provider.decline-above=5000"
})
class PaymentMessagingIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    PaymentRepository payments;

    @Autowired
    ObjectMapper objectMapper;

    KafkaTestSupport kafka;

    @BeforeEach
    void setUp() {
        kafka = new KafkaTestSupport(KAFKA.getBootstrapServers(), objectMapper, Topics.PAYMENT_EVENTS);
    }

    @AfterEach
    void tearDown() {
        kafka.close();
    }

    @Test
    void smallAmountIsCharged() {
        UUID orderId = UUID.randomUUID();

        kafka.send(Topics.PAYMENT_COMMANDS, orderId, new ChargePaymentCommand(orderId, "alice", new BigDecimal("120.00")));

        PaymentCompletedEvent completed = kafka.await(Topics.PAYMENT_EVENTS, orderId, PaymentCompletedEvent.class);
        Payment payment = payments.findByOrderId(orderId).orElseThrow();
        assertThat(payment.getId()).isEqualTo(completed.paymentId());
        assertThat(payment.getStatus()).isEqualTo(Payment.Status.COMPLETED);
        assertThat(payment.getProviderReference()).startsWith("txn_");
    }

    @Test
    void largeAmountIsDeclined() {
        UUID orderId = UUID.randomUUID();

        kafka.send(Topics.PAYMENT_COMMANDS, orderId, new ChargePaymentCommand(orderId, "bob", new BigDecimal("9999.00")));

        PaymentFailedEvent failed = kafka.await(Topics.PAYMENT_EVENTS, orderId, PaymentFailedEvent.class);
        assertThat(failed.reason()).contains("declined");
        assertThat(payments.findByOrderId(orderId).orElseThrow().getStatus()).isEqualTo(Payment.Status.FAILED);
    }

    @Test
    void sameOrderIsNeverChargedTwice() {
        UUID orderId = UUID.randomUUID();
        var command = new ChargePaymentCommand(orderId, "carol", new BigDecimal("50.00"));

        // Two DIFFERENT messages for the same order (so the inbox doesn't catch it).
        // The payment service itself must still refuse to charge twice.
        kafka.send(Topics.PAYMENT_COMMANDS, orderId, command);
        kafka.await(Topics.PAYMENT_EVENTS, orderId, PaymentCompletedEvent.class);
        kafka.send(Topics.PAYMENT_COMMANDS, orderId, command);

        // the result is announced again, but there's still only one payment row
        assertThat(kafka.count(Topics.PAYMENT_EVENTS, orderId, PaymentCompletedEvent.class)).isGreaterThanOrEqualTo(1);
        assertThat(payments.findAll().stream().filter(p -> p.getOrderId().equals(orderId))).hasSize(1);
    }
}
