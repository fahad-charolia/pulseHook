package com.github.fahad_charolia.pulseHook.repository;

import com.github.fahad_charolia.pulseHook.domain.DeliveryAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface DeliveryAttemptRepository extends JpaRepository<DeliveryAttempt, String> {
}
