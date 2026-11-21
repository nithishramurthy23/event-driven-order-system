package com.ordersystem.shared.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

import java.nio.charset.StandardCharsets;

/**
 * Small wrapper around a raw Kafka record so the handlers can do
 *
 *   IncomingMessage msg = IncomingMessage.from(record);
 *   if (msg.is(StockReservedEvent.class)) { ... }
 *
 * instead of digging through headers every time.
 */
public record IncomingMessage(String id, String type, String key, String payload) {

    public static IncomingMessage from(ConsumerRecord<String, String> record) {
        return new IncomingMessage(
                header(record, MessageHeaders.MESSAGE_ID),
                header(record, MessageHeaders.MESSAGE_TYPE),
                record.key(),
                record.value());
    }

    /** True if this message carries the given record type, e.g. msg.is(StockReservedEvent.class). */
    public boolean is(Class<?> type) {
        return type.getSimpleName().equals(this.type);
    }

    public <T> T as(Class<T> type, ObjectMapper objectMapper) {
        try {
            return objectMapper.readValue(payload, type);
        } catch (JsonProcessingException e) {
            // A message we can't even parse will never succeed, so don't retry it.
            throw new PoisonMessageException("Bad JSON for " + type.getSimpleName() + " in message " + id, e);
        }
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null) {
            throw new PoisonMessageException("Missing header '" + name + "' on " + record.topic() + "@" + record.offset());
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
