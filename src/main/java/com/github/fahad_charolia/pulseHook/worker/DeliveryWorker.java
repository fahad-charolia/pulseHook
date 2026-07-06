package com.github.fahad_charolia.pulseHook.worker;

import com.github.fahad_charolia.pulseHook.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.domain.enums.DeliveryAttemptStatus;
import com.github.fahad_charolia.pulseHook.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.dto.BackoffStrategy;
import com.github.fahad_charolia.pulseHook.dto.DeliveryResult;
import com.github.fahad_charolia.pulseHook.messaging.EventPublisher;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import com.github.fahad_charolia.pulseHook.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.repository.WebhookEndpointRepository;
import com.github.fahad_charolia.pulseHook.repository.WebhookEventRepository;
import com.github.fahad_charolia.pulseHook.service.BackoffCalculator;
import com.github.fahad_charolia.pulseHook.service.DeliveryAttemptService;
import com.github.fahad_charolia.pulseHook.service.WebhookDeliveryService;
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
    private final WebhookEndpointRepository webhookEndpointRepository;
    private final WebhookEventRepository eventRepository;
    private final WebhookDeliveryService deliveryService;
    private final DeliveryAttemptService attemptService;
    private final EventPublisher eventPublisher;
    private final BackoffCalculator backoffCalculator;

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

        // 2. Find all active endpoints subscribed to this event_type for this tenant
        List<WebhookEndpoint> endpoints = webhookEndpointRepository.findByTenantIdAndIsActiveTrue(tenantId)
                .stream()
                .filter(ep -> ep.getEventTypes().contains(eventMessage.getEventType()))
                .toList();

        if (endpoints.isEmpty()) {
            // No endpoints subscribed — mark delivered (nothing to do)
            eventRepository.updateStatus(eventId, EventStatus.DELIVERED);
            return;
        }

        boolean allSucceeded = true;

        // 3. Deliver to each endpoint independently
        for (WebhookEndpoint endpoint : endpoints) {

            // Per-endpoint idempotency guard:
            // If a SUCCESS already exists for this (event_id, endpoint_id), skip.
            // Protects against Kafka redelivery on consumer restart.
            if (attemptRepository.existsByEventIdAndEndpointIdAndStatus(eventId, endpoint.getEndpointId(), DeliveryAttemptStatus.SUCCESS)) {
                log.info("Skipping already-delivered endpoint={} event={}", endpoint.getEndpointId(), eventId);
                continue;
            }

            DeliveryResult result = deliveryService.deliver(eventMessage, endpoint);

            if (result.isSuccess()) {
                attemptService.recordAttempt(eventMessage, endpoint, eventMessage.getAttemptNumber(), result);
                log.info("Delivered event={} endpoint={} status={}", eventId, endpoint.getEndpointId(), result.getHttpStatusCode());
            } else if (result.isPermanentFailure()) {
                // 4xx or DNS/SSL error — do NOT retry. Publish to DLQ.
                attemptService.recordAttempt(eventMessage, endpoint, eventMessage.getAttemptNumber(), result);
                log.warn("Permanent failure event={} endpoint={} reason={}", eventId, endpoint.getEndpointId(), result.getFailureReason());
                eventRepository.updateStatus(eventId, EventStatus.DEAD_LETTERED);
                eventPublisher.publishToDlq(WebhookEventMessage.from(eventRepository.findById(eventId).orElseThrow(), attemptNumber));
                allSucceeded = false;

            } else {
                // Transient failure (5xx or timeout) — schedule retry with backoff
                int maxAttempts = resolveMaxAttempts(endpoint);

                if (attemptNumber >= maxAttempts) {
                    attemptService.recordAttempt(eventMessage, endpoint, eventMessage.getAttemptNumber(), result);
                    log.warn("Max attempts reached event={} endpoint={} — sending to DLQ", eventId, endpoint.getEndpointId());
                    eventRepository.updateStatus(eventId, EventStatus.DEAD_LETTERED);
                    eventPublisher.publishToDlq(WebhookEventMessage.from(eventRepository.findById(eventId).orElseThrow(), attemptNumber));
                } else {
                    BackoffStrategy backoffStrategy = BackoffStrategy.valueOf(endpoint.getRetryPolicy().get("backoff").asString("EXPONENTIAL"));
                    Instant nextRetry = backoffCalculator.nextRetryAt(attemptNumber, backoffStrategy);
                    attemptService.scheduleRetry(eventMessage, endpoint, attemptNumber, result, nextRetry);
                    log.info("Retry scheduled event={} attempt={} nextAt={}", eventId, attemptNumber + 1, nextRetry);
                }
                allSucceeded = false;
            }
        }

        // 4. Update event status once all endpoints have been processed
        eventRepository.updateStatus(eventId, allSucceeded ? EventStatus.DELIVERED : EventStatus.FAILED);
    }

    private int resolveMaxAttempts(WebhookEndpoint endpoint) {
        JsonNode policy = endpoint.getRetryPolicy();
        return (policy != null && policy.has("max_attempts"))
                ? policy.get("max_attempts").asInt(5)
                : 5;
    }

}
