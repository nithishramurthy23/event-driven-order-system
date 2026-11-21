package com.ordersystem.shared.inbox;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Kafka can and will give you the same message more than once
 * (a consumer crashes before committing its offset, a rebalance happens,
 * the outbox publisher re-sends after a crash, ...).
 *
 * So every handler starts with:
 *
 *   if (!idempotentConsumer.firstTime(message.id())) return;
 *
 * The check runs in the same transaction as the business change. If the
 * handler throws, the "processed" row is rolled back too, and the retry
 * gets a fair second chance. If the handler succeeds, both commit together.
 * This is often called the "inbox" pattern.
 */
@Component
public class IdempotentConsumer {

    private final ProcessedMessageRepository repository;

    public IdempotentConsumer(ProcessedMessageRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstTime(String messageId) {
        return repository.insertIfAbsent(messageId) == 1;
    }
}
