package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.delivery.domain.enums.DeliveryAttemptStatus;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

class RetrySchedulerIT extends BaseIntegrationTest {

    @BeforeEach
    void setUpWireMock() {
        WireMock.configureFor(WIREMOCK.getHost(), WIREMOCK.getMappedPort(8080));
        WireMock.reset();
    }

    @Test
    void failedAttemptWithDueNextRetryAt_isPickedUpAndRedelivered() {
        // Endpoint: first call returns 500, second call returns 200
        WireMock.stubFor(WireMock.post("/retry-ok")
                .inScenario("retry")
                .whenScenarioStateIs("Started")
                .willReturn(WireMock.serverError())
                .willSetStateTo("recovered"));

        WireMock.stubFor(WireMock.post("/retry-ok")
                .inScenario("retry")
                .whenScenarioStateIs("recovered")
                .willReturn(WireMock.ok()));

        testEndpoint = createEndpoint(wireMockBaseUrl() + "/retry-ok", "payment.succeeded");

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-retry-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getBody()).isNotNull();
        String eventId = (String) res.getBody().get("event_id");

        // Attempt 1 fails, next_retry_at is set.
        // Retry scheduler picks it up (short delay in test config).
        // Attempt 2 succeeds.
        // Wait up to 40s covering: delivery + retry scheduler tick
        Awaitility.await().atMost(40, SECONDS).untilAsserted(() -> {
            var attempts = attemptRepository.findByEventEventIdOrderByAttemptNumberAsc(eventId);
            assertThat(attempts).hasSize(2);
            assertThat(attempts.get(0).getStatus()).isEqualTo(DeliveryAttemptStatus.FAILED);
            assertThat(attempts.get(1).getStatus()).isEqualTo(DeliveryAttemptStatus.SUCCESS);
            Optional<WebhookEvent> event = eventRepository.findById(eventId);
            assertThat(event).isPresent();
            assertThat(event.get().getStatus()).isEqualTo(EventStatus.DELIVERED);
        });

        // Exactly 2 HTTP calls made — initial + one retry
        WireMock.verify(2, WireMock.postRequestedFor(WireMock.urlEqualTo("/retry-ok")));
    }

    @Test
    void stuckPendingEvent_noAttempts_recoveredByDetector() {
        WireMock.stubFor(WireMock.post("/recover").willReturn(WireMock.ok()));
        testEndpoint = createEndpoint(wireMockBaseUrl() + "/recover", "payment.succeeded");

        // Insert a PENDING event with no attempt rows (simulates Kafka publish failure)
        WebhookEvent stuckEvent = new WebhookEvent();
        stuckEvent.setEventId("evt_stuck_" + UUID.randomUUID());
        stuckEvent.setTenant(testTenant);
        stuckEvent.setEventType("payment.succeeded");
        stuckEvent.setPayload(objectMapper.readTree("{\"amount\": 999}"));
        stuckEvent.setIdempotencyKey("key-stuck-" + UUID.randomUUID());
        stuckEvent.setStatus(EventStatus.PENDING);
        // Backdated past stuck-after-secs threshold (5s in test config)
        stuckEvent.setCreatedAt(OffsetDateTime.now().minusSeconds(30));
        eventRepository.save(stuckEvent);

        // StuckEventDetector runs every 60s but test uses 5s stuck-after-secs.
        // Wait for recovery cycle to fire and deliver the event.
        Awaitility.await().atMost(75, SECONDS).untilAsserted(() -> {
            Optional<WebhookEvent> event = eventRepository.findById(stuckEvent.getEventId());
            assertThat(event).isPresent();
            assertThat(event.get().getStatus()).isEqualTo(EventStatus.DELIVERED);
        });
    }
}
