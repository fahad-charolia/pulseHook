package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.domain.enums.TenantTier;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EventIngestionIT extends BaseIntegrationTest {

    @Test
    void publishEvent_validRequest_returns202AndPersistsEvent() {
        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-valid-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody()).containsKey("event_id");
        assertThat(res.getBody()).containsKey("status");
        assertThat(res.getBody().get("status")).isEqualTo("PENDING");

        // Verify persisted in PostgreSQL
        String eventId = (String) res.getBody().get("event_id");
        assertThat(eventRepository.findById(eventId)).isPresent();
    }

    @Test
    void publishEvent_missingAuthHeader_returns401() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> res = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-noauth"),
                        headers
                ),
                String.class
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void publishEvent_wrongApiKey_returns401() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth("completely-wrong-key");
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> res = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-wrongauth"),
                        headers
                ),
                String.class);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void publishEvent_invalidEventTypeFormat_returns400() {
        String body = """
            {
              "eventType": "PAYMENT_SUCCEEDED",
              "payload": {"amount": 500},
              "idempotencyKey": "key-bad-type"
            }
            """;

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(body, bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().get("error")).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void publishEvent_missingIdempotencyKey_returns400() {
        String body = """
            {
              "eventType": "payment.succeeded",
              "payload": {"amount": 500}
            }
            """;

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(body, bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().get("error")).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void getEvent_existingEvent_returnsEventWithStatus() {
        // Publish first
        ResponseEntity<Map<String, Object>> published = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-get-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(published.getBody()).isNotNull();
        String eventId = (String) published.getBody().get("event_id");

        // Fetch by ID
        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events/" + eventId, HttpMethod.GET,
                new HttpEntity<>(bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().get("event_id")).isEqualTo(eventId);
    }

    @Test
    void getEvent_differentTenantEvent_returns404() {
        // Create a second tenant
        Tenant otherTenant = new Tenant();
        otherTenant.setTenantId("ten_other_" + UUID.randomUUID());
        otherTenant.setName("Other Tenant " + UUID.randomUUID());
        String apiKey = "pk_test_123456789efg_other-api-key";
        String prefix = apiKey.split("_", 4)[2];
        otherTenant.setApiKeyPrefix(prefix);
        otherTenant.setApiKeyHash(passwordEncoder.encode(apiKey));
        otherTenant.setTier(TenantTier.FREE);
        tenantRepository.save(otherTenant);

        // Publish as the main test tenant
        ResponseEntity<Map<String, Object>> published = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-cross-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(published.getBody()).isNotNull();
        String eventId = (String) published.getBody().get("event_id");

        // Try to fetch it using the other tenant\'s API key
        HttpHeaders otherHeaders = new HttpHeaders();
        otherHeaders.setBearerAuth(apiKey);
        otherHeaders.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events/" + eventId, HttpMethod.GET,
                new HttpEntity<>(otherHeaders),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}