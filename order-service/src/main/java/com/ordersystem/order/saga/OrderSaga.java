package com.ordersystem.order.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ordersystem.order.domain.Order;
import com.ordersystem.order.domain.OrderNotFoundException;
import com.ordersystem.order.domain.OrderRepository;
import com.ordersystem.shared.events.ChargePaymentCommand;
import com.ordersystem.shared.events.OrderCancelledEvent;
import com.ordersystem.shared.events.OrderConfirmedEvent;
import com.ordersystem.shared.events.PaymentCompletedEvent;
import com.ordersystem.shared.events.PaymentFailedEvent;
import com.ordersystem.shared.events.ReleaseStockCommand;
import com.ordersystem.shared.events.StockRejectedEvent;
import com.ordersystem.shared.events.StockReservedEvent;
import com.ordersystem.shared.events.Topics;
import com.ordersystem.shared.inbox.IdempotentConsumer;
import com.ordersystem.shared.kafka.IncomingMessage;
import com.ordersystem.shared.outbox.OutboxWriter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * The saga orchestrator. This class is the "brain" of the whole flow.
 *
 * It listens to what the inventory and payment services report back and
 * decides the next step:
 *
 *   StockReserved    -> ask payment to charge          (move forward)
 *   StockRejected    -> cancel the order               (nothing to undo)
 *   PaymentCompleted -> confirm the order              (done, happy path)
 *   PaymentFailed    -> release the stock + cancel     (compensate step 1)
 *
 * Every handler runs inside one DB transaction that:
 *   - records the message id (so a duplicate is ignored)
 *   - updates the order
 *   - writes the next command/event to the outbox
 * So the order status and "what to tell the other services" can never get out of sync.
 *
 * I went with orchestration (one service in charge) instead of choreography
 * (everyone reacts to everyone) because the whole flow is readable in one file.
 * The trade-offs are in docs/03-saga-pattern.md.
 */
@Component
public class OrderSaga {

    private static final Logger log = LoggerFactory.getLogger(OrderSaga.class);

    private final OrderRepository orders;
    private final OutboxWriter outbox;
    private final IdempotentConsumer idempotentConsumer;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;

    public OrderSaga(OrderRepository orders,
                     OutboxWriter outbox,
                     IdempotentConsumer idempotentConsumer,
                     ObjectMapper objectMapper,
                     MeterRegistry meterRegistry) {
        this.orders = orders;
        this.outbox = outbox;
        this.idempotentConsumer = idempotentConsumer;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
    }

    @KafkaListener(topics = {Topics.INVENTORY_EVENTS, Topics.PAYMENT_EVENTS})
    @Transactional
    public void onMessage(ConsumerRecord<String, String> record) {
        IncomingMessage message = IncomingMessage.from(record);

        if (!idempotentConsumer.firstTime(message.id())) {
            log.info("Skipping duplicate message {} ({})", message.id(), message.type());
            return;
        }

        if (message.is(StockReservedEvent.class)) {
            onStockReserved(message.as(StockReservedEvent.class, objectMapper));
        } else if (message.is(StockRejectedEvent.class)) {
            onStockRejected(message.as(StockRejectedEvent.class, objectMapper));
        } else if (message.is(PaymentCompletedEvent.class)) {
            onPaymentCompleted(message.as(PaymentCompletedEvent.class, objectMapper));
        } else if (message.is(PaymentFailedEvent.class)) {
            onPaymentFailed(message.as(PaymentFailedEvent.class, objectMapper));
        } else {
            // Not an error: another service might add new event types we don't care about yet.
            log.debug("Ignoring message type {}", message.type());
        }
    }

    private void onStockReserved(StockReservedEvent event) {
        Order order = load(event.orderId());
        order.stockReserved();
        log.info("Order {}: stock reserved, asking for payment of {}", order.getId(), order.getTotalAmount());

        send(Topics.PAYMENT_COMMANDS, order.getId(),
                new ChargePaymentCommand(order.getId(), order.getCustomerId(), order.getTotalAmount()));
    }

    private void onStockRejected(StockRejectedEvent event) {
        Order order = load(event.orderId());
        order.cancel(event.reason());
        log.info("Order {}: cancelled, stock rejected ({})", order.getId(), event.reason());

        // Nothing was reserved, so there's nothing to compensate. Just announce it.
        send(Topics.ORDER_EVENTS, order.getId(), new OrderCancelledEvent(order.getId(), event.reason()));
        countOutcome("cancelled", "inventory");
    }

    private void onPaymentCompleted(PaymentCompletedEvent event) {
        Order order = load(event.orderId());
        order.confirm();
        log.info("Order {}: payment {} done, order CONFIRMED", order.getId(), event.paymentId());

        send(Topics.ORDER_EVENTS, order.getId(), new OrderConfirmedEvent(order.getId()));
        countOutcome("confirmed", "none");
    }

    private void onPaymentFailed(PaymentFailedEvent event) {
        Order order = load(event.orderId());
        order.cancel(event.reason());
        log.info("Order {}: payment failed ({}), releasing stock", order.getId(), event.reason());

        // Compensating action: stock was reserved in step 1, so give it back.
        send(Topics.INVENTORY_COMMANDS, order.getId(), new ReleaseStockCommand(order.getId(), event.reason()));
        send(Topics.ORDER_EVENTS, order.getId(), new OrderCancelledEvent(order.getId(), event.reason()));
        countOutcome("cancelled", "payment");
    }

    private Order load(UUID orderId) {
        // If this throws, the error handler retries and finally parks the message in the DLT.
        return orders.findById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    /**
     * "Send" really means "save to the outbox table". The order id is the Kafka key,
     * so every message about one order lands on the same partition and stays in order.
     */
    private void send(String topic, UUID orderId, Object message) {
        outbox.write(topic, orderId.toString(), message);
    }

    /** Prometheus: saga_outcomes_total{outcome="cancelled", failed_step="payment"} */
    private void countOutcome(String outcome, String failedStep) {
        meterRegistry.counter("saga.outcomes", "outcome", outcome, "failed_step", failedStep).increment();
    }
}
