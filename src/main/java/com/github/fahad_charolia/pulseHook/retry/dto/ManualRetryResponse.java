package com.github.fahad_charolia.pulseHook.retry.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;

@Data
@AllArgsConstructor
public class ManualRetryResponse {

    @JsonProperty("event_id")
    private String eventId;

    @JsonProperty("status")
    private EventStatus status;

    @JsonProperty("republished_to_endpoints")
    private List<String> republishedToEndpoints;

}
