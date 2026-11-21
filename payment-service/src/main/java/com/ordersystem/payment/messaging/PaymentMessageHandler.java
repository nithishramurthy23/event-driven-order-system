package com.ordersystem.payment.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ordersystem.payment.domain.PaymentService;
import com.ordersystem.shared.events.ChargePaymentCommand;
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
 * Listens on payment.commands.
 *
 * Heads up: the provider call happens inside the DB transaction, so a slow
 * provider holds a DB connection for that long. Fine for this project. In a
 * high-traffic system I'd split it: save a PENDING payment, commit, call the
 * provider, then save the result in a second transaction.
 */
@Component
public class PaymentMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(PaymentMessageHandler.class);

    private final PaymentService paymentService;
    private final IdempotentConsumer idempotentConsumer;
    private final ObjectMapper objectMapper;

    public PaymentMessageHandler(PaymentService paymentService, IdempotentConsumer idempotentConsumer, ObjectMapper objectMapper) {
        this.paymentService = paymentService;
        this.idempotentConsumer = idempotentConsumer;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = Topics.PAYMENT_COMMANDS)
    @Transactional
    public void onMessage(ConsumerRecord<String, String> record) {
        IncomingMessage message = IncomingMessage.from(record);

        if (!idempotentConsumer.firstTime(message.id())) {
            log.info("Skipping duplicate message {} ({})", message.id(), message.type());
            return;
        }

        if (message.is(ChargePaymentCommand.class)) {
            paymentService.charge(message.as(ChargePaymentCommand.class, objectMapper));
        } else {
            log.debug("Ignoring message type {}", message.type());
        }
    }
}
