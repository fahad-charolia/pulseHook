package com.github.fahad_charolia.pulseHook.integration;

import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs with the production SSRF policy (private networks NOT allowed). */
@TestPropertySource(properties = "pulsehook.ssrf.allow-private-networks=false")
class SsrfEndpointIT extends BaseIntegrationTest {

    private ResponseEntity<Map<String, Object>> register(String url) {
        String body = """
            {"url": "%s", "eventTypes": ["payment.succeeded"]}
            """.formatted(url);
        return restTemplate.exchange("/api/v1/endpoints", HttpMethod.POST,
                new HttpEntity<>(body, bearerHeaders()), new ParameterizedTypeReference<>() {});
    }

    @Test
    void cloudMetadataAddress_isRejected() {
        ResponseEntity<Map<String, Object>> res = register("http://169.254.169.254/latest/meta-data/");
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("error", "INVALID_ENDPOINT_URL");
        assertThat(endpointRepository.count()).isZero();
    }

    @Test
    void loopbackAndPrivateAddresses_areRejected() {
        for (String url : new String[]{"http://localhost:8080/hook", "http://127.0.0.1/hook",
                "http://10.0.0.7/hook", "http://192.168.0.10/hook", "http://[::1]/hook"}) {
            assertThat(register(url).getStatusCode()).as(url).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(endpointRepository.count()).isZero();
    }
}
