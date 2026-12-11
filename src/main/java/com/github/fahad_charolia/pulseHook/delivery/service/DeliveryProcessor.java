package com.github.fahad_charolia.pulseHook.delivery.service;

import com.github.fahad_charolia.pulseHook.circuitbreaker.CircuitBreakerManager;
import com.github.fahad_charolia.pulseHook.delivery.domain.enums.DeliveryAttemptStatus;
import com.github.fahad_charolia.pulseHook.delivery.dto.DeliveryResult;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.endpoint.repository.WebhookEndpointRepository;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import com.github.fahad_charolia.pulseHook.messaging.EventPublisher;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import com.github.fahad_charolia.pulseHook.observability.MetricsService;
import com.github.fahad_charolia.pulseHook.retry.dto.BackoffStrategy;
import com.github.fahad_charolia.pulseHook.retry.service.BackoffCalculator;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Delivers one Kafka message to its target endpoint(s).
 * <p>
 * Three phases, so that NO database connection or transaction is held while waiting for a customer's server
 * (an HTTP call can take up to the read timeout; holding a pooled connection that long starves the whole app):
 * <ol>
 *   <li><b>Plan</b> (short reads): resolve target endpoints and skip those already delivered.</li>
 *   <li><b>Deliver</b> (no transaction): one HTTP call per endpoint, guarded by that endpoint's circuit breaker.</li>
 *   <li><b>Record</b> (one short transaction): attempt rows, DLQ messages (written to the outbox) and the event's
 *       final status — all or nothing.</li>
 * </ol>
 * If the process dies between phase 2 and 3 nothing was recorded, the event is still PENDING and the recovery job
 * republishes it; the success guard in phase 1 prevents double-delivery to endpoints that did succeed and were recorded.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class DeliveryProcessor {

    private final DeliveryAttemptRepository attemptRepository;
    private final WebhookEndpointRepository endpointRepository;
    private final WebhookEventRepository eventRepository;
    private final WebhookDeliveryService deliveryService;
    private final DeliveryAttemptService attemptService;
    private final EventPublisher eventPublisher;
    private final BackoffCalculator backoffCalculator;
    private final CircuitBreakerManager circuitBreakerManager;
    private final MetricsService metricService;
    private final TransactionTemplate transactionTemplate;

    // What happened to one endpoint during this delivery pass.
    private enum Outcome { DELIVERED, RETRY_SCHEDULED, DEAD_LETTERED }

    // Result of phase 2 for one endpoint; phase 3 turns it into rows.
    private record EndpointResult(WebhookEndpoint endpoint, boolean alreadyDelivered, boolean circuitOpen, DeliveryResult result) { }

    public void processDelivery(WebhookEventMessage eventMessage) {
        String eventId = eventMessage.getEventId();
        String tenantId = eventMessage.getTenantId();

        // ── Phase 1: plan ────────────────────────────────────────────────
        List<WebhookEndpoint> targetEndpoints = resolveTargets(eventMessage, tenantId);

        if (targetEndpoints.isEmpty()) {
            // No endpoints subscribed — nothing to do
            transactionTemplate.executeWithoutResult(tx -> eventRepository.updateStatus(eventId, EventStatus.DELIVERED));
            return;
        }

        // ── Phase 2: deliver (no transaction, no DB connection held) ─────
        List<EndpointResult> results = new ArrayList<>(targetEndpoints.size());
        for (WebhookEndpoint endpoint : targetEndpoints) {
            results.add(callEndpoint(eventMessage, endpoint));
        }

        // ── Phase 3: record (single short transaction) ───────────────────
        transactionTemplate.executeWithoutResult(tx -> record(eventMessage, results));
    }

    private void record(WebhookEventMessage eventMessage, List<EndpointResult> results) {
        boolean anyRetryScheduled = false;
        boolean anyDeadLettered = false;

        for (EndpointResult r : results) {
            switch (recordOutcome(eventMessage, r)) {
                case RETRY_SCHEDULED -> anyRetryScheduled = true;
                case DEAD_LETTERED -> anyDeadLettered = true;
                case DELIVERED -> { }
            }
        }

        // Final event status. Retries still pending win (FAILED keeps the event in the retry pipeline);
        // otherwise a dead-lettered endpoint must not be overwritten by a generic FAILED.
        EventStatus finalStatus = anyRetryScheduled ? EventStatus.FAILED
                : anyDeadLettered ? EventStatus.DEAD_LETTERED
                : EventStatus.DELIVERED;
        eventRepository.updateStatus(eventMessage.getEventId(), finalStatus);
    }

    private List<WebhookEndpoint> resolveTargets(WebhookEventMessage message, String tenantId) {
        if (message.isRetry()) {
            // Targeted retry — fetch only the specific endpoint that failed. Also check isActive: the endpoint may
            // have been deactivated since; then deliver nothing.
            return endpointRepository
                    .findByEndpointIdAndTenantTenantIdAndIsActiveTrue(message.getTargetEndpointId(), tenantId)
                    .map(List::of)
                    .orElseGet(() -> {
                        log.warn("Retry target endpoint={} not found or deactivated, skipping", message.getTargetEndpointId());
                        return List.of();
                    });
        }

        // First delivery — fan-out to all active endpoints subscribed to this event_type.
        return endpointRepository.findByTenantTenantIdAndIsActiveTrue(tenantId)
                .stream()
                .filter(ep -> ep.getEventTypes().contains(message.getEventType()))
                .toList();
    }

    // Phase 2 for one endpoint.
    private EndpointResult callEndpoint(WebhookEventMessage eventMessage, WebhookEndpoint endpoint) {
        String eventId = eventMessage.getEventId();
        String endpointId = endpoint.getEndpointId();

        // Per-endpoint idempotency guard. Protects against Kafka redelivery: if the worker delivered successfully
        // but crashed before committing the offset, Kafka redelivers the message. The SUCCESS row in
        // delivery_attempts means we skip, so the event is eventually marked DELIVERED without double-delivering.
        if (attemptRepository.existsByEventEventIdAndEndpointEndpointIdAndStatus(eventId, endpointId, DeliveryAttemptStatus.SUCCESS)) {
            log.info("Skipping already-delivered endpoint={} event={}", endpointId, eventId);
            return new EndpointResult(endpoint, true, false, null);
        }

        CircuitBreaker circuitBreaker = circuitBreakerManager.getOrCreate(endpointId);
        try {
            // executeSupplier throws CallNotPermittedException when the circuit is OPEN: no HTTP call is made and
            // the worker thread is freed immediately (multi-tenant isolation).
            DeliveryResult result = deliveryService.deliver(eventMessage, endpoint, circuitBreaker);
            metricService.recordDeliveryAttempt(endpointId, eventMessage.getTenantId(), result);
            return new EndpointResult(endpoint, false, false, result);
        } catch (CallNotPermittedException ex) {
            log.warn("Circuit OPEN - fast fail for endpointId={} and eventId={}", endpointId, eventId);
            metricService.recordCircuitOpenFastFail(endpointId, eventMessage.getTenantId());
            return new EndpointResult(endpoint, false, true, null);
        }
    }

    // Phase 3 for one endpoint (inside the recording transaction).
    private Outcome recordOutcome(WebhookEventMessage eventMessage, EndpointResult r) {
        WebhookEndpoint endpoint = r.endpoint();
        String eventId = eventMessage.getEventId();
        String endpointId = endpoint.getEndpointId();
        int attemptNumber = eventMessage.getAttemptNumber();

        if (r.alreadyDelivered()) {
            return Outcome.DELIVERED;
        }

        if (r.circuitOpen()) {
            // Record ONE attempt row (null http_status_code) and schedule the retry.
            Instant nextRetry = backoffCalculator.nextRetryAt(attemptNumber, resolveBackoffStrategy(endpoint));
            attemptService.scheduleRetryCircuitOpen(eventMessage, endpoint, attemptNumber, nextRetry);
            return Outcome.RETRY_SCHEDULED;
        }

        DeliveryResult result = r.result();

        if (result.isSuccess()) {
            attemptService.recordAttempt(eventMessage, endpoint, attemptNumber, result);
            log.info("Delivered event={} endpoint={} status={}", eventId, endpointId, result.getHttpStatusCode());
            return Outcome.DELIVERED;
        }

        if (result.isPermanentFailure()) {
            // 4xx or DNS/SSL error — do NOT retry. Publish to DLQ.
            attemptService.recordAttempt(eventMessage, endpoint, attemptNumber, result);
            log.warn("Permanent failure event={} endpoint={} reason={}", eventId, endpointId, result.getFailureReason());
            eventPublisher.publishToDlq(dlqMessage(eventMessage, endpointId));
            return Outcome.DEAD_LETTERED;
        }

        // Transient failure (5xx or timeout) — retry with backoff, unless attempts are exhausted
        if (attemptNumber >= resolveMaxAttempts(endpoint)) {
            attemptService.recordAttempt(eventMessage, endpoint, attemptNumber, result);
            log.warn("Max attempts reached event={} endpoint={} — sending to DLQ", eventId, endpointId);
            eventPublisher.publishToDlq(dlqMessage(eventMessage, endpointId));
            return Outcome.DEAD_LETTERED;
        }

        Instant nextRetry = backoffCalculator.nextRetryAt(attemptNumber, resolveBackoffStrategy(endpoint));
        attemptService.scheduleRetry(eventMessage, endpoint, attemptNumber, result, nextRetry);
        log.info("Retry scheduled event={} attempt={} nextAt={}", eventId, attemptNumber + 1, nextRetry);
        return Outcome.RETRY_SCHEDULED;
    }

    // Same payload as the message being processed, but addressed to the endpoint that failed.
    private WebhookEventMessage dlqMessage(WebhookEventMessage original, String endpointId) {
        return WebhookEventMessage.builder()
                .eventId(original.getEventId())
                .tenantId(original.getTenantId())
                .eventType(original.getEventType())
                .payload(original.getPayload())
                .idempotencyKey(original.getIdempotencyKey())
                .attemptNumber(original.getAttemptNumber())
                .targetEndpointId(endpointId)
                .build();
    }

    private int resolveMaxAttempts(WebhookEndpoint endpoint) {
        JsonNode policy = endpoint.getRetryPolicy();
        return (policy != null && policy.has("max_attempts"))
                ? policy.get("max_attempts").asInt(5)
                : 5;
    }

    private BackoffStrategy resolveBackoffStrategy(WebhookEndpoint endpoint) {
        try {
            JsonNode policy = endpoint.getRetryPolicy();
            if (policy != null && policy.has("backoff")) {
                return BackoffStrategy.valueOf(
                        policy.get("backoff").asString("EXPONENTIAL").toUpperCase());
            }
        } catch (IllegalArgumentException ex) {
            log.warn("Unknown backoff strategy for endpoint={}, using EXPONENTIAL", endpoint.getEndpointId());
        }
        return BackoffStrategy.EXPONENTIAL;
    }

}
