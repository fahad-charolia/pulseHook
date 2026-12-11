package com.github.fahad_charolia.pulseHook.event.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import tools.jackson.databind.JsonNode;

@Getter
public class PublishEventRequest {

    @NotBlank(message = "event_type is required")
    @Pattern(regexp = "^[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*$", message = "event_type must match pattern: resource.action (e.g. payment.succeeded)")
    @Schema(description = "What happened, as `resource.action` in lowercase", example = "payment.succeeded")
    private String eventType;

    @NotNull(message = "payload is required")
    @Schema(implementation = Object.class, description = "Any JSON object. It is delivered to receivers unchanged.", example = "{\"amount\": 1000, \"currency\": \"USD\"}")
    private JsonNode payload; // Jackson deserializes any valid JSON into JsonNode

    @NotBlank(message = "idempotency_key is required")
    @Size(max = 100, message = "idempotency_key must be ≤ 100 characters")
    @Schema(description = "Unique per tenant for this event, up to 100 characters. Re-sending the same key never creates a second event.", example = "order-1234")
    private String idempotencyKey;

}
