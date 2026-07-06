package com.github.fahad_charolia.pulseHook.repository;

import com.github.fahad_charolia.pulseHook.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.domain.enums.DeliveryAttemptStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

@Repository
public interface DeliveryAttemptRepository extends JpaRepository<DeliveryAttempt, String> {

    boolean existsByEventIdAndEndpointIdAndStatus(String eventId, String endpointId, DeliveryAttemptStatus status);

    @Query("SELECT a FROM DeliveryAttempt a WHERE a.status = 'FAILED' AND a.nextRetryAt <= :now ORDER BY a.nextRetryAt ASC")
    List<DeliveryAttempt> findRetriableAttempts(OffsetDateTime now, Pageable pageable);

}
