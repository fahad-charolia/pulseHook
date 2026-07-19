package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.tenant.domain.enums.TenantTier;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitIT extends BaseIntegrationTest {

    @Test
    void freeTierTenant_exceedsRateLimit_returns429WithRetryAfterHeader() {
        // Create a free-tier tenant — limit is 100 events/minute.
        // We use a low test limit override in application-test.yml for speed.
        Tenant freeTenant = new Tenant();
        freeTenant.setTenantId("ten_free_" + UUID.randomUUID());
        freeTenant.setName("Free Tenant " + UUID.randomUUID());
        String apiKey = "pk_test_123456789efg_freeTenantSecret";
        String prefix = apiKey.split("_", 4)[2];
        freeTenant.setApiKeyPrefix(prefix);
        freeTenant.setApiKeyHash(passwordEncoder.encode(apiKey));
        freeTenant.setTier(TenantTier.FREE);
        tenantRepository.save(freeTenant);

        HttpHeaders freeHeaders = new HttpHeaders();
        freeHeaders.setBearerAuth(apiKey);
        freeHeaders.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<Map<String, Object>> lastResponse = null;

        // Send events until rate limit is hit (test config uses low threshold)
        for (int i = 0; i < 110; i++) {
            lastResponse = restTemplate.exchange(
                    "/api/v1/events", HttpMethod.POST,
                    new HttpEntity<>(
                            publishEventBody("payment.succeeded", "key-rl-" + i),
                            freeHeaders
                    ),
                    new ParameterizedTypeReference<>() {}
            );

            if (lastResponse.getStatusCode() == HttpStatus.TOO_MANY_REQUESTS) {
                break;
            }
        }

        assertThat(lastResponse.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(lastResponse.getBody()).isNotNull();
        assertThat(lastResponse.getBody().get("error")).isEqualTo("RATE_LIMIT_EXCEEDED");

        // Retry-After header must be present and positive
        String retryAfter = lastResponse.getHeaders().getFirst("Retry-After");
        assertThat(retryAfter).isNotNull();
        assertThat(Long.parseLong(retryAfter)).isPositive();
    }

    @Test
    void enterpriseTierTenant_noRateLimitApplied() {
        Tenant enterprise = new Tenant();
        enterprise.setTenantId("ten_ent_" + UUID.randomUUID());
        enterprise.setName("Enterprise " + UUID.randomUUID());
        String apiKey = "pk_test_123456789hij_enterpriseTenantSecret";
        String prefix = apiKey.split("_", 4)[2];
        enterprise.setApiKeyPrefix(prefix);
        enterprise.setApiKeyHash(passwordEncoder.encode(apiKey));
        enterprise.setTier(TenantTier.ENTERPRISE);
        tenantRepository.save(enterprise);

        HttpHeaders entHeaders = new HttpHeaders();
        entHeaders.setBearerAuth(apiKey);
        entHeaders.setContentType(MediaType.APPLICATION_JSON);

        // Send 200 requests — enterprise has no limit, all should be 202
        for (int i = 0; i < 200; i++) {
            ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                    "/api/v1/events", HttpMethod.POST,
                    new HttpEntity<>(
                            publishEventBody("payment.succeeded", "key-ent-" + i),
                            entHeaders
                    ),
                    new ParameterizedTypeReference<>() {}
            );
            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        }
    }
}
