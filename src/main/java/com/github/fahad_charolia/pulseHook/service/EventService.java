package com.github.fahad_charolia.pulseHook.service;

import com.github.fahad_charolia.pulseHook.domain.Tenant;
import com.github.fahad_charolia.pulseHook.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.dto.IdempotencyResult;
import com.github.fahad_charolia.pulseHook.dto.PublishEventRequest;
import com.github.fahad_charolia.pulseHook.dto.PublishEventResponse;
import com.github.fahad_charolia.pulseHook.exception.ApiException;
import com.github.fahad_charolia.pulseHook.repository.WebhookEventRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;

@Service
@RequiredArgsConstructor
@Slf4j
public class EventService {

    private static final int MAX_PAYLOAD_BYTES = 1024 * 1024;

    private final RateLimitService rateLimitService;
    private final IdempotencyService idempotencyService;
    private final WebhookEventRepository webhookEventRepository;
    private final ObjectMapper objectMapper;

    @Transactional
    public PublishEventResponse ingest(Tenant tenant, PublishEventRequest eventRequest) {

        // 1. Rate limit check before doing any work
        rateLimitService.checkLimit(tenant);

        // 2. Payload size guard
        String payload = objectMapper.writeValueAsString(eventRequest.getPayload());
        if (payload.getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            throw new ApiException("PAYLOAD_TOO_LARGE", "Payload exceeds 1MB limit", 413);
        }

        // 3. Idempotency check (Redis SET NX — atomic)
        //    If this key already exists: returns the original event_id immediately
        //    without touching PostgreSQL at all.
        IdempotencyResult idem = idempotencyService.checkAndSet(tenant.getTenantId(), eventRequest.getIdempotencyKey());

        if (!idem.isNew()) {
            // Duplicate request — return the original event status (idempotent 200)
            log.info("Duplicate event for key={} tenant={}", eventRequest.getIdempotencyKey(), tenant.getTenantId());
            WebhookEvent existingEvent = webhookEventRepository.findById(idem.getExistingEventId())
                    .orElseThrow(() -> new ApiException("NOT_FOUND", "Existing event not found", 404));
            return PublishEventResponse.duplicate(existingEvent);
        }

        // 4. Build and persist the event
        WebhookEvent event = new WebhookEvent();
        event.setEventId(idem.getNewEventId()); // ID was generated inside checkAndSet
        event.setTenant(tenant);
        event.setEventType(eventRequest.getEventType());
        event.setPayload(eventRequest.getPayload());
        event.setIdempotencyKey(eventRequest.getIdempotencyKey());
        event.setStatus(EventStatus.PENDING);

        webhookEventRepository.save(event);

        log.info("Event ingested: id={} type={} tenant={}", event.getEventId(), event.getEventType(), tenant.getTenantId());

        // Phase 2: publish to Kafka here
        // kafkaPublisher.publish(event);

        return PublishEventResponse.created(event);

    }

    public WebhookEvent getEventById(Tenant tenant, String eventId) {
        return webhookEventRepository.findByTenantIdAndEventId(tenant.getTenantId(), eventId)
                .orElseThrow(() -> new ApiException("NOT_FOUND", "Event not found", 404));
    }

}
