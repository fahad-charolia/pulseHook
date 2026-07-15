package com.github.fahad_charolia.pulseHook.delivery.service;

import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.delivery.domain.enums.DeliveryAttemptStatus;
import com.github.fahad_charolia.pulseHook.delivery.dto.DeliveryResult;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.common.util.SnowflakeIdGenerator;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Service
@RequiredArgsConstructor
public class DeliveryAttemptService {

    private final DeliveryAttemptRepository attemptRepository;
    private final SnowflakeIdGenerator snowflakeIdGenerator;
    private final EntityManager entityManager;

    public List<DeliveryAttempt> getAttempts(String eventId){
        return attemptRepository.findByEventEventIdOrderByAttemptNumberAsc(eventId);
    }

    // Record a completed attempt (success or failure, no scheduled retry)
    public void recordAttempt(WebhookEventMessage eventMessage, WebhookEndpoint endpoint, int attemptNumber, DeliveryResult result) {
        DeliveryAttempt attempt = new DeliveryAttempt();

        WebhookEvent event = entityManager.getReference(WebhookEvent.class, eventMessage.getEventId());

        attempt.setAttemptId("att_" + snowflakeIdGenerator.nextId());
        attempt.setEvent(event);
        attempt.setEndpoint(endpoint);
        attempt.setAttemptNumber(attemptNumber);
        attempt.setStatus(result.toAttemptStatus());
        attempt.setHttpStatusCode(result.getHttpStatusCode());
        attempt.setRequestHeaders(result.getRequestHeaders());
        attempt.setResponseBody(result.getResponseBody());
        attempt.setResponseTimeMs(result.getResponseTimeMs());

        attemptRepository.save(attempt);
    }

    // Record a failed attempt with a scheduled retry time
    public void scheduleRetry(WebhookEventMessage eventMessage, WebhookEndpoint endpoint, int attemptNumber, DeliveryResult result, Instant nextRetryAt) {
        DeliveryAttempt attempt = new DeliveryAttempt();

        WebhookEvent event = entityManager.getReference(WebhookEvent.class, eventMessage.getEventId());

        attempt.setAttemptId("att_" + snowflakeIdGenerator.nextId());
        attempt.setEvent(event);
        attempt.setEndpoint(endpoint);
        attempt.setAttemptNumber(attemptNumber);
        attempt.setStatus(DeliveryAttemptStatus.FAILED);
        attempt.setHttpStatusCode(result.getHttpStatusCode());
        attempt.setRequestHeaders(result.getRequestHeaders());
        attempt.setResponseBody(result.getResponseBody());
        attempt.setResponseTimeMs(result.getResponseTimeMs());
        attempt.setNextRetryAt(OffsetDateTime.ofInstant(nextRetryAt, ZoneOffset.UTC));

        attemptRepository.save(attempt);
    }

    public void scheduleRetryCircuitOpen(WebhookEventMessage eventMessage, WebhookEndpoint endpoint, int attemptNumber, Instant nextRetryAt) {
        DeliveryAttempt attempt = new DeliveryAttempt();

        WebhookEvent event = entityManager.getReference(WebhookEvent.class, eventMessage.getEventId());

        attempt.setAttemptId("att_" + snowflakeIdGenerator.nextId());
        attempt.setEvent(event);
        attempt.setEndpoint(endpoint);
        attempt.setAttemptNumber(attemptNumber);
        attempt.setStatus(DeliveryAttemptStatus.FAILED);
        attempt.setHttpStatusCode(null);    // null = no HTTP call made
        attempt.setRequestHeaders(null);
        attempt.setResponseBody("Circuit breaker OPEN — no HTTP call made");
        attempt.setResponseTimeMs(null);
        attempt.setNextRetryAt(OffsetDateTime.ofInstant(nextRetryAt, ZoneOffset.UTC));

        attemptRepository.save(attempt);
    }

}
