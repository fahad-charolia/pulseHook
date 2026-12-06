package com.github.fahad_charolia.pulseHook.messaging;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.outbox.OutboxMessage;
import com.github.fahad_charolia.pulseHook.outbox.OutboxRelay;
import com.github.fahad_charolia.pulseHook.outbox.OutboxRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/**
 * Hands messages to Kafka through the transactional outbox.
 * <p>
 * Instead of sending to Kafka, the message is INSERTED into {@code outbox_messages} in the caller's own database
 * transaction. The insert commits or rolls back together with the business change (new event, scheduled retry,
 * recorded attempt), so the two can no longer disagree. {@link OutboxRelay} then publishes the row and deletes it;
 * if the application crashes first, the row is still there and is published after restart.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EventPublisher {

    private final OutboxRepository outboxRepository;
    private final OutboxRelay outboxRelay;
    private final PartitionKeyResolver partitionKeyResolver;
    private final ObjectMapper objectMapper;
    private final PulseHookProperties properties;

    /** Queue a new event (attempt #1) or a retry (attempt #N) for delivery. */
    public void publishEvent(WebhookEvent event, int attemptNumber, String endpointId) {
        enqueue(properties.getKafka().getTopic(), WebhookEventMessage.from(event, attemptNumber, endpointId));
    }

    /** Queue a message for the dead-letter topic (attempts exhausted or permanent failure). */
    public void publishToDlq(WebhookEventMessage eventMessage) {
        enqueue(properties.getKafka().getDlqTopic(), eventMessage);
    }

    private void enqueue(String topic, WebhookEventMessage message) {
        OutboxMessage row = new OutboxMessage();
        row.setTopic(topic);
        // Retries of one event reuse the same key, so they stay on the first attempt's partition.
        row.setMessageKey(partitionKeyResolver.keyFor(message.getTenantId(), message.getEventId()));
        row.setEventId(message.getEventId());
        row.setPayload(objectMapper.writeValueAsString(message));
        outboxRepository.save(row);

        // Wake the relay as soon as the row is visible; without this it would only notice on its next poll.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    outboxRelay.wake();
                }
            });
        } else {
            outboxRelay.wake();
        }
    }
}
