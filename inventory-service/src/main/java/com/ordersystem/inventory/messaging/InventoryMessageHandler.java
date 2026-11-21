package com.ordersystem.inventory.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ordersystem.inventory.domain.InventoryService;
import com.ordersystem.shared.events.OrderConfirmedEvent;
import com.ordersystem.shared.events.ReleaseStockCommand;
import com.ordersystem.shared.events.ReserveStockCommand;
import com.ordersystem.shared.events.Topics;
import com.ordersystem.shared.inbox.IdempotentConsumer;
import com.ordersystem.shared.kafka.IncomingMessage;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Entry point for everything Kafka sends to the inventory service.
 *
 *   inventory.commands : ReserveStockCommand, ReleaseStockCommand  (from the saga)
 *   order.events       : OrderConfirmedEvent                       (to finalise reserved stock)
 *
 * This class only does plumbing (dedupe, parse, route). The real logic is in InventoryService.
 */
@Component
public class InventoryMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(InventoryMessageHandler.class);

    private final InventoryService inventory;
    private final IdempotentConsumer idempotentConsumer;
    private final ObjectMapper objectMapper;

    public InventoryMessageHandler(InventoryService inventory, IdempotentConsumer idempotentConsumer, ObjectMapper objectMapper) {
        this.inventory = inventory;
        this.idempotentConsumer = idempotentConsumer;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = {Topics.INVENTORY_COMMANDS, Topics.ORDER_EVENTS})
    @Transactional
    public void onMessage(ConsumerRecord<String, String> record) {
        IncomingMessage message = IncomingMessage.from(record);

        if (!idempotentConsumer.firstTime(message.id())) {
            log.info("Skipping duplicate message {} ({})", message.id(), message.type());
            return;
        }

        if (message.is(ReserveStockCommand.class)) {
            inventory.reserve(message.as(ReserveStockCommand.class, objectMapper));
        } else if (message.is(ReleaseStockCommand.class)) {
            inventory.release(message.as(ReleaseStockCommand.class, objectMapper).orderId());
        } else if (message.is(OrderConfirmedEvent.class)) {
            inventory.commit(message.as(OrderConfirmedEvent.class, objectMapper).orderId());
        } else {
            log.debug("Ignoring message type {}", message.type());
        }
    }
}
