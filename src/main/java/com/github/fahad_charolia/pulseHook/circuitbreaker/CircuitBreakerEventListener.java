package com.github.fahad_charolia.pulseHook.circuitbreaker;

import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnCallNotPermittedEvent;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnErrorEvent;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnStateTransitionEvent;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnSuccessEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class CircuitBreakerEventListener {

    private final CircuitBreakerStateStore stateStore;

    public void onStateTransition(CircuitBreakerOnStateTransitionEvent event) {
        String endpoint = event.getCircuitBreakerName();
        String oldState = event.getStateTransition().getFromState().toString();
        String newState = event.getStateTransition().getToState().toString();

        log.warn("Circuit breaker state changed for endpoint: {} {} -> {}", endpoint, oldState, newState);

        stateStore.setState(endpoint, newState);
    }

    public void onCallNotPermitted(CircuitBreakerOnCallNotPermittedEvent event){
        String endpoint = event.getCircuitBreakerName();
        log.debug("Call blocked by open circuit for endpoint: {}",  endpoint);
    }

    public void onSuccess(CircuitBreakerOnSuccessEvent event){
        String endpoint = event.getCircuitBreakerName();
        Long latency = event.getElapsedDuration().toMillis();
        log.debug("Circuit breaker recorded success for endpoint: {} with latency: {}ms", endpoint, latency);
    }

    public void onError(CircuitBreakerOnErrorEvent event){
        String endpoint = event.getCircuitBreakerName();
        String error = event.getThrowable().getMessage();
        log.warn("Circuit breaker recorded error or endpoint: {} with error: {}",  endpoint, error);
    }

}
