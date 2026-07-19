package com.github.fahad_charolia.pulseHook.messaging;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WebhookEventMessage {

    @JsonProperty("event_id")
    private String eventId;

    @JsonProperty("tenant_id")
    private String tenantId;

    @JsonProperty("event_type")
    private String eventType;

    // JsonNode serialises to the raw JSON object — no extra escaping on the topic
    @JsonProperty("payload")
    private JsonNode payload;

    @JsonProperty("idempotency_key")
    private String idempotencyKey;

    // Attempt number carried in the message so the worker knows which
    // retry this is without a DB lookup before attempting delivery.
    @JsonProperty("attempt_number")
    private int attemptNumber;

    // null = first delivery (fan-out to all matching endpoints)
    // set  = retry (deliver only to this specific endpoint)
    @JsonProperty("target_endpoint_id")
    private String targetEndpointId;

    // Static factory — build from a JPA entity before it goes to Kafka
    public static WebhookEventMessage from(WebhookEvent event, int attemptNumber, String targetEndpointId) {
        return WebhookEventMessage.builder()
                .eventId(event.getEventId())
                .tenantId(event.getTenant().getTenantId())
                .eventType(event.getEventType())
                .payload(event.getPayload())
                .idempotencyKey(event.getIdempotencyKey())
                .attemptNumber(attemptNumber)
                .targetEndpointId(targetEndpointId)
                .build();
    }

    public boolean isRetry() {
        return targetEndpointId != null;
    }

}
