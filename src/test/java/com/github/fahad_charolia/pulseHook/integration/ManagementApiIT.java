package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.delivery.domain.enums.DeliveryAttemptStatus;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class ManagementApiIT extends BaseIntegrationTest {

    @BeforeEach
    void setUpWireMock() {
        WireMock.configureFor(WIREMOCK.getHost(), WIREMOCK.getMappedPort(8080));
        WireMock.reset();
    }

    @Test
    void getDeliveryAttempts_afterDelivery_returnsAttemptHistory() {
        WireMock.stubFor(WireMock.post("/mgmt-ok").willReturn(WireMock.ok()));
        testEndpoint = createEndpoint(wireMockBaseUrl() + "/mgmt-ok", "payment.succeeded");

        ResponseEntity<Map<String, Object>> published = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-mgmt-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(published.getBody()).isNotNull();
        String eventId = (String) published.getBody().get("event_id");

        Awaitility.await().atMost(10, SECONDS).untilAsserted(() -> {
            ResponseEntity<List<Map<String, Object>>> res = restTemplate.exchange(
                    "/api/v1/events/" + eventId + "/attempts",
                    HttpMethod.GET,
                    new HttpEntity<>(bearerHeaders()),
                    new ParameterizedTypeReference<>() {}
            );

            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(res.getBody()).hasSize(1);

            Map<String, Object> attempt = res.getBody().getFirst();
            assertThat(attempt.get("status")).isEqualTo("SUCCESS");
            assertThat(attempt.get("attempt_number")).isEqualTo(1);
            assertThat(attempt.get("http_status_code")).isEqualTo(200);
        });
    }

    @Test
    void manualRetry_deadLetteredEvent_returns202AndEventRequeued() {
        // Create a DEAD_LETTERED event directly in DB
        testEndpoint = createEndpoint(wireMockBaseUrl() + "/retry-ep", "payment.succeeded");

        WebhookEvent event = new WebhookEvent();
        event.setEventId("evt_dead_" + UUID.randomUUID());
        event.setTenant(testTenant);
        event.setEventType("payment.succeeded");
        event.setPayload(objectMapper.readTree("{\"amount\": 500}"));
        event.setIdempotencyKey("key-dead-001");
        event.setStatus(EventStatus.DEAD_LETTERED);
        eventRepository.save(event);

        // Add a failed attempt row
        DeliveryAttempt failedAttempt = new DeliveryAttempt();
        failedAttempt.setAttemptId("att_dead_" + UUID.randomUUID());
        failedAttempt.setEvent(event);
        failedAttempt.setEndpoint(testEndpoint);
        failedAttempt.setAttemptNumber(5);
        failedAttempt.setStatus(DeliveryAttemptStatus.FAILED);
        attemptRepository.save(failedAttempt);

        // Configure WireMock to return 200 this time
        WireMock.stubFor(WireMock.post("/retry-ep").willReturn(WireMock.ok()));

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events/" + event.getEventId() + "/retry",
                HttpMethod.POST,
                new HttpEntity<>(bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().get("status")).isEqualTo("PENDING");

        Awaitility.await().atMost(15, SECONDS).untilAsserted(() ->{
            Optional<WebhookEvent> updatedEvent = eventRepository.findById(event.getEventId());
            assertThat(updatedEvent).isPresent();
            assertThat(updatedEvent.get().getStatus()).isEqualTo(EventStatus.DELIVERED);
        });
    }

    @Test
    void listDlq_returnsDeadLetteredEventsForTenant() {
        // Seed two DEAD_LETTERED events for this tenant
        for (int i = 0; i < 2; i++) {
            WebhookEvent e = new WebhookEvent();
            e.setEventId("evt_dlq_" + i + "_" + UUID.randomUUID());
            e.setTenant(testTenant);
            e.setEventType("payment.succeeded");
            e.setPayload(objectMapper.valueToTree(Map.of(
                    "eventNo", i
            )));
            e.setIdempotencyKey("key-dlq-" + i);
            e.setStatus(EventStatus.DEAD_LETTERED);
            eventRepository.save(e);
        }

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/dlq", HttpMethod.GET,
                new HttpEntity<>(bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        List<?> content = (List<?>) res.getBody().get("content");
        assertThat(content).hasSize(2);
    }

    @Test
    void manualRetry_activeEvent_returns409() {
        ResponseEntity<Map<String, Object>> published = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-active-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(published.getBody()).isNotNull();
        String eventId = (String) published.getBody().get("event_id");

        // Immediately try to retry a PENDING event — should fail
        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events/" + eventId + "/retry",
                HttpMethod.POST,
                new HttpEntity<>(bearerHeaders()),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().get("error")).isEqualTo("INVALID_STATE");
    }
}
