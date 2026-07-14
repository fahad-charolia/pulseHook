package com.github.fahad_charolia.pulseHook.common.exception;

import lombok.Getter;

@Getter
public class CircuitBreakerOpenException extends RuntimeException {
    private final String endpointId;

    public CircuitBreakerOpenException(String endpointId) {
        super("Circuit breaker is OPEN for endpoint: " + endpointId
                + ". Reset the circuit or wait 60s for auto-recovery before retrying.");
        this.endpointId = endpointId;
    }
}
