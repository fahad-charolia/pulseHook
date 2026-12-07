package com.github.fahad_charolia.pulseHook.event.service;

import com.github.fahad_charolia.pulseHook.ratelimit.RateLimitService;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.event.dto.IdempotencyResult;
import com.github.fahad_charolia.pulseHook.event.dto.PublishEventRequest;
import com.github.fahad_charolia.pulseHook.event.dto.PublishEventResponse;
import com.github.fahad_charolia.pulseHook.common.exception.ApiException;
import com.github.fahad_charolia.pulseHook.common.exception.DuplicateEventException;
import com.github.fahad_charolia.pulseHook.messaging.EventPublisher;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
    private final WebhookEventRepository eventRepository;
    private final ObjectMapper objectMapper;
    private final EventPublisher eventPublisher;
    private final PlatformTransactionManager transactionManager;

    @Transactional
    public PublishEventResponse ingest(Tenant tenant, PublishEventRequest eventRequest) {

        // 1. Payload size guard
        String payload = objectMapper.writeValueAsString(eventRequest.getPayload());
        if (payload.getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
            throw new ApiException("PAYLOAD_TOO_LARGE", "Payload exceeds 1MB limit", 413);
        }

        // 2. Idempotency check (Redis SET NX — atomic)
        //    If this key already exists: returns the original event_id immediately
        //    without touching PostgreSQL at all.
        IdempotencyResult idem = idempotencyService.checkAndSet(tenant.getTenantId(), eventRequest.getIdempotencyKey());

        if (!idem.isNew()) {
            // Duplicate request — return the original event status (idempotent 200)
            log.info("Duplicate event for key={} tenant={}", eventRequest.getIdempotencyKey(), tenant.getTenantId());
            WebhookEvent existingEvent = eventRepository.findById(idem.getExistingEventId())
                    .orElseThrow(() -> new ApiException("NOT_FOUND", "Existing event not found", 404));
            return PublishEventResponse.duplicate(existingEvent);
        }

        // If this transaction does not commit, give the idempotency key back (see IdempotencyService.release).
        releaseIdempotencyKeyUnlessCommitted(tenant.getTenantId(), eventRequest.getIdempotencyKey(), idem.getNewEventId());

        // 3. Build and persist the event
        WebhookEvent event = new WebhookEvent();
        event.setEventId(idem.getNewEventId()); // ID was generated inside checkAndSet
        event.setTenant(tenant);
        event.setEventType(eventRequest.getEventType());
        event.setPayload(eventRequest.getPayload());
        event.setIdempotencyKey(eventRequest.getIdempotencyKey());
        event.setStatus(EventStatus.PENDING);

        try {
            // saveAndFlush: run the INSERT now so a unique-constraint violation is thrown HERE (and caught
            // below) instead of at commit time, after this try/catch has already been left.
            eventRepository.saveAndFlush(event);
        } catch (DataIntegrityViolationException ex) {

            if (isUniqueConstraintViolation(ex)) {
                // Redis was unavailable — the DB UNIQUE(tenant_id, idempotency_key)
                // constraint caught a duplicate that Redis missed.
                // Re-query to get the original event_id and return it as a clean 200.
                // PostgreSQL aborts the whole transaction on a constraint violation, so this lookup must run in a
                // fresh one; querying in the aborted transaction fails with "current transaction is aborted".
                TransactionTemplate fresh = new TransactionTemplate(transactionManager);
                fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                WebhookEvent existingEvent = fresh.execute(status -> eventRepository
                        .findByTenantTenantIdAndIdempotencyKey(tenant.getTenantId(), eventRequest.getIdempotencyKey())
                        .orElseThrow(() -> ex));
                log.warn("Redis miss — DB constraint caught duplicate. tenant={} idem_key={} existing_event_id={}", tenant.getTenantId(), eventRequest.getIdempotencyKey(), existingEvent.getEventId());
                throw new DuplicateEventException(existingEvent);
            }
            throw ex;
        }

        // EventPublisher defers the actual Kafka send until this transaction has committed.
        // If Kafka is down: the event sits in PostgreSQL as PENDING and the recovery scheduler
        // republishes it. The send itself is non-blocking (async callback).
        eventPublisher.publishEvent(event, 1, null);

        log.info("Event ingested: id={} type={} tenant={}", event.getEventId(), event.getEventType(), tenant.getTenantId());

        return PublishEventResponse.created(event);

    }

    public WebhookEvent getEventById(Tenant tenant, String eventId) {
        return eventRepository.findDetailByEventIdAndTenantTenantId(eventId, tenant.getTenantId())
                .orElseThrow(() -> new ApiException("NOT_FOUND", "Event not found", 404));
    }

    public Page<WebhookEvent> getEventsByTenantAndStatus(Tenant tenant, EventStatus status, int page, int size){
        String tenantId = tenant.getTenantId();
        return eventRepository.findByTenantTenantIdAndStatus(tenantId, status, PageRequest.of(page, size, Sort.by("createdAt").descending()));
    }

    public boolean checkEventBelongsToTenant(String eventId, Tenant tenant) {
        String tenantId = tenant.getTenantId();
        return eventRepository.existsByTenantTenantIdAndEventId(tenantId, eventId);
    }

    private void releaseIdempotencyKeyUnlessCommitted(String tenantId, String idempotencyKey, String eventId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    idempotencyService.release(tenantId, idempotencyKey, eventId);
                }
            }
        });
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
