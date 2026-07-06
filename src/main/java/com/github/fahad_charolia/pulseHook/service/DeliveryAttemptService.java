package com.github.fahad_charolia.pulseHook.service;

import com.github.fahad_charolia.pulseHook.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.domain.enums.DeliveryAttemptStatus;
import com.github.fahad_charolia.pulseHook.dto.DeliveryResult;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import com.github.fahad_charolia.pulseHook.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.util.SnowflakeIdGenerator;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Service
@RequiredArgsConstructor
public class DeliveryAttemptService {

    private final DeliveryAttemptRepository deliveryAttemptRepository;
    private final SnowflakeIdGenerator snowflakeIdGenerator;
    private final EntityManager entityManager;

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

        deliveryAttemptRepository.save(attempt);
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

        deliveryAttemptRepository.save(attempt);
    }

}
