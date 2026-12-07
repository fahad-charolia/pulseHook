package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.endpoint.dto.RegisterEndpointRequest;
import com.github.fahad_charolia.pulseHook.tenant.domain.Tenant;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.tenant.domain.enums.TenantTier;
import com.github.fahad_charolia.pulseHook.delivery.repository.DeliveryAttemptRepository;
import com.github.fahad_charolia.pulseHook.tenant.repository.TenantRepository;
import com.github.fahad_charolia.pulseHook.endpoint.repository.WebhookEndpointRepository;
import com.github.fahad_charolia.pulseHook.event.repository.WebhookEventRepository;
import com.github.fahad_charolia.pulseHook.outbox.OutboxRepository;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.kafka.ConfluentKafkaContainer;
import org.wiremock.integrations.testcontainers.WireMockContainer;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
public abstract class BaseIntegrationTest {

    // Static containers — started ONCE for the entire test suite,
    // shared across all subclasses. Significantly faster than
    // starting a new container per test class.

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16")
                    .withDatabaseName("pulsehook_test")
                    .withUsername("test")
                    .withPassword("test")
                    .withReuse(true); // reuse container across Maven runs if unchanged

    @SuppressWarnings("resource")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
                    .withExposedPorts(6379)
                    .withReuse(true);

    static final ConfluentKafkaContainer KAFKA = new ConfluentKafkaContainer("confluentinc/cp-kafka:7.4.0")
                    .withReuse(true);

    // WireMock for mocking customer HTTP endpoints during delivery tests.
    // Subclasses that need it can call wireMockBaseUrl().
    static final WireMockContainer WIREMOCK = new WireMockContainer("wiremock/wiremock:3.3.1")
                    .withReuse(true);

    static {
        Startables.deepStart(Stream.of(POSTGRES,  REDIS, KAFKA, WIREMOCK)).join();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379).toString());
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    // ── Injected beans ──────────────────────────────────────────────────
    @Autowired
    protected TestRestTemplate restTemplate;

    @Autowired
    protected TenantRepository tenantRepository;

    @Autowired
    protected WebhookEndpointRepository endpointRepository;

    @Autowired
    protected WebhookEventRepository eventRepository;

    @Autowired
    protected DeliveryAttemptRepository attemptRepository;

    @Autowired
    protected PasswordEncoder passwordEncoder;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected StringRedisTemplate redisTemplate;

    @Autowired
    protected OutboxRepository outboxRepository;

    // ── Test fixtures ───────────────────────────────────────────────────
    protected Tenant testTenant;
    protected WebhookEndpoint testEndpoint;
    protected final String TEST_API_KEY = "pk_test_123456789abc_testsecret";

    @BeforeEach
    void setUpBase() {
        testTenant = new Tenant();
        testTenant.setTenantId("ten_" + UUID.randomUUID().toString().replace("-", ""));
        testTenant.setName("Test Tenant " + UUID.randomUUID()); // unique per run
        // Ensure the test API key matches the parser's expected format: pk_{env}_{12char_prefix}_{secret}
        String[] parts = TEST_API_KEY.split("_", 4);
        String prefix = parts[2];
        testTenant.setApiKeyPrefix(prefix);
        testTenant.setApiKeyHash(passwordEncoder.encode(TEST_API_KEY));
        testTenant.setTier(TenantTier.PRO);
        tenantRepository.save(testTenant);
    }

    @AfterEach
    void tearDownBase() {
        // Clean up in reverse FK order to avoid constraint violations.
        // delivery_attempts → webhook_events → webhook_endpoints → tenants
        outboxRepository.deleteAllInBatch();   // one DELETE: the relay may be deleting the same rows concurrently
        attemptRepository.deleteAll();
        eventRepository.deleteAll();
        endpointRepository.deleteAll();
        tenantRepository.deleteAll();

        WireMock.configureFor(WIREMOCK.getHost(), WIREMOCK.getMappedPort(8080));
        WireMock.reset(); // clears all stubs AND request journal — critical for cross-class isolation

        assert redisTemplate.getConnectionFactory() != null;
        redisTemplate.getConnectionFactory().getConnection().serverCommands().flushAll();
    }

    // ── Shared helpers ──────────────────────────────────────────────────

    protected HttpHeaders bearerHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TEST_API_KEY);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    protected WebhookEndpoint createEndpoint(String url, String... eventTypes) {
        WebhookEndpoint endpoint = new WebhookEndpoint();
        endpoint.setEndpointId("ep_" + UUID.randomUUID().toString().replace("-", ""));
        endpoint.setTenant(testTenant);
        endpoint.setUrl(url);
        endpoint.setSigningSecret("whsec_dGVzdHNlY3JldHRoYXRpc2F0MzJieXRlc2xvbmc");
        endpoint.setEventTypes(List.of(eventTypes));
        endpoint.setActive(true);
        RegisterEndpointRequest.RetryPolicyDto retryPolicy = new RegisterEndpointRequest.RetryPolicyDto();
        endpoint.setRetryPolicy(objectMapper.valueToTree(retryPolicy));
        return endpointRepository.save(endpoint);
    }

    protected String wireMockBaseUrl() {
        return "http://" + WIREMOCK.getHost() + ":" + WIREMOCK.getMappedPort(8080);
    }

    protected String publishEventBody(String eventType, String idempotencyKey) {
        return """
            {
              "eventType": "%s",
              "payload": {"amount": 1000, "currency": "USD"},
              "idempotencyKey": "%s"
            }
            """.formatted(eventType, idempotencyKey);
    }
}