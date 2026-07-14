package com.github.fahad_charolia.pulseHook.messaging;

import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class EventPublisher {

    public static final String TOPIC = "webhook-events";
    public static final String DLQ_TOPIC = "webhook-events.DLQ";

    private final KafkaTemplate<String, WebhookEventMessage> kafkaTemplate;
    private final WebhookEventRepository eventRepository;
    private final TransactionTemplate transactionTemplate;

    // Publish a new event (attempt #1) or a retry (attempt #N).
    // Partition key = tenant_id → all events for the same tenant land on the same
    // partition → delivery ordering is preserved per tenant.
    public void publishEvent(WebhookEvent event, int attemptNumber, String endpointId) {
        WebhookEventMessage eventMessage = WebhookEventMessage.from(event, attemptNumber, endpointId);

        kafkaTemplate.send(TOPIC, eventMessage.getTenantId(), eventMessage)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        // Kafka rejected the send even after producer retries.
                        // Roll status back to FAILED so StuckEventDetector picks it
                        // up on the next recovery tick.
                        // For attempt 1 (no attempt rows yet), the neverDelivered query finds it.
                        // For attempt N, the stuckRetrying query finds it (nextRetryAt was already cleared before publish).
                        log.error("Kafka publish failed for event={} attempt={} — rolling back to FAILED", event.getEventId(), attemptNumber, ex);
                        safeSetFailed(event.getEventId());
                    } else {
                        log.debug("Published event {} to partition {}", event.getEventId(), result.getRecordMetadata().partition());
                    }
                });
    }

    // Publish to DLQ when max attempts exhausted
    public void publishToDlq(WebhookEventMessage eventMessage) {
        kafkaTemplate.send(DLQ_TOPIC, eventMessage.getTenantId(), eventMessage)
        .whenComplete((result, ex) -> {
            if (ex != null) {
                log.error("Failed to publish event {} to DLQ", eventMessage.getEventId(), ex);
            }
        });
    }

    // Kafka callbacks run on Kafka's internal thread pool — not a Spring
    // transaction thread. A plain @Transactional method won't work here.
    // TransactionTemplate creates an explicit transaction on the current thread.
    private void safeSetFailed(String eventId) {
        try {
            transactionTemplate.execute(tx -> {
                eventRepository.updateStatus(eventId, EventStatus.FAILED);
                return null;
            });
        } catch (Exception ex) {
            // DB update itself failed. StuckEventDetector will find this event
            // on its next tick via the status + timing heuristics.
            log.error("Failed to set FAILED status for event={}", eventId, ex);
        }
    }

}
