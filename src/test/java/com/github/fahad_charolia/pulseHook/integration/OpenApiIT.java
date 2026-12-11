package com.github.fahad_charolia.pulseHook.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * The OpenAPI document is public (no API key), lists every route, and declares both authentication schemes.
 * Run with {@code -Dopenapi.out=openapi.yaml} to also write the generated spec to that file.
 */
class OpenApiIT extends BaseIntegrationTest {

    private static final List<String> EXPECTED_PATHS = List.of(
            "/api/v1/events",
            "/api/v1/events/{eventId}",
            "/api/v1/events/{eventId}/attempts",
            "/api/v1/events/{eventId}/retry",
            "/api/v1/endpoints",
            "/api/v1/endpoints/{endpointId}",
            "/api/v1/endpoints/{endpointId}/circuit",
            "/api/v1/endpoints/{endpointId}/circuit/reset",
            "/api/v1/dlq",
            "/api/v1/internal/admin/tenants",
            "/api/v1/internal/admin/tenants/{tenantId}",
            "/api/v1/internal/admin/tenants/{tenantId}/api-key/rotate");

    @SuppressWarnings("unchecked")
    private Map<String, Object> spec() {
        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/v3/api-docs", HttpMethod.GET, null, new ParameterizedTypeReference<>() {});
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return res.getBody();
    }

    @Test
    @SuppressWarnings("unchecked")
    void specIsPublic_andListsEveryRoute() {
        Map<String, Object> spec = spec();

        assertThat(String.valueOf(spec.get("openapi"))).startsWith("3.");
        assertThat(((Map<String, Object>) spec.get("info")).get("title")).isEqualTo("PulseHook API");
        assertThat((Map<String, Object>) spec.get("paths")).containsKeys(EXPECTED_PATHS.toArray(String[]::new));
    }

    @Test
    @SuppressWarnings("unchecked")
    void specDeclaresBothSecuritySchemes() {
        Map<String, Object> schemes = (Map<String, Object>) ((Map<String, Object>) spec().get("components")).get("securitySchemes");
        assertThat(schemes).containsKeys("tenantApiKey", "adminToken");
        assertThat(((Map<String, Object>) schemes.get("tenantApiKey")).get("scheme")).isEqualTo("bearer");
        assertThat(((Map<String, Object>) schemes.get("adminToken")).get("name")).isEqualTo("X-Admin-Token");
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishEventDocumentsItsResponses() {
        Map<String, Object> post = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) spec().get("paths"))
                .get("/api/v1/events")).get("post");
        assertThat((Map<String, Object>) post.get("responses")).containsKeys("200", "202", "401", "429");
        assertThat(post.get("security")).isNotNull();
    }

    /** Guards against springdoc silently dropping a response body (it once copied one handler's 200 onto every route). */
    @Test
    @SuppressWarnings("unchecked")
    void everySuccessResponseWithABodyHasASchema() {
        Map<String, Object> paths = (Map<String, Object>) spec().get("paths");
        // 204 routes have no body by design
        List<String> noBody = List.of("/api/v1/endpoints/{endpointId}/circuit/reset");
        paths.forEach((path, ops) -> ((Map<String, Object>) ops).forEach((method, op) -> {
            Map<String, Object> responses = (Map<String, Object>) ((Map<String, Object>) op).get("responses");
            boolean hasSuccessBody = responses.entrySet().stream()
                    .filter(e -> e.getKey().startsWith("2") && !e.getKey().equals("204"))
                    .anyMatch(e -> ((Map<String, Object>) e.getValue()).containsKey("content"));
            boolean expectsBody = !method.equals("delete") && !noBody.contains(path);
            if (expectsBody) {
                assertThat(hasSuccessBody).as(method.toUpperCase() + " " + path + " documents a success body").isTrue();
            }
        }));
    }

    @Test
    void swaggerUiIsReachableWithoutAnApiKey() {
        ResponseEntity<String> res = restTemplate.getForEntity("/swagger-ui/index.html", String.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /** Not an assertion: exports the spec when -Dopenapi.out=<file> is given (used to refresh openapi.yaml). */
    @Test
    void exportSpec_whenRequested() throws Exception {
        String out = System.getProperty("openapi.out");
        if (out == null || out.isBlank()) return;
        ResponseEntity<String> yaml = restTemplate.getForEntity("/v3/api-docs.yaml", String.class);
        assertThat(yaml.getStatusCode()).isEqualTo(HttpStatus.OK);
        // the test server runs on a random port; the published spec should not contain it
        String body = yaml.getBody().replaceAll("http://localhost:\\d+", "http://localhost:8080");
        Files.writeString(Path.of(out), body, StandardCharsets.UTF_8);
    }
}
