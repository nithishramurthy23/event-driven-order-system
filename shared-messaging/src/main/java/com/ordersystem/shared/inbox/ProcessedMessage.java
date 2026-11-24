package com.ordersystem.shared.inbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Just a record of "I've already handled the message with this id". */
@Entity
@Table(name = "processed_messages")
public class ProcessedMessage {

    @Id
    @Column(name = "message_id")
    private String messageId;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    // Rows are only ever inserted through the native INSERT ... ON CONFLICT query
    // in ProcessedMessageRepository, so there's no public constructor.
    protected ProcessedMessage() {
    }

    public String getMessageId() {
        return messageId;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}
