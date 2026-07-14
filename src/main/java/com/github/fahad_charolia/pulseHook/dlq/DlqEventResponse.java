package com.github.fahad_charolia.pulseHook.dlq;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import lombok.Builder;
import lombok.Getter;

import java.time.OffsetDateTime;

@Getter
@Builder
public class DlqEventResponse {
    @JsonProperty("event_id")
    private String eventId;

    @JsonProperty("event_type")
    private String eventType;

    @JsonProperty("created_at")
    private OffsetDateTime createdAt;

    public static DlqEventResponse from(WebhookEvent event) {
        return DlqEventResponse.builder()
                .eventId(event.getEventId())
                .eventType(event.getEventType())
                .createdAt(event.getCreatedAt())
                .build();
    }
}
