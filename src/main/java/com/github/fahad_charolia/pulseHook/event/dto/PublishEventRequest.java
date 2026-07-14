package com.github.fahad_charolia.pulseHook.event.dto;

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
    private String eventType;

    @NotNull(message = "payload is required")
    private JsonNode payload; // Jackson deserializes any valid JSON into JsonNode

    @NotBlank(message = "idempotency_key is required")
    @Size(max = 100, message = "idempotency_key must be ≤ 100 characters")
    private String idempotencyKey;

}
