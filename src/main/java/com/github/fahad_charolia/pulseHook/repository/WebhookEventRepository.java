package com.github.fahad_charolia.pulseHook.repository;

import com.github.fahad_charolia.pulseHook.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.domain.enums.EventStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface WebhookEventRepository extends JpaRepository<WebhookEvent, String> {

    Optional<WebhookEvent> findByTenantIdAndEventId(String tenantId, String eventId);

    Optional<WebhookEvent> findByTenantIdAndIdempotencyKey(String tenantId, String idempotencyKey);

    @Query("SELECT e FROM WebhookEvent e WHERE e.status = 'PENDING' AND e.createdAt < :cutoff AND NOT EXISTS (SELECT 1 FROM DeliveryAttempt da WHERE da.event = e)")
    List<WebhookEvent> findStuckPendingEvents(OffsetDateTime cutoff, Pageable pageable);

    // Case 1: PENDING, zero attempt rows → first publish never confirmed
    @Query("""
    SELECT e FROM WebhookEvent e
    WHERE e.status = ('PENDING', 'FAILED')
      AND e.createdAt < :cutoff
      AND NOT EXISTS (
          SELECT 1 FROM DeliveryAttempt a
          WHERE a.eventId = e.eventId
      )
    """)
    List<WebhookEvent> findNeverDeliveredEvents(OffsetDateTime cutoff, Pageable pageable);

    // Case 2: PENDING, has attempt rows but no future nextRetryAt
    //   → retry republish failed or scheduler crashed mid-flight
    @Query("""
    SELECT DISTINCT e FROM WebhookEvent e
    WHERE e.status = ('PENDING', 'FAILED')
      AND e.createdAt < :cutoff
      AND EXISTS (
          SELECT 1 FROM DeliveryAttempt a
          WHERE a.eventId = e.eventId
      )
      AND NOT EXISTS (
          SELECT 1 FROM DeliveryAttempt a2
          WHERE a2.eventId    = e.eventId
            AND a2.nextRetryAt IS NOT NULL
            AND a2.nextRetryAt > :now
      )
    """)
    List<WebhookEvent> findStuckRetryingEvents(OffsetDateTime cutoff, OffsetDateTime now, Pageable pageable);

    @Modifying
    @Query("UPDATE WebhookEvent we set we.status = :status WHERE we.eventId = :eventId")
    void updateStatus(String eventId, EventStatus status);
}
