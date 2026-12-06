package com.github.fahad_charolia.pulseHook.integration;

import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Liveness must not depend on external systems; readiness must. */
class HealthProbesIT extends BaseIntegrationTest {

    private ResponseEntity<Map<String, Object>> get(String path) {
        return restTemplate.exchange(path, HttpMethod.GET, null, new ParameterizedTypeReference<>() {});
    }

    @Test
    void liveness_isUp_andReportsNoDependencies() {
        ResponseEntity<Map<String, Object>> res = get("/actuator/health/liveness");
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).containsEntry("status", "UP");
        assertThat(String.valueOf(res.getBody())).doesNotContain("kafka").doesNotContain("redis");
    }

    @Test
    void readiness_isUp_whenDependenciesAreReachable() {
        ResponseEntity<Map<String, Object>> res = get("/actuator/health/readiness");
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).containsEntry("status", "UP");
    }
}
