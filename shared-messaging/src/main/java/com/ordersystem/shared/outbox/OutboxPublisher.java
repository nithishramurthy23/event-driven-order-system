package com.ordersystem.shared.outbox;

import com.ordersystem.shared.kafka.MessageHeaders;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Background job that moves messages from the outbox table to Kafka.
 *
 * The flow every half second (configurable):
 *   1. open a transaction
 *   2. lock up to N unsent rows (SKIP LOCKED, so other instances don't grab them)
 *   3. send each one to Kafka and WAIT for the broker to ack it
 *   4. mark it as published
 *   5. commit
 *
 * Delivery guarantee: at-least-once. If the app crashes after step 3 but
 * before step 5, the row is still "unpublished" and will be sent again on the
 * next run. That's fine because every consumer de-duplicates by message id
 * (see the inbox package). Exactly-once across a DB and Kafka isn't really
 * a thing, so "at-least-once + idempotent consumers" is the usual answer.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final int batchSize;

    public OutboxPublisher(OutboxRepository repository,
                           KafkaTemplate<String, String> kafkaTemplate,
                           MeterRegistry meterRegistry,
                           @Value("${outbox.batch-size:50}") int batchSize) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.batchSize = batchSize;

        // Shows up in Prometheus as outbox_pending_messages. If this number keeps
        // growing, Kafka is down or the publisher is stuck. Great thing to alert on.
        Gauge.builder("outbox.pending.messages", repository, OutboxRepository::countByPublishedAtIsNull)
                .description("Messages saved in the outbox but not yet sent to Kafka")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${outbox.poll-interval-ms:500}")
    @Transactional
    public void publishPending() {
        List<OutboxMessage> batch = repository.lockNextBatch(batchSize);
        for (OutboxMessage message : batch) {
            try {
                send(message);
                message.markPublished();
            } catch (Exception e) {
                // Stop at the first failure. Messages for the same order must go out
                // in order, so skipping ahead could deliver "PaymentCompleted" before
                // "StockReserved". The rows we already sent are still marked as
                // published when the transaction commits.
                log.warn("Could not publish outbox message {} ({}), will retry: {}",
                        message.getId(), message.getMessageType(), e.getMessage());
                message.markFailed(e.getMessage());
                break;
            }
        }
    }

    private void send(OutboxMessage message) throws Exception {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(message.getTopic(), message.getAggregateId(), message.getPayload());
        record.headers().add(MessageHeaders.MESSAGE_ID, message.getId().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(MessageHeaders.MESSAGE_TYPE, message.getMessageType().getBytes(StandardCharsets.UTF_8));

        // .get() makes this synchronous. Slower than fire-and-forget, but I only
        // mark the row as published once Kafka has actually confirmed it.
        kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);
        log.debug("Published {} for {} to {}", message.getMessageType(), message.getAggregateId(), message.getTopic());
    }

    /** Housekeeping: the table would grow forever otherwise. Runs once an hour. */
    @Scheduled(cron = "${outbox.cleanup-cron:0 0 * * * *}")
    @Transactional
    public void deleteOldPublishedMessages() {
        int deleted = repository.deletePublishedBefore(Instant.now().minus(Duration.ofDays(7)));
        if (deleted > 0) {
            log.info("Cleaned up {} old outbox messages", deleted);
        }
    }
}
