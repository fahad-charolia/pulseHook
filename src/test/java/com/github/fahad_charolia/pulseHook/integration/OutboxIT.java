package com.github.fahad_charolia.pulseHook.integration;

import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import com.github.fahad_charolia.pulseHook.delivery.domain.enums.DeliveryAttemptStatus;
import com.github.fahad_charolia.pulseHook.event.domain.WebhookEvent;
import com.github.fahad_charolia.pulseHook.event.domain.enums.EventStatus;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import com.github.fahad_charolia.pulseHook.outbox.OutboxMessage;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

/** Messages stored in the outbox reach Kafka and the worker, and the outbox drains afterwards. */
class OutboxIT extends BaseIntegrationTest {

    @Test
    void apiPublishedEvent_isRelayedAndOutboxDrains() {
        WireMock.configureFor(WIREMOCK.getHost(), WIREMOCK.getMappedPort(8080));
        WireMock.stubFor(WireMock.post("/outbox-ok").willReturn(WireMock.ok()));
        testEndpoint = createEndpoint(wireMockBaseUrl() + "/outbox-ok", "payment.succeeded");

        ResponseEntity<Map<String, Object>> res = restTemplate.exchange("/api/v1/events", HttpMethod.POST,
                new HttpEntity<>(publishEventBody("payment.succeeded", "key-outbox-001"), bearerHeaders()),
                new ParameterizedTypeReference<>() {});
        String eventId = (String) res.getBody().get("event_id");

        Awaitility.await().atMost(15, SECONDS).untilAsserted(() -> {
            assertThat(eventRepository.findById(eventId).orElseThrow().getStatus()).isEqualTo(EventStatus.DELIVERED);
            assertThat(outboxRepository.findAll()).isEmpty();
        });
    }

    @Test
    void rowLeftBehindByACrash_isStillPublishedAfterwards() throws Exception {
        WireMock.configureFor(WIREMOCK.getHost(), WIREMOCK.getMappedPort(8080));
        WireMock.stubFor(WireMock.post("/outbox-crash").willReturn(WireMock.ok()));
        testEndpoint = createEndpoint(wireMockBaseUrl() + "/outbox-crash", "payment.succeeded");

        // Simulate "event committed, process died before sending": the event and the outbox row exist, nothing else.
        WebhookEvent event = new WebhookEvent();
        event.setEventId("evt_outbox_crash");
        event.setTenant(testTenant);
        event.setEventType("payment.succeeded");
        event.setPayload(objectMapper.readTree("{\"amount\":1}"));
        event.setIdempotencyKey("key-outbox-crash");
        event.setStatus(EventStatus.PENDING);
        eventRepository.saveAndFlush(event);

        OutboxMessage row = new OutboxMessage();
        row.setTopic("webhook-events");
        row.setMessageKey(testTenant.getTenantId() + "#0");
        row.setEventId(event.getEventId());
        row.setPayload(objectMapper.writeValueAsString(WebhookEventMessage.from(event, 1, null)));
        outboxRepository.saveAndFlush(row);

        Awaitility.await().atMost(15, SECONDS).untilAsserted(() -> {
            List<DeliveryAttempt> attempts = attemptRepository.findByEventEventId(event.getEventId());
            assertThat(attempts).hasSize(1);
            assertThat(attempts.getFirst().getStatus()).isEqualTo(DeliveryAttemptStatus.SUCCESS);
            assertThat(outboxRepository.findAll()).isEmpty();
        });
    }
}
