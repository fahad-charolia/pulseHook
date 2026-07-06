package com.github.fahad_charolia.pulseHook.service;

import com.github.fahad_charolia.pulseHook.domain.Tenant;
import com.github.fahad_charolia.pulseHook.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.dto.IdempotencyResult;
import com.github.fahad_charolia.pulseHook.dto.PublishEventRequest;
import com.github.fahad_charolia.pulseHook.dto.PublishEventResponse;
import com.github.fahad_charolia.pulseHook.exception.ApiException;
import com.github.fahad_charolia.pulseHook.exception.DuplicateEventException;
import com.github.fahad_charolia.pulseHook.messaging.EventPublisher;
import com.github.fahad_charolia.pulseHook.repository.WebhookEventRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

@Service
@RequiredArgsConstructor
@Slf4j
public class EventService {

    private static final int MAX_PAYLOAD_BYTES = 1024 * 1024;
    private static final String SQL_UNIQUE_CONSTRAINT_ERROR_CODE = "23505";

    private final RateLimitService rateLimitService;
    private final IdempotencyService idempotencyService;
    private final WebhookEventRepository webhookEventRepository;
    private final ObjectMapper objectMapper;
    private final EventPublisher eventPublisher;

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

        try {
            webhookEventRepository.save(event);
        } catch (DataIntegrityViolationException ex) {

            if (isUniqueConstraintViolation(ex)) {
                // Redis was unavailable — the DB UNIQUE(tenant_id, idempotency_key)
                // constraint caught a duplicate that Redis missed.
                // Re-query to get the original event_id and return it as a clean 200.
                WebhookEvent existingEvent = webhookEventRepository
                        .findByTenantIdAndIdempotencyKey(tenant.getTenantId(), eventRequest.getIdempotencyKey())
                        .orElseThrow(() -> ex);
                log.warn("Redis miss — DB constraint caught duplicate. tenant={} idem_key={} existing_event_id={}", tenant.getTenantId(), eventRequest.getIdempotencyKey(), existingEvent.getEventId());
                throw new DuplicateEventException(existingEvent);
            }
            throw ex;
        }

        // Publish to Kafka AFTER the DB transaction commits.
        // If Kafka is down: the event sits in PostgreSQL as PENDING.
        // RetryScheduler will find it within 30s and republish.
        // eventPublisher.publishEvent() is intentionally non-blocking (async callback).
        eventPublisher.publishEvent(event, 1);

        log.info("Event ingested: id={} type={} tenant={}", event.getEventId(), event.getEventType(), tenant.getTenantId());

        return PublishEventResponse.created(event);

    }

    public WebhookEvent getEventById(Tenant tenant, String eventId) {
        return webhookEventRepository.findByTenantIdAndEventId(tenant.getTenantId(), eventId)
                .orElseThrow(() -> new ApiException("NOT_FOUND", "Event not found", 404));
    }

    private boolean isUniqueConstraintViolation(DataIntegrityViolationException ex) {
        Throwable rootCause = ex.getRootCause();
        if (rootCause instanceof SQLException sqlException) {
            // "23505" is the standardized SQL SQLState for unique_violation
            return SQL_UNIQUE_CONSTRAINT_ERROR_CODE.equals(sqlException.getSQLState());
        }
        return false;
    }

}
