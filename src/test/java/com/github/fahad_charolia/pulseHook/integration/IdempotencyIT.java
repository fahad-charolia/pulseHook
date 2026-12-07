package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.domain.enums.TenantTier;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;


import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class IdempotencyIT extends BaseIntegrationTest {

    @Test
    void duplicateIdempotencyKey_returns200WithSameEventId() {
        String key = "idem-key-" + UUID.randomUUID();

        ResponseEntity<Map<String, Object>> first = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", key),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        ResponseEntity<Map<String, Object>> second = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", key),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(first.getBody()).isNotNull();
        assertThat(second.getBody()).isNotNull();
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK); // duplicate
        assertThat(second.getBody().get("event_id")).isEqualTo(first.getBody().get("event_id"));
        assertThat(second.getBody().get("duplicate")).isEqualTo(true);

        // Only one event in DB — not two
        assertThat(eventRepository.findByTenantTenantIdAndIdempotencyKey(testTenant.getTenantId(), key)).isPresent();
        assertThat(eventRepository.count()).isEqualTo(1);
    }

    @Test
    void duplicateKey_whenRedisForgotIt_isCaughtByTheDatabaseAndAnsweredCleanly() {
        String key = "idem-redis-miss-" + UUID.randomUUID();
        var first = restTemplate.exchange("/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(publishEventBody("payment.succeeded", key), bearerHeaders()),
                new ParameterizedTypeReference<Map<String, Object>>() {});

        // Simulate Redis being down/flushed: the idempotency claim is gone, only the DB constraint remains.
        redisTemplate.delete("idempotency:" + testTenant.getTenantId() + ":" + key);

        var second = restTemplate.exchange("/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(publishEventBody("payment.succeeded", key), bearerHeaders()),
                new ParameterizedTypeReference<Map<String, Object>>() {});

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody().get("event_id")).isEqualTo(first.getBody().get("event_id"));
        assertThat(second.getBody().get("duplicate")).isEqualTo(true);
        assertThat(eventRepository.count()).isEqualTo(1);
    }

    @Test
    void sameIdempotencyKey_differentTenants_treatedAsDifferentEvents() {
        // Create second tenant
        Tenant tenant2 = new Tenant();
        tenant2.setTenantId("ten_2_" + UUID.randomUUID());
        tenant2.setName("Tenant 2 " + UUID.randomUUID());
        String apiKey = "pk_test_123456789efg_tenant2-api-key";
        String prefix = apiKey.split("_", 4)[2];
        tenant2.setApiKeyPrefix(prefix);
        tenant2.setApiKeyHash(passwordEncoder.encode(apiKey));
        tenant2.setTier(TenantTier.FREE);
        tenantRepository.save(tenant2);

        String sharedKey = "shared-idem-key";

        // Publish from tenant 1
        ResponseEntity<Map<String, Object>> res1 = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", sharedKey),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        // Publish from tenant 2 with the same idempotency key — different tenant
        HttpHeaders tenant2Headers = new HttpHeaders();
        tenant2Headers.setBearerAuth(apiKey);
        tenant2Headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<Map<String, Object>> res2 = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", sharedKey),
                        tenant2Headers
                ),
                new ParameterizedTypeReference<>() {}
        );

        // Both should be 202 — same key, different tenants = different events
        assertThat(res1.getBody()).isNotNull();
        assertThat(res2.getBody()).isNotNull();
        assertThat(res1.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(res2.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(res1.getBody().get("event_id")).isNotEqualTo(res2.getBody().get("event_id"));
        assertThat(eventRepository.count()).isEqualTo(2);
    }
}
