package com.ordersystem.shared.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxRepository extends JpaRepository<OutboxMessage, UUID> {

    /**
     * Grab the next batch of unsent messages and lock them.
     *
     * "FOR UPDATE SKIP LOCKED" is the important part. If I run two copies of
     * the same service, both publishers poll the table. Without SKIP LOCKED they
     * would both pick the same rows and send duplicates (or block each other).
     * With it, instance A locks rows 1-50 and instance B just skips them and
     * takes the next ones.
     */
    @Query(value = """
            SELECT * FROM outbox_messages
            WHERE published_at IS NULL
            ORDER BY created_at
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxMessage> lockNextBatch(@Param("limit") int limit);

    long countByPublishedAtIsNull();

    List<OutboxMessage> findByAggregateIdOrderByCreatedAt(String aggregateId);

    @Modifying
    @Query("DELETE FROM OutboxMessage m WHERE m.publishedAt IS NOT NULL AND m.publishedAt < :before")
    int deletePublishedBefore(@Param("before") Instant before);
}
