package com.ordersystem.shared.testing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ordersystem.shared.kafka.MessageHeaders;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Lets a test play the role of "the other services".
 *
 *   kafka.send(topic, orderId, new StockReservedEvent(orderId))   // pretend to be inventory
 *   kafka.await(topic, orderId, ChargePaymentCommand.class)       // check what we sent out
 *
 * Plain Kafka clients on purpose (not KafkaTemplate), so the test doesn't
 * share anything with the code under test.
 */
public class KafkaTestSupport implements AutoCloseable {

    private final ObjectMapper objectMapper;
    private final KafkaProducer<String, String> producer;
    private final KafkaConsumer<String, String> consumer;
    private final List<ConsumerRecord<String, String>> seen = new ArrayList<>();

    public KafkaTestSupport(String bootstrapServers, ObjectMapper objectMapper, String... topicsToWatch) {
        this.objectMapper = objectMapper;
        this.producer = new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
        this.consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class));
        this.consumer.subscribe(List.of(topicsToWatch));
    }

    /** Sends a message the same way the outbox publisher does. Returns the message id used. */
    public String send(String topic, Object key, Object payload) {
        return send(topic, key, payload, UUID.randomUUID().toString());
    }

    /** Same as above but with a fixed message id, handy for testing duplicate delivery. */
    public String send(String topic, Object key, Object payload, String messageId) {
        try {
            ProducerRecord<String, String> record =
                    new ProducerRecord<>(topic, key.toString(), objectMapper.writeValueAsString(payload));
            record.headers().add(MessageHeaders.MESSAGE_ID, messageId.getBytes(StandardCharsets.UTF_8));
            record.headers().add(MessageHeaders.MESSAGE_TYPE,
                    payload.getClass().getSimpleName().getBytes(StandardCharsets.UTF_8));
            producer.send(record).get();
            return messageId;
        } catch (Exception e) {
            throw new IllegalStateException("Test send failed", e);
        }
    }

    /** Waits (up to 30s) for a message of the given type with the given key, and parses it. */
    public <T> T await(String topic, Object key, Class<T> type) {
        ConsumerRecord<String, String> record = awaitRecord(r ->
                r.topic().equals(topic) && r.key().equals(key.toString()) && typeOf(r).equals(type.getSimpleName()));
        try {
            return objectMapper.readValue(record.value(), type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** How many messages of this type with this key have arrived so far (after a short extra poll). */
    public long count(String topic, Object key, Class<?> type) {
        pollOnce(Duration.ofSeconds(2));
        return seen.stream()
                .filter(r -> r.topic().equals(topic) && r.key().equals(key.toString()) && typeOf(r).equals(type.getSimpleName()))
                .count();
    }

    private ConsumerRecord<String, String> awaitRecord(Predicate<ConsumerRecord<String, String>> match) {
        Instant deadline = Instant.now().plusSeconds(30);
        while (Instant.now().isBefore(deadline)) {
            Optional<ConsumerRecord<String, String>> found = seen.stream().filter(match).findFirst();
            if (found.isPresent()) {
                return found.get();
            }
            pollOnce(Duration.ofMillis(250));
        }
        throw new AssertionError("Expected message never arrived. Seen so far: "
                + seen.stream().map(r -> r.topic() + "/" + typeOf(r) + "/" + r.key()).toList());
    }

    private void pollOnce(Duration timeout) {
        consumer.poll(timeout).forEach(seen::add);
    }

    private static String typeOf(ConsumerRecord<String, String> record) {
        var header = record.headers().lastHeader(MessageHeaders.MESSAGE_TYPE);
        return header == null ? "" : new String(header.value(), StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        producer.close();
        consumer.close();
    }
}
