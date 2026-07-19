package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.delivery.domain.enums.DeliveryAttemptStatus;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

class DeliveryWorkerIT extends BaseIntegrationTest {

    @BeforeEach
    void setUpWireMock() {
        // Reset WireMock stubs before each test
        WireMock.configureFor(WIREMOCK.getHost(), WIREMOCK.getMappedPort(8080));
        WireMock.reset();
    }

    @Test
    void happyPath_endpointReturns200_eventMarkedDelivered() {
        WireMock.stubFor(WireMock.post("/webhook").willReturn(WireMock.ok()));

        testEndpoint = createEndpoint(wireMockBaseUrl() + "/webhook", "payment.succeeded");

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-happy-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getBody()).isNotNull();
        String eventId = (String) res.getBody().get("event_id");

        Awaitility.await().atMost(10, SECONDS).untilAsserted(() -> {
            List<DeliveryAttempt> attempts = attemptRepository.findByEventEventId(eventId);
            assertThat(attempts).hasSize(1);
            assertThat(attempts.getFirst().getStatus()).isEqualTo(DeliveryAttemptStatus.SUCCESS);
            assertThat(attempts.getFirst().getHttpStatusCode()).isEqualTo(200);
            Optional<WebhookEvent> event = eventRepository.findById(eventId);
            assertThat(event).isPresent();
            assertThat(event.get().getStatus()).isEqualTo(EventStatus.DELIVERED);
        });
    }

    @Test
    void hmacSignature_deliveryRequest_hasCorrectSignatureHeader() {
        WireMock.stubFor(WireMock.post("/webhook-sig").willReturn(WireMock.ok()));

        testEndpoint = createEndpoint(wireMockBaseUrl() + "/webhook-sig", "payment.succeeded");

        restTemplate.exchange("/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-sig-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        Awaitility.await().atMost(10, SECONDS).untilAsserted(() -> {
            var requests = WireMock.findAll(WireMock.postRequestedFor(WireMock.urlEqualTo("/webhook-sig")));
            assertThat(requests).hasSize(1);

            String sig = requests.getFirst().getHeader("X-PulseHook-Signature");
            assertThat(sig).matches("t=\\d+,v1=[a-f0-9]{64}");
            assertThat(requests.getFirst().getHeader("X-PulseHook-Event-Id")).isNotBlank();
        });
    }

    @Test
    void transientFailure_endpoint500_attemptRecordedWithRetryScheduled() {
        WireMock.stubFor(WireMock.post("/webhook-fail").willReturn(WireMock.serverError()));

        testEndpoint = createEndpoint(wireMockBaseUrl() + "/webhook-fail", "payment.succeeded");

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-fail-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getBody()).isNotNull();
        String eventId = (String) res.getBody().get("event_id");

        Awaitility.await().atMost(10, SECONDS).untilAsserted(() -> {
            List<DeliveryAttempt> attempts = attemptRepository.findByEventEventId(eventId);
            assertThat(attempts).hasSize(1);
            assertThat(attempts.getFirst().getStatus()).isEqualTo(DeliveryAttemptStatus.FAILED);
            assertThat(attempts.getFirst().getHttpStatusCode()).isEqualTo(500);
            // next_retry_at must be in the future
            assertThat(attempts.getFirst().getNextRetryAt()).isNotNull();
            assertThat(attempts.getFirst().getNextRetryAt()).isAfter(java.time.OffsetDateTime.now());
        });
    }

    @Test
    void permanentFailure_endpoint404_nRetryScheduled_eventDeadLettered() {
        WireMock.stubFor(WireMock.post("/webhook-perm").willReturn(WireMock.notFound()));

        testEndpoint = createEndpoint(wireMockBaseUrl() + "/webhook-perm", "payment.succeeded");

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-perm-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getBody()).isNotNull();
        String eventId = (String) res.getBody().get("event_id");

        Awaitility.await().atMost(10, SECONDS).untilAsserted(() -> {
            List<DeliveryAttempt> attempts = attemptRepository.findByEventEventId(eventId);
            assertThat(attempts).hasSize(1);
            assertThat(attempts.getFirst().getStatus()).isEqualTo(DeliveryAttemptStatus.FAILED);
            assertThat(attempts.getFirst().getNextRetryAt()).isNull(); // no retry
            Optional<WebhookEvent> event = eventRepository.findById(eventId);
            assertThat(event).isPresent();
            assertThat(event.get().getStatus()).isEqualTo(EventStatus.DEAD_LETTERED);
        });
    }

    @Test
    void partialFailure_onlyFailedEndpointRetried_successfulEndpointNotDuplicated() {
        // Endpoint 1: always returns 200
        WireMock.stubFor(WireMock.post("/ep1").willReturn(WireMock.ok()));
        // Endpoint 2: always returns 500
        WireMock.stubFor(WireMock.post("/ep2").willReturn(WireMock.serverError()));

        createEndpoint(wireMockBaseUrl() + "/ep1", "payment.succeeded");
        createEndpoint(wireMockBaseUrl() + "/ep2", "payment.succeeded");

        restTemplate.exchange("/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-partial-001"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        // After initial delivery: ep1 called once, ep2 called once
        Awaitility.await().atMost(10, SECONDS).untilAsserted(() -> {
            WireMock.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo("/ep1")));
            WireMock.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo("/ep2")));
        });

        // Switch ep2 to return 200 so next retry succeeds
        WireMock.stubFor(WireMock.post("/ep2").willReturn(WireMock.ok()));

        // Wait for retry scheduler (30s fixedDelay, but test uses short config)
        Awaitility.await().atMost(35, SECONDS).untilAsserted(() -> {
            // ep1 still exactly 1 call — NOT retried despite ep2 failure
            WireMock.verify(1, WireMock.postRequestedFor(WireMock.urlEqualTo("/ep1")));
            // ep2 now 2 calls (initial + retry)
            WireMock.verify(2, WireMock.postRequestedFor(WireMock.urlEqualTo("/ep2")));
        });
    }

    @Test
    void eventType_notSubscribedByEndpoint_notDelivered() {
        WireMock.stubFor(WireMock.post("/ep-refund").willReturn(WireMock.ok()));

        // Endpoint subscribes to refund.created only
        createEndpoint(wireMockBaseUrl() + "/ep-refund", "refund.created");

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange(
                "/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(
                        publishEventBody("payment.succeeded", "key-wrong-type"),
                        bearerHeaders()
                ),
                new ParameterizedTypeReference<>() {}
        );

        assertThat(res.getBody()).isNotNull();
        String eventId = (String) res.getBody().get("event_id");

        Awaitility.await().atMost(10, SECONDS).untilAsserted(() -> {
            // Event is delivered (no endpoints to send to = done)
            Optional<WebhookEvent> event = eventRepository.findById(eventId);
            assertThat(event).isPresent();
            assertThat(event.get().getStatus()).isEqualTo(EventStatus.DELIVERED);
            // WireMock received no calls
            WireMock.verify(0, WireMock.postRequestedFor(WireMock.urlEqualTo("/ep-refund")));
        });
    }
}
