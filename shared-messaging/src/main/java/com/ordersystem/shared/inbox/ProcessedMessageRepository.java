package com.ordersystem.shared.inbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedMessageRepository extends JpaRepository<ProcessedMessage, String> {

    /**
     * Returns 1 if the id was inserted (first time we see this message)
     * and 0 if it was already there (duplicate).
     *
     * ON CONFLICT DO NOTHING lets Postgres handle the race for me: if two
     * threads try to insert the same id, one wins and the other gets 0.
     */
    @Modifying
    @Query(value = """
            INSERT INTO processed_messages (message_id, processed_at)
            VALUES (:messageId, now())
            ON CONFLICT (message_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("messageId") String messageId);
}
