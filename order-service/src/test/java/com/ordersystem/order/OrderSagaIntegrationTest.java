package com.ordersystem.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ordersystem.order.api.CreateOrderRequest;
import com.ordersystem.order.domain.Order;
import com.ordersystem.order.domain.OrderRepository;
import com.ordersystem.order.domain.OrderService;
import com.ordersystem.order.domain.OrderStatus;
import com.ordersystem.shared.events.ChargePaymentCommand;
import com.ordersystem.shared.events.OrderCancelledEvent;
import com.ordersystem.shared.events.OrderConfirmedEvent;
import com.ordersystem.shared.events.PaymentCompletedEvent;
import com.ordersystem.shared.events.PaymentFailedEvent;
import com.ordersystem.shared.events.ReleaseStockCommand;
import com.ordersystem.shared.events.ReserveStockCommand;
import com.ordersystem.shared.events.StockRejectedEvent;
import com.ordersystem.shared.events.StockReservedEvent;
import com.ordersystem.shared.events.Topics;
import com.ordersystem.shared.testing.AbstractIntegrationTest;
import com.ordersystem.shared.testing.KafkaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Drives the saga from the outside.
 *
 * The test plays the inventory and payment services: it reads the commands
 * the order service sends out and replies with events, then checks the
 * order ends up in the right state.
 */
@SpringBootTest
class OrderSagaIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    OrderService orderService;

    @Autowired
    OrderRepository orders;

    @Autowired
    ObjectMapper objectMapper;

    KafkaTestSupport kafka;

    @BeforeEach
    void setUp() {
        kafka = new KafkaTestSupport(KAFKA.getBootstrapServers(), objectMapper,
                Topics.INVENTORY_COMMANDS, Topics.PAYMENT_COMMANDS, Topics.ORDER_EVENTS);
    }

    @AfterEach
    void tearDown() {
        kafka.close();
    }

    private UUID placeOrder(String price) {
        var request = new CreateOrderRequest("customer-42",
                List.of(new CreateOrderRequest.Item("PHONE-001", 2, new BigDecimal(price))));
        return orderService.placeOrder(UUID.randomUUID().toString(), request).order().getId();
    }

    private OrderStatus statusOf(UUID id) {
        return orders.findById(id).map(Order::getStatus).orElseThrow();
    }

    @Test
    void happyPath_orderIsConfirmed() {
        UUID orderId = placeOrder("100.00");

        // 1. order service asks inventory to reserve stock
        ReserveStockCommand reserve = kafka.await(Topics.INVENTORY_COMMANDS, orderId, ReserveStockCommand.class);
        assertThat(reserve.lines()).hasSize(1);
        assertThat(reserve.lines().get(0).quantity()).isEqualTo(2);

        // 2. "inventory" says OK -> order service asks payment to charge the total
        kafka.send(Topics.INVENTORY_EVENTS, orderId, new StockReservedEvent(orderId));
        ChargePaymentCommand charge = kafka.await(Topics.PAYMENT_COMMANDS, orderId, ChargePaymentCommand.class);
        assertThat(charge.amount()).isEqualByComparingTo("200.00");

        // 3. "payment" says OK -> order is confirmed and the world is told
        kafka.send(Topics.PAYMENT_EVENTS, orderId, new PaymentCompletedEvent(orderId, UUID.randomUUID()));
        kafka.await(Topics.ORDER_EVENTS, orderId, OrderConfirmedEvent.class);
        await().atMost(Duration.ofSeconds(10)).until(() -> statusOf(orderId) == OrderStatus.CONFIRMED);
    }

    @Test
    void outOfStock_orderIsCancelled() {
        UUID orderId = placeOrder("100.00");
        kafka.await(Topics.INVENTORY_COMMANDS, orderId, ReserveStockCommand.class);

        kafka.send(Topics.INVENTORY_EVENTS, orderId, new StockRejectedEvent(orderId, "Not enough stock"));

        OrderCancelledEvent cancelled = kafka.await(Topics.ORDER_EVENTS, orderId, OrderCancelledEvent.class);
        assertThat(cancelled.reason()).isEqualTo("Not enough stock");
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
        // nothing was reserved, so no payment should ever be requested
        assertThat(kafka.count(Topics.PAYMENT_COMMANDS, orderId, ChargePaymentCommand.class)).isZero();
    }

    @Test
    void paymentFails_stockIsReleased() {
        UUID orderId = placeOrder("100.00");
        kafka.await(Topics.INVENTORY_COMMANDS, orderId, ReserveStockCommand.class);
        kafka.send(Topics.INVENTORY_EVENTS, orderId, new StockReservedEvent(orderId));
        kafka.await(Topics.PAYMENT_COMMANDS, orderId, ChargePaymentCommand.class);

        kafka.send(Topics.PAYMENT_EVENTS, orderId, new PaymentFailedEvent(orderId, "Card declined"));

        // the compensating command goes back to inventory
        ReleaseStockCommand release = kafka.await(Topics.INVENTORY_COMMANDS, orderId, ReleaseStockCommand.class);
        assertThat(release.reason()).isEqualTo("Card declined");
        await().atMost(Duration.ofSeconds(10)).until(() -> statusOf(orderId) == OrderStatus.CANCELLED);
    }

    @Test
    void duplicateEventIsHandledOnlyOnce() {
        UUID orderId = placeOrder("100.00");
        kafka.await(Topics.INVENTORY_COMMANDS, orderId, ReserveStockCommand.class);

        // Kafka delivers the SAME message (same message id) twice
        String messageId = UUID.randomUUID().toString();
        kafka.send(Topics.INVENTORY_EVENTS, orderId, new StockReservedEvent(orderId), messageId);
        kafka.send(Topics.INVENTORY_EVENTS, orderId, new StockReservedEvent(orderId), messageId);

        kafka.await(Topics.PAYMENT_COMMANDS, orderId, ChargePaymentCommand.class);
        // without the inbox check, the second copy would throw (PENDING -> STOCK_RESERVED twice)
        // or worse, ask for payment twice
        assertThat(kafka.count(Topics.PAYMENT_COMMANDS, orderId, ChargePaymentCommand.class)).isEqualTo(1);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.STOCK_RESERVED);
    }
}
