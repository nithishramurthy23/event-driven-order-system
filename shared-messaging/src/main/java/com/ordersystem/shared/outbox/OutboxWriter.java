package com.ordersystem.shared.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only way services should "send" a Kafka message.
 *
 * It doesn't actually talk to Kafka. It just inserts a row in the outbox table.
 *
 * Propagation.MANDATORY means: this method refuses to run unless there's
 * already a transaction open. That's deliberate. The whole point of the outbox
 * is that the message is saved together with the business change, so calling
 * this outside a transaction is a bug and I want it to blow up loudly.
 */
@Component
public class OutboxWriter {

    private final OutboxRepository repository;
    private final ObjectMapper objectMapper;

    public OutboxWriter(OutboxRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void write(String topic, String aggregateId, Object message) {
        String json;
        try {
            json = objectMapper.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Could not serialize " + message.getClass().getSimpleName(), e);
        }
        // The class name (e.g. "StockReservedEvent") travels as a Kafka header,
        // so the consumer knows which record to deserialize the JSON into.
        String type = message.getClass().getSimpleName();
        repository.save(new OutboxMessage(topic, aggregateId, type, json));
    }
}
