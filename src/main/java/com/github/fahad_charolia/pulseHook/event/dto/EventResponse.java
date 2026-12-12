package com.github.fahad_charolia.pulseHook.event.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.delivery.dto.DeliveryAttemptResponse;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import lombok.Builder;
import lombok.Getter;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.List;

@Getter
@Builder
public class EventResponse {

    @JsonProperty("event_id")
    @Schema(example = "evt_59616196360265728")
    private String eventId;

    @JsonProperty("event_type")
    @Schema(example = "payment.succeeded")
    private String eventType;

    @JsonProperty("status")
    @Schema(description = "Current status of the event", allowableValues = {"PENDING", "DELIVERED", "FAILED", "DEAD_LETTERED"})
    private String status;

    @JsonProperty("payload")
    @Schema(implementation = Object.class, description = "The payload as published")
    private JsonNode payload;

    @JsonProperty("created_at")
    private OffsetDateTime createdAt;

    @JsonProperty("total_attempts")
    @Schema(description = "Number of delivery attempts made so far, across all endpoints")
    private int totalAttempts;

    @JsonProperty("attempts")
    private List<DeliveryAttemptResponse> attempts;

    public static EventResponse from(WebhookEvent event) {
        List<DeliveryAttempt> attempts = event.getDeliveryAttempts();

        return EventResponse.builder()
                .eventId(event.getEventId())
                .eventType(event.getEventType())
                .status(event.getStatus().toString())
                .payload(event.getPayload())
                .createdAt(event.getCreatedAt())
                .totalAttempts(attempts.size())
                .attempts(
                        attempts.stream()
                                .map(DeliveryAttemptResponse::from)
                                .toList()
                )
                .build();
    }

}
