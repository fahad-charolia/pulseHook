package com.github.fahad_charolia.pulseHook.delivery.repository;

import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.delivery.domain.enums.DeliveryAttemptStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

@Repository
public interface DeliveryAttemptRepository extends JpaRepository<DeliveryAttempt, String> {

    boolean existsByEventEventIdAndEndpointEndpointIdAndStatus(String eventId, String endpointId, DeliveryAttemptStatus status);

    List<DeliveryAttempt> findByEventEventIdOrderByAttemptNumberAsc(String eventId);

    List<DeliveryAttempt> findByEventEventId(String eventId);

    @EntityGraph(value = "DeliveryAttempt.withEvent", type = EntityGraph.EntityGraphType.FETCH)
    @Query("""
    SELECT a FROM DeliveryAttempt a
    WHERE a.status = 'FAILED'
        AND a.nextRetryAt <= :now
    ORDER BY a.nextRetryAt ASC
    """)
    List<DeliveryAttempt> findRetriableAttempts(OffsetDateTime now, Pageable pageable);

    @EntityGraph(value = "DeliveryAttempt.withEndpoint", type = EntityGraph.EntityGraphType.FETCH)
    @Query("""
    SELECT a FROM DeliveryAttempt a
    WHERE a.event.eventId = :eventId
        AND a.status = 'FAILED'
        AND a.attemptNumber = (
            SELECT MAX(a2.attemptNumber) FROM DeliveryAttempt a2
            WHERE a2.event = a.event
                AND a2.endpoint = a.endpoint
      )
    """)
    List<DeliveryAttempt> findFailedAttemptsByEventId(String eventId);

    @Query("""
    SELECT a FROM DeliveryAttempt a
    WHERE a.event.eventId = :eventId
      AND a.status  = 'FAILED'
      AND a.nextRetryAt IS NULL
      AND a.attemptNumber = (
          SELECT MAX(a2.attemptNumber) FROM DeliveryAttempt a2
          WHERE a2.event = a.event
            AND a2.endpoint = a.endpoint
      )
    """)
    List<DeliveryAttempt> findFailedAttemptsWithNoRetryScheduled(String eventId);

}
