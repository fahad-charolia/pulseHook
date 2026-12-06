package com.github.fahad_charolia.pulseHook.messaging;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class EventPublisher {

    private final KafkaTemplate<String, WebhookEventMessage> kafkaTemplate;
    private final WebhookEventRepository eventRepository;
    private final TransactionTemplate transactionTemplate;
    private final PulseHookProperties properties;

    // Publish a new event (attempt #1) or a retry (attempt #N).
    // Partition key = tenant_id → all events for the same tenant land on the same
    // partition → delivery ordering is preserved per tenant.
    public void publishEvent(WebhookEvent event, int attemptNumber, String endpointId) {
        // Build the message NOW (inside the caller's transaction, entity still attached) ...
        WebhookEventMessage eventMessage = WebhookEventMessage.from(event, attemptNumber, endpointId);

        // ... but only send it once the transaction has COMMITTED. Sending earlier lets a worker consume
        // the message before the event/attempt rows are visible to it, and sends messages for work that
        // is later rolled back.
        runAfterCommit(() -> send(eventMessage));
    }

    private void send(WebhookEventMessage eventMessage) {
        String eventId = eventMessage.getEventId();
        int attemptNumber = eventMessage.getAttemptNumber();
        try {
            kafkaTemplate.send(properties.getKafka().getTopic(), eventMessage.getTenantId(), eventMessage)
                .whenComplete((result, ex) -> {
                    if (ex != null) {
                        // Kafka rejected the send even after producer retries.
                        // Roll status back to FAILED so StuckEventDetector picks it
                        // up on the next recovery tick.
                        // For attempt 1 (no attempt rows yet), the neverDelivered query finds it.
                        // For attempt N, the stuckRetrying query finds it (nextRetryAt was already cleared before publish).
                        log.error("Kafka publish failed for event={} attempt={} — rolling back to FAILED", eventId, attemptNumber, ex);
                        safeSetFailed(eventId);
                    } else {
                        log.debug("Published event {} to partition {}", eventId, result.getRecordMetadata().partition());
                    }
                });
        } catch (Exception ex) {
            // send() can also fail synchronously (serialization error, metadata timeout when Kafka is down).
            log.error("Kafka send threw for event={} attempt={} — rolling back to FAILED", eventId, attemptNumber, ex);
            safeSetFailed(eventId);
        }
    }

    // Publish to DLQ when max attempts exhausted
    public void publishToDlq(WebhookEventMessage eventMessage) {
        runAfterCommit(() -> {
            try {
                kafkaTemplate.send(properties.getKafka().getDlqTopic(), eventMessage.getTenantId(), eventMessage)
                        .whenComplete((result, ex) -> {
                            if (ex != null) {
                                log.error("Failed to publish event {} to DLQ", eventMessage.getEventId(), ex);
                            }
                        });
            } catch (Exception ex) {
                log.error("Failed to publish event {} to DLQ", eventMessage.getEventId(), ex);
            }
        });
    }

    // Run the action after the current transaction commits (dropped if it rolls back).
    // With no transaction active, run immediately.
    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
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
