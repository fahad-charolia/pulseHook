package com.github.fahad_charolia.pulseHook.circuitbreaker;


import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class CircuitBreakerStatusResponse {

    @JsonProperty("endpoint_id")
    private String endpointId;

    @JsonProperty("state")
    private String state; // CLOSED | OPEN | HALF_OPEN

}