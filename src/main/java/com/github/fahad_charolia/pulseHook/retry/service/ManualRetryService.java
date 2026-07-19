package com.github.fahad_charolia.pulseHook.retry.service;

import com.github.fahad_charolia.pulseHook.circuitbreaker.CircuitBreakerManager;
import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.common.exception.ApiException;
import com.github.fahad_charolia.pulseHook.common.exception.CircuitBreakerOpenException;
import com.github.fahad_charolia.pulseHook.retry.dto.ManualRetryResponse;
import com.github.fahad_charolia.pulseHook.messaging.EventPublisher;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class ManualRetryService {

    private final WebhookEventRepository eventRepository;
    private final DeliveryAttemptRepository attemptRepository;
    private final EventPublisher eventPublisher;
    private final CircuitBreakerManager circuitBreakerManager;

    @Transactional
    public ManualRetryResponse retry(String eventId, Tenant tenant){
        String tenantId = tenant.getTenantId();
        WebhookEvent event = eventRepository.findByEventIdAndTenantTenantId(eventId, tenantId)
                .orElseThrow(() -> new ApiException("NOT_FOUND", "Event not found", 404));

        if(!Set.of(EventStatus.DEAD_LETTERED, EventStatus.FAILED).contains(event.getStatus())){
            throw new ApiException(
                    "INVALID_STATE",
                    "Only DEAD_LETTERED or FAILED events can be manually retried. "
                    + "Current state: " + event.getStatus(),
                    409
            );
        }

        // Find all endpoints that do NOT have a SUCCESS attempt for this event.
        // These are the only endpoints that need retrying.
        // Endpoints that already succeeded must not receive another delivery.
        List<DeliveryAttempt> failedAttempts = attemptRepository.findFailedAttemptsByEventId(eventId);

        if (failedAttempts.isEmpty()) {
            // All endpoints succeeded — nothing to retry.
            // This can happen if the event status is stale.
            eventRepository.updateStatus(eventId, EventStatus.DELIVERED);
            throw new ApiException("NOTHING_TO_RETRY", "All endpoints have already been successfully delivered", 409);
        }

        List<String> republishedToEndpoint =  new ArrayList<>();
        for (DeliveryAttempt attempt : failedAttempts) {
            int nextAttemptNumber = attempt.getAttemptNumber() + 1;

            WebhookEndpoint endpoint = attempt.getEndpoint();
            String endpointId = endpoint.getEndpointId();

            // Verify the endpoint still exists and is active.
            // It may have been deactivated since the original failure.
            boolean endpointActive = endpoint.isActive();

            if (!endpointActive) {
                log.info("Skipping manual retry for deactivated endpoint={} event={}", endpointId, eventId);
                continue;
            }

            // Check circuit state before publishing.
            // If OPEN, there's no point queuing the retry — it will fast-fail
            // in the worker immediately. Tell the tenant so they can either wait
            // for auto-recovery (60s) or manually reset via
            // POST /api/endpoints/{endpointId}/circuit/reset first.
            String circuitState = circuitBreakerManager.getState(attempt.getEndpoint().getEndpointId());
            if ("OPEN".equals(circuitState)) {
                throw new CircuitBreakerOpenException(attempt.getEndpoint().getEndpointId());
            }

            eventRepository.updateStatus(eventId, EventStatus.PENDING);

            attempt.setNextRetryAt(null);
            attemptRepository.save(attempt);

            // Targeted — only this endpoint, not a fan-out
            eventPublisher.publishEvent(event, nextAttemptNumber, endpointId);
            republishedToEndpoint.add(endpointId);
        }

        log.info("Manual retry triggered: event={} republishedToEndpoints={}", eventId, republishedToEndpoint.size());
        return new ManualRetryResponse(eventId, EventStatus.PENDING, republishedToEndpoint);
    }

}
