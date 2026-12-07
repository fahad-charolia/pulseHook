package com.github.fahad_charolia.pulseHook.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;

public interface OutboxRepository extends JpaRepository<OutboxMessage, Long> {

    /** Rows that failed to publish at least once (Kafka trouble, or a poison row). */
    long countByAttemptsGreaterThan(int attempts);

    /** Creation time of the oldest waiting row, or null when the outbox is empty. */
    @Query("select min(o.createdAt) from OutboxMessage o")
    OffsetDateTime findOldestCreatedAt();

    /**
     * Locks up to {@code limit} oldest rows for the current transaction. SKIP LOCKED makes concurrent relays
     * (several instances) take DIFFERENT rows instead of waiting for each other, so no coordination is needed.
     */
    @Query(value = "SELECT * FROM outbox_messages ORDER BY id LIMIT :limit FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<OutboxMessage> lockBatch(@Param("limit") int limit);
}
