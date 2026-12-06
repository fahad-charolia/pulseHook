package com.github.fahad_charolia.pulseHook.dlq;

import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class DlqConsumer {

    private final WebhookEventRepository eventRepository;

    @KafkaListener(
            topics           = "${pulsehook.kafka.dlq-topic:webhook-events.DLQ}",
            groupId          = "${pulsehook.kafka.dlq-group-id:dlq-processor}",
            containerFactory = "webhookKafkaListenerContainerFactory"
    )
    @Transactional
    public void handleDlq(WebhookEventMessage message, Acknowledgment ack) {
        try {
            log.warn("DLQ event received: eventId={} tenantId={} eventType={} attemptNumber={}", message.getEventId(), message.getTenantId(), message.getEventType(), message.getAttemptNumber());

            // Mark the event as DEAD_LETTERED in SQL
            eventRepository.updateStatus(message.getEventId(), EventStatus.DEAD_LETTERED);

            // Phase 3+ enhancement: send tenant notification email,
            // push to management dashboard, trigger alert webhook

            ack.acknowledge();
        } catch (Exception ex) {
            log.error("Failed to process DLQ message: {}", message.getEventId(), ex);
            ack.acknowledge(); // always ack DLQ to prevent infinite loop
        }
    }
}

