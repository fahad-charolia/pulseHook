package com.github.fahad_charolia.pulseHook.integration;

import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Client mistakes must come back as 4xx with an error code, never as 500. */
class ClientErrorsIT extends BaseIntegrationTest {

    private ResponseEntity<Map<String, Object>> call(HttpMethod method, String path, HttpHeaders headers, String body) {
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), new ParameterizedTypeReference<>() {});
    }

    @Test
    void unknownRoute_is404() {
        ResponseEntity<Map<String, Object>> res = call(HttpMethod.GET, "/api/v1/does-not-exist", bearerHeaders(), null);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(res.getBody()).containsEntry("error", "NOT_FOUND");
    }

    @Test
    void wrongHttpMethod_is405() {
        ResponseEntity<Map<String, Object>> res = call(HttpMethod.DELETE, "/api/v1/events", bearerHeaders(), null);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(res.getBody()).containsEntry("error", "METHOD_NOT_ALLOWED");
    }

    @Test
    void malformedJson_is400() {
        ResponseEntity<Map<String, Object>> res = call(HttpMethod.POST, "/api/v1/events", bearerHeaders(), "{bad json");
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("error", "MALFORMED_REQUEST");
    }

    @Test
    void missingBody_is400() {
        ResponseEntity<Map<String, Object>> res = call(HttpMethod.POST, "/api/v1/events", bearerHeaders(), null);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void wrongContentType_is415() {
        HttpHeaders headers = bearerHeaders();
        headers.setContentType(MediaType.TEXT_PLAIN);
        ResponseEntity<Map<String, Object>> res = call(HttpMethod.POST, "/api/v1/events", headers, "x");
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(res.getBody()).containsEntry("error", "UNSUPPORTED_MEDIA_TYPE");
    }
}
