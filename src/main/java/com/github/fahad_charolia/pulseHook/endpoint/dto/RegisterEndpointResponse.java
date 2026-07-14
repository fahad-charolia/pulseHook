package com.github.fahad_charolia.pulseHook.endpoint.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import lombok.Builder;
import lombok.Getter;

import java.time.OffsetDateTime;
import java.util.List;

@Getter
@Builder
public class RegisterEndpointResponse {

    @JsonProperty("endpoint_id")
    private final String endpointId;

    @JsonProperty("url")
    private final String url;

    @JsonProperty("event_types")
    private final List<String> eventTypes;

    @JsonProperty("is_active")
    private final boolean isActive;

    // Shown ONCE on creation. Store it securely — it will never be shown again.
    @JsonProperty("signing_secret")
    private final String signingSecret;

    @JsonProperty("created_at")
    private final OffsetDateTime createdAt;

    public static RegisterEndpointResponse from(WebhookEndpoint endpoint) {
        return RegisterEndpointResponse.builder()
                .endpointId(endpoint.getEndpointId())
                .url(endpoint.getUrl())
                .eventTypes(endpoint.getEventTypes())
                .isActive(endpoint.isActive())
                .signingSecret(endpoint.getSigningSecret())
                .createdAt(endpoint.getCreatedAt())
                .build();
    }
}
