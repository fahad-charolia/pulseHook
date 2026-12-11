package com.github.fahad_charolia.pulseHook.circuitbreaker;


import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class CircuitBreakerStatusResponse {

    @JsonProperty("endpoint_id")
    private String endpointId;

    @JsonProperty("state")
    @Schema(description = "CLOSED: delivering. OPEN: failing fast after repeated failures. HALF_OPEN: sending trial requests.", allowableValues = {"CLOSED", "OPEN", "HALF_OPEN"})
    private String state; // CLOSED | OPEN | HALF_OPEN

}