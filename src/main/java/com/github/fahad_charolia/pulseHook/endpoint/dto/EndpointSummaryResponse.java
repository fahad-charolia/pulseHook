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
public class EndpointSummaryResponse {

    @JsonProperty("endpoint_id")
    @Schema(example = "ep_59616196158939136")
    private String endpointId;

    @JsonProperty("url")
    private String url;

    @JsonProperty("event_types")
    private List<String> eventTypes;

    @JsonProperty("is_active")
    @Schema(description = "Whether deliveries are sent to this endpoint")
    private boolean isActive;

    // signing_secret intentionally absent — never returned after creation

    @JsonProperty("created_at")
    private OffsetDateTime createdAt;

    public static EndpointSummaryResponse from(WebhookEndpoint webEndpoint) {
        return EndpointSummaryResponse.builder()
                .endpointId(webEndpoint.getEndpointId())
                .url(webEndpoint.getUrl())
                .eventTypes(webEndpoint.getEventTypes())
                .isActive(webEndpoint.isActive())
                .createdAt(webEndpoint.getCreatedAt())
                .build();
    }
}
