package com.github.fahad_charolia.pulseHook.config;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.time.Duration;

@Configuration
public class ResilienceConfig {

    // Default config applied when CircuitBreakerRegistry creates a new breaker.
    // Each endpoint gets its own breaker instance — they do NOT share state.
    @Bean
    public CircuitBreakerConfig defaultCircuitBreakerConfig() {
        return CircuitBreakerConfig.custom()
                // Open when >= 50% of the last 10 calls fail
                .failureRateThreshold(50) // 50% failure rate threshold
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED) // Count-based sliding window
                .slidingWindowSize(10) // Sliding window size of 10 calls
                // Minimum calls required before failure rate us calculated
                // prevents opening from first ever call
                // let say, for first 2 calls, 2 of them were slow/failed and 2 of them were fast (50% failure rate)
                // so this will prevent the circuit breaker from opening because it will not have enough data to make a decision
                .minimumNumberOfCalls(5)
                // When the circuit breaker is open, wait for 60 seconds before transitioning to half-open state
                .waitDurationInOpenState(Duration.ofSeconds(60))
                // Automatically transition to half-open state from open state after waitDurationInOpenState
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                // Allowed number of probe calls in half-open state before deciding to close or open the circuit breaker
                .permittedNumberOfCallsInHalfOpenState(3)
                .recordExceptions(
                        // Record these exceptions as failures - 5xx and timeout only
                        // 4xx and permanent failures handled separately, not circuit failures
                        HttpServerErrorException.class,
                        ResourceAccessException.class
                )
                .ignoreExceptions(
                        // 4xx = client errors, not circuit failures
                        HttpClientErrorException.class
                )
                .build();
    }

    @Bean
    public CircuitBreakerRegistry circuitBreakerRegistry(CircuitBreakerConfig defaultCircuitBreakerConfig) {
        return CircuitBreakerRegistry.of(defaultCircuitBreakerConfig);
    }

}
