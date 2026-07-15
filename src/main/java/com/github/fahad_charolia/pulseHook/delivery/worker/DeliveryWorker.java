package com.github.fahad_charolia.pulseHook.delivery.worker;

import com.github.fahad_charolia.pulseHook.circuitbreaker.CircuitBreakerManager;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.delivery.domain.enums.DeliveryAttemptStatus;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.retry.dto.BackoffStrategy;
import com.github.fahad_charolia.pulseHook.delivery.dto.DeliveryResult;
import com.github.fahad_charolia.pulseHook.messaging.EventPublisher;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import com.github.fahad_charolia.pulseHook.observability.MetricsService;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.endpoint.repository.WebhookEndpointRepository;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import com.github.fahad_charolia.pulseHook.retry.service.BackoffCalculator;
import com.github.fahad_charolia.pulseHook.delivery.service.DeliveryAttemptService;
import com.github.fahad_charolia.pulseHook.delivery.service.WebhookDeliveryService;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
@Slf4j
public class DeliveryWorker {

    private final DeliveryAttemptRepository attemptRepository;
    private final WebhookEndpointRepository endpointRepository;
    private final WebhookEventRepository eventRepository;
    private final WebhookDeliveryService deliveryService;
    private final DeliveryAttemptService attemptService;
    private final EventPublisher eventPublisher;
    private final BackoffCalculator backoffCalculator;
    private final CircuitBreakerManager circuitBreakerManager;
    private final MetricsService metricService;

    @KafkaListener(
            topics = "webhook-events",
            groupId = "delivery-workers",
            containerFactory = "webhookKafkaListenerContainerFactory"
    )
    public void processEvent(WebhookEventMessage eventMessage, Acknowledgment acknowledgment) {
        String eventId = eventMessage.getEventId();
        log.info("Processing webhook event: {} attempt: {}", eventId,  eventMessage.getAttemptNumber());

        try{
            processDelivery(eventMessage);
            // Commit offset ONLY after DB write — crash before this = Kafka redelivers
        } catch (Exception e) {
            // Always ack — even on failure we don't want Kafka to redeliver.
            // Retry is managed by next_retry_at in delivery_attempts, not by Kafka.
            log.error("Unexpected error processing event={}", eventId, e);
        } finally {
            acknowledgment.acknowledge();
        }
    }

    @Transactional
    private void processDelivery(WebhookEventMessage eventMessage) {
        String eventId = eventMessage.getEventId();
        String tenantId = eventMessage.getTenantId();
        int attemptNumber = eventMessage.getAttemptNumber();

        // 1. Mark event as PROCESSING to prevent duplicate delivery by another worker
        eventRepository.updateStatus(eventId, EventStatus.PROCESSING);

        // 2. Resolve delivery targets:
        //      targetEndpointId is null  → first delivery, fan-out to all matching endpoints
        //      targetEndpointId is set   → retry, deliver to that ONE endpoint only
        List<WebhookEndpoint> targetEndpoints = resolveTargets(eventMessage, tenantId);

        if (targetEndpoints.isEmpty()) {
            // No endpoints subscribed — mark delivered (nothing to do)
            eventRepository.updateStatus(eventId, EventStatus.DELIVERED);
            return;
        }

        boolean allSucceeded = true;

        // 3. Deliver to each endpoint independently
        for (WebhookEndpoint endpoint : targetEndpoints) {
            boolean ok = deliverToEndpoint(eventMessage, endpoint);
            if(!ok) {
                allSucceeded = false;
            }
        }

        // 4. Update event status once all endpoints have been processed
        eventRepository.updateStatus(eventId, allSucceeded ? EventStatus.DELIVERED : EventStatus.FAILED);
    }

    private List<WebhookEndpoint> resolveTargets(WebhookEventMessage message, String tenantId) {
        if (message.isRetry()) {
            // Targeted retry — fetch only the specific endpoint that failed.
            // Also check isActive: the endpoint may have been deactivated between
            // the original delivery and this retry. If deactivated, return empty
            // so we don't deliver to a removed endpoint.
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

    private boolean deliverToEndpoint(WebhookEventMessage eventMessage, WebhookEndpoint endpoint) {
        String eventId = eventMessage.getEventId();
        String tenantId = eventMessage.getTenantId();
        String endpointId = endpoint.getEndpointId();
        int attemptNumber = eventMessage.getAttemptNumber();

        // Per-endpoint idempotency guard.
        // Protects against Kafka redelivery: if the worker delivered successfully
        // but crashed before committing the offset, Kafka will redeliver the message.
        // The SUCCESS row in delivery_attempts means we skip and return true,
        // so the event is eventually marked DELIVERED without double-delivering.
        if (attemptRepository.existsByEventEventIdAndEndpointEndpointIdAndStatus(eventId, endpoint.getEndpointId(), DeliveryAttemptStatus.SUCCESS)) {
            log.info("Skipping already-delivered endpoint={} event={}", endpoint.getEndpointId(), eventId);
            return true;
        }

        CircuitBreaker circuitBreaker = circuitBreakerManager.getOrCreate(endpointId);

        DeliveryResult result;
        try {
            // executeSupplier throws CallNotPermittedException when circuit is OPEN.
            // This is caught below and treated as a transient failure — scheduled for retry.
            // No HTTP call is made; worker thread freed immediately.
            result = circuitBreaker.executeSupplier(() -> deliveryService.deliver(eventMessage, endpoint));
        } catch (CallNotPermittedException ex) {
            // Circuit is OPEN — no HTTP call was made.
            // Record ONE attempt row (with null http_status_code) and schedule retry.
            // Worker thread is freed immediately —
            //      this is the key benefit of the circuit breaker for multi-tenant isolation.
            log.warn("Circuit OPEN - fast fail for endpointId={} and eventId={}", endpointId, eventId, ex);
            metricService.recordCircuitOpenFastFail(endpointId, tenantId);

            BackoffStrategy backoffStrategy = resolveBackoffStrategy(endpoint);
            Instant nextRetry = backoffCalculator.nextRetryAt(attemptNumber, backoffStrategy);
            attemptService.scheduleRetryCircuitOpen(eventMessage, endpoint, attemptNumber, nextRetry);
            return false;
        }

        // Record metrics regardless of outcome
        metricService.recordDeliveryAttempt(endpointId, eventMessage.getTenantId(), result);

        if (result.isSuccess()) {
            attemptService.recordAttempt(eventMessage, endpoint, eventMessage.getAttemptNumber(), result);
            log.info("Delivered event={} endpoint={} status={}", eventId, endpoint.getEndpointId(), result.getHttpStatusCode());
            return true;
        } else if (result.isPermanentFailure()) {
            // 4xx or DNS/SSL error — do NOT retry. Publish to DLQ.
            attemptService.recordAttempt(eventMessage, endpoint, eventMessage.getAttemptNumber(), result);
            log.warn("Permanent failure event={} endpoint={} reason={}", eventId, endpoint.getEndpointId(), result.getFailureReason());
            eventRepository.updateStatus(eventId, EventStatus.DEAD_LETTERED);
            eventPublisher.publishToDlq(WebhookEventMessage.from(eventRepository.findById(eventId).orElseThrow(), attemptNumber, endpointId));
            return false;
        } else {
            // Transient failure (5xx or timeout) — schedule retry with backoff
            int maxAttempts = resolveMaxAttempts(endpoint);

            if (attemptNumber >= maxAttempts) {
                attemptService.recordAttempt(eventMessage, endpoint, eventMessage.getAttemptNumber(), result);
                log.warn("Max attempts reached event={} endpoint={} — sending to DLQ", eventId, endpoint.getEndpointId());
                eventRepository.updateStatus(eventId, EventStatus.DEAD_LETTERED);
                eventPublisher.publishToDlq(WebhookEventMessage.from(eventRepository.findById(eventId).orElseThrow(), attemptNumber,  endpointId));
            } else {
                BackoffStrategy backoffStrategy = BackoffStrategy.valueOf(endpoint.getRetryPolicy().get("backoff").asString("EXPONENTIAL"));
                Instant nextRetry = backoffCalculator.nextRetryAt(attemptNumber, backoffStrategy);
                attemptService.scheduleRetry(eventMessage, endpoint, attemptNumber, result, nextRetry);
                log.info("Retry scheduled event={} attempt={} nextAt={}", eventId, attemptNumber + 1, nextRetry);
            }
            return false;
        }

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
