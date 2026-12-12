package com.github.fahad_charolia.pulseHook.endpoint.dto;

import io.swagger.v3.oas.annotations.media.Schema;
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
    @Schema(example = "ep_59616196158939136")
    private final String endpointId;

    @JsonProperty("url")
    private final String url;

    @JsonProperty("event_types")
    private final List<String> eventTypes;

    @JsonProperty("is_active")
    @Schema(description = "Whether deliveries are sent to this endpoint")
    private final boolean isActive;

    // Shown ONCE on creation. Store it securely — it will never be shown again.
    @JsonProperty("signing_secret")
    @Schema(description = "Secret used to sign every delivery (HMAC-SHA256). Shown ONLY in this response: store it now.", example = "whsec_...")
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
