package com.github.fahad_charolia.pulseHook.event.repository;

import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import jakarta.persistence.Tuple;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface WebhookEventRepository extends JpaRepository<WebhookEvent, String> {

    Optional<WebhookEvent> findByEventIdAndTenantTenantId(String eventId, String tenantId);

    @EntityGraph(value = "WebhookEvent.withAttempts", type = EntityGraph.EntityGraphType.FETCH)
    Optional<WebhookEvent> findDetailByEventIdAndTenantTenantId(String eventId, String tenantId);

    Optional<WebhookEvent> findByTenantTenantIdAndIdempotencyKey(String tenantId, String idempotencyKey);

    boolean existsByTenantTenantIdAndEventId(String tenantId, String eventId);

    Page<WebhookEvent> findByTenantTenantIdAndStatus(String tenantId, EventStatus status, Pageable pageable);

    long countByStatus(EventStatus status);

    // Case 1: PENDING, zero attempt rows → first publish never confirmed
    @Query("""
    SELECT e FROM WebhookEvent e
    WHERE e.status IN ('PENDING', 'FAILED')
      AND e.createdAt < :cutoff
      AND NOT EXISTS (
          SELECT 1 FROM DeliveryAttempt a
          WHERE a.event = e
      )
      AND NOT EXISTS (SELECT 1 FROM OutboxMessage o WHERE o.eventId = e.eventId)
    """)
    List<WebhookEvent> findNeverDeliveredEvents(OffsetDateTime cutoff, Pageable pageable);

    // Case 2: PENDING, has attempt rows but no future nextRetryAt
    //   → the retry never happened (e.g. the outbox row was dropped or the worker died before recording)
    @Query("""
    SELECT DISTINCT e FROM WebhookEvent e
    WHERE e.status IN ('PENDING', 'FAILED')
      AND e.createdAt < :cutoff
      AND EXISTS (
          SELECT 1 FROM DeliveryAttempt a
          WHERE a.event = e
      )
      AND NOT EXISTS (
          SELECT 1 FROM DeliveryAttempt a2
          WHERE a2.event = e
            AND a2.nextRetryAt IS NOT NULL
            AND a2.nextRetryAt > :now
      )
      AND NOT EXISTS (SELECT 1 FROM OutboxMessage o WHERE o.eventId = e.eventId)
    """)
    List<WebhookEvent> findStuckRetryingEvents(OffsetDateTime cutoff, OffsetDateTime now, Pageable pageable);

    @Query("""
    SELECT e.tenant.tenantId as tenantId, COUNT(e) as count
    FROM WebhookEvent e
    WHERE e.status IN ('PENDING', 'FAILED')
    GROUP BY e.tenant.tenantId
    """)
    List<Tuple> countPendingByTenant();

    @Modifying
    @Query("UPDATE WebhookEvent we set we.status = :status WHERE we.eventId = :eventId")
    void updateStatus(String eventId, EventStatus status);
}
