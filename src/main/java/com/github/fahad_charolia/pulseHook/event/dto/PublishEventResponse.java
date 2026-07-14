package com.github.fahad_charolia.pulseHook.event.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import lombok.Getter;

import java.time.OffsetDateTime;

@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PublishEventResponse {

    @JsonProperty("event_id")
    private final String eventId;

    @JsonProperty("status")
    private final String status;

    @JsonProperty("created_at")
    private final OffsetDateTime createdAt;

    // Only present (true) when this was a duplicate idempotency key.
    // Omitted entirely (@JsonInclude NON_NULL) for new events — callers
    // should not have to check for false; absence means "new event".
    @JsonProperty("duplicate")
    private final Boolean duplicate;

    private PublishEventResponse(String eventId, String status, OffsetDateTime createdAt, Boolean duplicate) {
        this.eventId   = eventId;
        this.status    = status;
        this.createdAt = createdAt;
        this.duplicate = duplicate;
    }

    // Factory: new event successfully ingested
    public static PublishEventResponse created(WebhookEvent event) {
        return new PublishEventResponse(
                event.getEventId(),
                event.getStatus().toString(),
                event.getCreatedAt(),
                null           // omitted in JSON — @JsonInclude NON_NULL
        );
    }

    // Factory: duplicate idempotency key — return original event_id
    public static PublishEventResponse duplicate(WebhookEvent existingEvent) {
        return new PublishEventResponse(
                existingEvent.getEventId(),
                existingEvent.getStatus().toString(),
                existingEvent.getCreatedAt(),
                true
        );
    }

    // Used by GlobalExceptionHandler / EventController to distinguish 202 vs 200
    public boolean isDuplicate() {
        return Boolean.TRUE.equals(duplicate);
    }
}
