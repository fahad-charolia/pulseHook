package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.circuitbreaker.CircuitBreakerManager;
import com.github.fahad_charolia.pulseHook.circuitbreaker.CircuitBreakerStateStore;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import java.util.Map;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

class CircuitBreakerIT extends BaseIntegrationTest {

    @Autowired
    private CircuitBreakerManager cbRegistry;

    @Autowired
    private CircuitBreakerStateStore stateStore;

    @BeforeEach
    void setUpWireMock() {
        WireMock.configureFor(WIREMOCK.getHost(), WIREMOCK.getMappedPort(8080));
        WireMock.reset();
    }

    @Test
    void circuitOpens_afterFailureThreshold_statePersistedToRedis() {
        WireMock.stubFor(WireMock.post("/cb-open").willReturn(WireMock.serverError()));

        testEndpoint = createEndpoint(wireMockBaseUrl() + "/cb-open", "payment.succeeded");

        // Publish enough events to breach the circuit breaker threshold
        // (minimumNumberOfCalls=3, failureRateThreshold=50% in test config)
        for (int i = 0; i < 6; i++) {
            restTemplate.exchange("/api/v1/events", HttpMethod.POST,
                    new HttpEntity<>(
                            publishEventBody("payment.succeeded", "key-cb-" + i),
                            bearerHeaders()
                    ),
                    new ParameterizedTypeReference<>() {}
            );
        }

        String endpointId = testEndpoint.getEndpointId();

        Awaitility.await().atMost(15, SECONDS).untilAsserted(() -> {
            assertThat(cbRegistry.getState(endpointId)).isEqualTo("OPEN");
            // Verify Redis also reflects OPEN — cross-instance state sharing
            assertThat(stateStore.getState(endpointId)).isEqualTo("OPEN");
        });
    }

    @Test
    void circuitReset_viaManagementApi_closesCircuitAndUpdatesRedis() {
        testEndpoint = createEndpoint(wireMockBaseUrl() + "/cb-reset", "payment.succeeded");

        // Force open the circuit directly
        cbRegistry.getOrCreate(testEndpoint.getEndpointId()).transitionToOpenState();
        assertThat(cbRegistry.getState(testEndpoint.getEndpointId())).isEqualTo("OPEN");

        // Reset via management API
        ResponseEntity<Void> res = restTemplate.exchange(
                "/api/v1/endpoints/" + testEndpoint.getEndpointId() + "/circuit/reset",
                HttpMethod.POST,
                new HttpEntity<>(bearerHeaders()),
                Void.class
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(cbRegistry.getState(testEndpoint.getEndpointId())).isEqualTo("CLOSED");
        assertThat(stateStore.getState(testEndpoint.getEndpointId())).isEqualTo("CLOSED");
    }

    @Test
    void circuitState_visibleViaManagementApi() {
        testEndpoint = createEndpoint(wireMockBaseUrl() + "/cb-status", "payment.succeeded");

        cbRegistry.getOrCreate(testEndpoint.getEndpointId()).transitionToOpenState();

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/endpoints/" + testEndpoint.getEndpointId() + "/circuit",
                HttpMethod.GET,
                new HttpEntity<>(bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().get("state")).isEqualTo("OPEN");
        assertThat(res.getBody().get("endpoint_id")).isEqualTo(testEndpoint.getEndpointId());
    }
}
