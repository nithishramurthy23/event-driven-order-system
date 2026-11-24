package com.ordersystem.shared.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * A row in the outbox table = a Kafka message that is waiting to be sent.
 *
 * Why not just call kafkaTemplate.send() directly? Because then I'd have two
 * separate systems (Postgres and Kafka) and no way to update both atomically.
 * If the DB commit works but the Kafka send fails (or the other way round),
 * the services end up disagreeing about what happened.
 *
 * With the outbox, the business change and the "message to send" are saved in
 * the SAME database transaction. A background job (OutboxPublisher) then reads
 * the table and pushes rows to Kafka. See docs/04-outbox-pattern.md.
 */
@Entity
@Table(name = "outbox_messages")
public class OutboxMessage {

    @Id
    private UUID id;

    /** Used as the Kafka key, so all messages for one order land on the same partition (= stay in order). */
    @Column(name = "aggregate_id", nullable = false)
    private String aggregateId;

    @Column(nullable = false)
    private String topic;

    @Column(name = "message_type", nullable = false)
    private String messageType;

    @Column(nullable = false, columnDefinition = "text")
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "last_error")
    private String lastError;

    protected OutboxMessage() {
        // for JPA
    }

    public OutboxMessage(String topic, String aggregateId, String messageType, String payload) {
        this.id = UUID.randomUUID();
        this.topic = topic;
        this.aggregateId = aggregateId;
        this.messageType = messageType;
        this.payload = payload;
        this.createdAt = Instant.now();
    }

    public void markPublished() {
        this.publishedAt = Instant.now();
        this.lastError = null;
    }

    public void markFailed(String error) {
        this.attempts++;
        // keep the column from overflowing if the exception message is huge (column is VARCHAR(1000))
        this.lastError = error == null ? null : error.substring(0, Math.min(error.length(), 1000));
    }

    public UUID getId() {
        return id;
    }

    public String getAggregateId() {
        return aggregateId;
    }

    public String getTopic() {
        return topic;
    }

    public String getMessageType() {
        return messageType;
    }

    public String getPayload() {
        return payload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public int getAttempts() {
        return attempts;
    }
}
