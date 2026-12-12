package com.github.fahad_charolia.pulseHook.event.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import lombok.Getter;

import java.time.OffsetDateTime;

@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PublishEventResponse {

    @JsonProperty("event_id")
    @Schema(description = "Id of the event (the original one for a duplicate)", example = "evt_59616196360265728")
    private final String eventId;

    @JsonProperty("status")
    @Schema(description = "Current status of the event", allowableValues = {"PENDING", "DELIVERED", "FAILED", "DEAD_LETTERED"}, example = "PENDING")
    private final String status;

    @JsonProperty("created_at")
    @Schema(description = "When the event was first accepted")
    private final OffsetDateTime createdAt;

    // Only present (true) when this was a duplicate idempotency key.
    // Omitted entirely (@JsonInclude NON_NULL) for new events — callers
    // should not have to check for false; absence means "new event".
    @JsonProperty("duplicate")
    @Schema(description = "Present and true only when the idempotency key was already used; omitted for new events", example = "true")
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
