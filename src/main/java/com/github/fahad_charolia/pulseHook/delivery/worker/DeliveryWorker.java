package com.github.fahad_charolia.pulseHook.delivery.worker;

import com.github.fahad_charolia.pulseHook.delivery.service.DeliveryProcessor;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class DeliveryWorker {

    private final DeliveryProcessor deliveryProcessor;

    @KafkaListener(
            topics = "${pulsehook.kafka.topic:webhook-events}",
            groupId = "${pulsehook.kafka.delivery-group-id:delivery-workers}",
            containerFactory = "webhookKafkaListenerContainerFactory"
    )
    public void processEvent(WebhookEventMessage eventMessage, Acknowledgment acknowledgment) {
        String eventId = eventMessage.getEventId();
        log.info("Processing webhook event: {} attempt: {}", eventId,  eventMessage.getAttemptNumber());

        try{
            deliveryProcessor.processDelivery(eventMessage);
            // The offset is acknowledged in the finally block below, so a crash before then makes Kafka redeliver;
            // the SUCCESS-attempt guard in DeliveryProcessor absorbs the duplicate.
        } catch (Exception e) {
            // Always ack — even on failure we don't want Kafka to redeliver.
            // Retry is managed by next_retry_at in delivery_attempts, not by Kafka.
            log.error("Unexpected error processing event={}", eventId, e);
        } finally {
            acknowledgment.acknowledge();
        }
    }

}
