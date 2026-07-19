package com.github.fahad_charolia.pulseHook.integration;

import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EndpointRegistrationIT extends BaseIntegrationTest {

    @Test
    void registerEndpoint_validRequest_returns201WithSigningSecret() {
        String body = """
            {
              "url": "https://example.com/webhook",
              "eventTypes": ["payment.succeeded", "refund.created"]
            }
            """;

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/endpoints", HttpMethod.POST,
                new HttpEntity<>(body, bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody()).containsKey("endpoint_id");
        assertThat(res.getBody()).containsKey("signing_secret");
        // Signing secret must start with whsec_ prefix
        assertThat((String) res.getBody().get("signing_secret")).startsWith("whsec_");
    }

    @Test
    void registerEndpoint_duplicateUrl_returns409() {
        String body = """
            {
              "url": "https://example.com/webhook-dup",
              "eventTypes": ["payment.succeeded"]
            }
            """;

        // First registration
        restTemplate.exchange("/api/v1/endpoints", HttpMethod.POST, new HttpEntity<>(body, bearerHeaders()), Map.class);

        // Duplicate registration
        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/endpoints", HttpMethod.POST,
                new HttpEntity<>(body, bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().get("error")).isEqualTo("DUPLICATE_ENDPOINT");
    }


    @Test
    void listEndpoints_returnsOnlyActiveEndpointsWithoutSigningSecret() {
        String body = """
            {
              "url": "https://example.com/webhook-list",
              "eventTypes": ["payment.succeeded"]
            }
            """;
        restTemplate.exchange("/api/v1/endpoints", HttpMethod.POST,
                new HttpEntity<>(body, bearerHeaders()), Map.class);

        ResponseEntity<List<Map<String, Object>>> res = restTemplate.exchange(
                "/api/v1/endpoints", HttpMethod.GET,
                new HttpEntity<>(bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).hasSize(1);

        Map<String, Object> ep = res.getBody().getFirst();
        assertThat(ep).doesNotContainKey("signing_secret"); // must not be returned
        assertThat(ep.get("is_active")).isEqualTo(true);
    }

    @Test
    void deactivateEndpoint_returns204AndEndpointNoLongerListed() {
        ResponseEntity<Map<String, Object>> created = restTemplate.exchange(
                "/api/v1/endpoints", HttpMethod.POST,
                new HttpEntity<>("""
                {"url":"https://example.com/deactivate","eventTypes":["payment.succeeded"]}
                """, bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(created.getBody()).isNotNull();
        String endpointId = (String) created.getBody().get("endpoint_id");

        ResponseEntity<Void> deleted = restTemplate.exchange(
                "/api/v1/endpoints/" + endpointId, HttpMethod.DELETE,
                new HttpEntity<>(bearerHeaders()),
                Void.class
        );

        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // Deactivated endpoint should not appear in list
        ResponseEntity<List<Map<String, Object>>> list = restTemplate.exchange(
                "/api/v1/endpoints", HttpMethod.GET,
                new HttpEntity<>(bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(list.getBody()).isEmpty();
    }

    @Test
    void registerEndpoint_emptyEventTypes_returns400() {
        String body = """
            {
              "url": "https://example.com/webhook",
              "eventTypes": []
            }
            """;
        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/endpoints", HttpMethod.POST,
                new HttpEntity<>(body, bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void registerEndpoint_invalidUrlFormat_returns400() {
        String body = """
            {
              "url": "not-a-valid-url",
              "eventTypes": ["payment.succeeded"]
            }
            """;
        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/endpoints", HttpMethod.POST,
                new HttpEntity<>(body, bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}