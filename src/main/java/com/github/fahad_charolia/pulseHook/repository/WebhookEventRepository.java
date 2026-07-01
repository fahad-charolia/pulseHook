package com.github.fahad_charolia.pulseHook.repository;

import com.github.fahad_charolia.pulseHook.domain.WebhookEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface WebhookEventRepository extends JpaRepository<WebhookEvent, String> {

    Optional<WebhookEvent> findByTenantIdAndEventId(String tenantId, String eventId);

}
