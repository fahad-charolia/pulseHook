package com.github.fahad_charolia.pulseHook.circuitbreaker;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CircuitBreakerManagerTest {

    private CircuitBreakerStateStore store;
    private PulseHookProperties props;
    private CircuitBreakerManager manager;

    @BeforeEach
    void setUp() {
        store = mock(CircuitBreakerStateStore.class);
        props = new PulseHookProperties();
        props.getCircuitbreaker().setSyncInterval(Duration.ZERO); // re-read Redis on every call
        manager = new CircuitBreakerManager(CircuitBreakerRegistry.ofDefaults(), store,
                mock(CircuitBreakerEventListener.class), new SimpleMeterRegistry(), props);
    }

    @Test
    void noSharedState_circuitStartsClosed() {
        when(store.getState("ep_1")).thenReturn(null);
        assertThat(manager.getOrCreate("ep_1").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void sharedOpenState_isRestoredWhenTheBreakerIsFirstCreated() {
        when(store.getState("ep_1")).thenReturn("OPEN");
        assertThat(manager.getOrCreate("ep_1").getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void anotherInstanceOpeningTheCircuit_isPickedUpOnTheNextCall() {
        when(store.getState("ep_1")).thenReturn(null);
        CircuitBreaker breaker = manager.getOrCreate("ep_1");
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        when(store.getState("ep_1")).thenReturn("OPEN"); // instance B tripped it
        assertThat(manager.getOrCreate("ep_1").getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void anotherInstanceClosingTheCircuit_orAdminReset_isPickedUp() {
        when(store.getState("ep_1")).thenReturn("OPEN");
        assertThat(manager.getOrCreate("ep_1").getState()).isEqualTo(CircuitBreaker.State.OPEN);

        when(store.getState("ep_1")).thenReturn("CLOSED");
        assertThat(manager.getOrCreate("ep_1").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void halfOpenIsOnlyAdoptedFromOpen() {
        when(store.getState("ep_1")).thenReturn(null);
        manager.getOrCreate("ep_1");
        when(store.getState("ep_1")).thenReturn("HALF_OPEN");
        assertThat(manager.getOrCreate("ep_1").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void redisReadsAreThrottledByTheSyncInterval() {
        props.getCircuitbreaker().setSyncInterval(Duration.ofHours(1));
        when(store.getState("ep_1")).thenReturn(null);
        manager.getOrCreate("ep_1");

        when(store.getState("ep_1")).thenReturn("OPEN");
        assertThat(manager.getOrCreate("ep_1").getState()).isEqualTo(CircuitBreaker.State.CLOSED); // not re-read yet
    }

    @Test
    void reset_closesTheLocalBreakerAndTheSharedState() {
        when(store.getState("ep_1")).thenReturn("OPEN");
        CircuitBreaker breaker = manager.getOrCreate("ep_1");
        manager.reset("ep_1");
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        org.mockito.Mockito.verify(store).setState("ep_1", "CLOSED");
    }
}
