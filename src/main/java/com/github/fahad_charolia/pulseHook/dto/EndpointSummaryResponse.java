package com.github.fahad_charolia.pulseHook.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.domain.WebhookEndpoint;
import lombok.Builder;
import lombok.Getter;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;

@Getter
@Builder
public class EndpointSummaryResponse {

    @JsonProperty("endpoint_id")
    private String endpointId;

    @JsonProperty("url")
    private String url;

    @JsonProperty("event_types")
    private List<String> eventTypes;

    @JsonProperty("is_active")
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
