package com.github.fahad_charolia.pulseHook.delivery;

import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.delivery.dto.DeliveryResult;
import com.github.fahad_charolia.pulseHook.delivery.service.HmacSigningService;
import com.github.fahad_charolia.pulseHook.delivery.service.WebhookDeliveryService;
import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import com.github.fahad_charolia.pulseHook.security.SigningSecretGenerator;
import com.github.fahad_charolia.pulseHook.security.ssrf.EndpointUrlValidator;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WebhookDeliveryServiceTest {

    private RestTemplate restTemplate;
    private PulseHookProperties props;
    private WebhookDeliveryService service;
    private WebhookEndpoint endpoint;
    private WebhookEventMessage message;
    private final CircuitBreaker breaker = CircuitBreaker.ofDefaults("t");

    @BeforeEach
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        props = new PulseHookProperties();
        props.getSsrf().setEnabled(false);
        service = build();

        endpoint = new WebhookEndpoint();
        endpoint.setEndpointId("ep_1");
        endpoint.setUrl("https://customer.example.com/hook");
        endpoint.setSigningSecret(new SigningSecretGenerator().generateSigningSecret());

        message = WebhookEventMessage.builder().eventId("evt_1").tenantId("ten_1").eventType("payment.succeeded")
                .payload(JsonMapper.builder().build().readTree("{\"amount\":10}")).attemptNumber(1).build();
    }

    private WebhookDeliveryService build() {
        return new WebhookDeliveryService(JsonMapper.builder().build(), new HmacSigningService(), restTemplate,
                new EndpointUrlValidator(props, host -> null), props);
    }

    private void respondWith(Object answerOrException) {
        if (answerOrException instanceof Throwable t) {
            when(restTemplate.postForEntity(anyString(), any(), eq(String.class))).thenThrow((RuntimeException) t);
        } else {
            when(restTemplate.postForEntity(anyString(), any(), eq(String.class))).thenReturn((ResponseEntity<String>) answerOrException);
        }
    }

    private static HttpClientErrorException clientError(HttpStatus status) {
        return HttpClientErrorException.create(status, status.getReasonPhrase(), new HttpHeaders(), "body".getBytes(), null);
    }

    @Test
    void http200_isSuccess_andRequestCarriesSignatureHeaders() {
        respondWith(ResponseEntity.ok("fine"));

        DeliveryResult result = service.deliver(message, endpoint, breaker);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getHttpStatusCode()).isEqualTo(200);
        assertThat(result.getResponseBody()).isEqualTo("fine");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<String>> sent = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(eq("https://customer.example.com/hook"), sent.capture(), eq(String.class));
        HttpHeaders headers = sent.getValue().getHeaders();
        assertThat(headers.getFirst("X-PulseHook-Event-Id")).isEqualTo("evt_1");
        assertThat(headers.getFirst("X-PulseHook-Event-Type")).isEqualTo("payment.succeeded");
        assertThat(headers.getFirst("X-PulseHook-Signature")).startsWith("t=" + headers.getFirst("X-PulseHook-Timestamp") + ",v1=");
        assertThat(sent.getValue().getBody()).isEqualTo("{\"amount\":10}");
    }

    @Test
    void http5xx_isTransient() {
        respondWith(HttpServerErrorException.create(HttpStatus.SERVICE_UNAVAILABLE, "x", new HttpHeaders(), new byte[0], null));
        DeliveryResult result = service.deliver(message, endpoint, breaker);
        assertThat(result.isRetryable()).isTrue();
        assertThat(result.isPermanentFailure()).isFalse();
        assertThat(result.getHttpStatusCode()).isEqualTo(503);
    }

    @Test
    void tryAgainLater4xx_areTransient_notDeadLettered() {
        for (HttpStatus status : List.of(HttpStatus.REQUEST_TIMEOUT, HttpStatus.TOO_EARLY, HttpStatus.TOO_MANY_REQUESTS)) {
            respondWith(clientError(status));
            DeliveryResult result = service.deliver(message, endpoint, CircuitBreaker.ofDefaults("t" + status.value()));
            assertThat(result.isRetryable()).as(status.toString()).isTrue();
        }
    }

    @Test
    void otherClientErrors_arePermanent() {
        for (HttpStatus status : List.of(HttpStatus.BAD_REQUEST, HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND, HttpStatus.GONE)) {
            respondWith(clientError(status));
            DeliveryResult result = service.deliver(message, endpoint, CircuitBreaker.ofDefaults("t" + status.value()));
            assertThat(result.isPermanentFailure()).as(status.toString()).isTrue();
            assertThat(result.getHttpStatusCode()).isEqualTo(status.value());
        }
    }

    @Test
    void redirectResponse_isNotFollowed_andIsPermanent() {
        respondWith(ResponseEntity.status(HttpStatus.FOUND).header("Location", "http://169.254.169.254/").build());
        assertThat(service.deliver(message, endpoint, breaker).isPermanentFailure()).isTrue();
    }

    @Test
    void readTimeout_isRecordedAsTimeout_andRetryable() {
        respondWith(new ResourceAccessException("I/O error: Read timed out", new IOException("timeout")));
        DeliveryResult result = service.deliver(message, endpoint, breaker);
        assertThat(result.getOutcome()).isEqualTo(DeliveryResult.Outcome.TIMEOUT);
        assertThat(result.isRetryable()).isTrue();
    }

    @Test
    void unknownHost_isPermanent() {
        respondWith(new ResourceAccessException("I/O error: UnknownHostException nope.example", new IOException()));
        assertThat(service.deliver(message, endpoint, breaker).isPermanentFailure()).isTrue();
    }

    @Test
    void responseBody_isTruncatedToConfiguredLimit() {
        props.getDelivery().setMaxResponseBodyChars(5);
        service = build();
        respondWith(ResponseEntity.ok("0123456789"));
        assertThat(service.deliver(message, endpoint, breaker).getResponseBody()).isEqualTo("01234");
    }

    @Test
    void urlPointingAtInternalAddress_isBlocked_andNoRequestIsMade() {
        props.getSsrf().setEnabled(true);
        service = build();
        endpoint.setUrl("http://169.254.169.254/latest/meta-data");

        DeliveryResult result = service.deliver(message, endpoint, breaker);

        assertThat(result.isPermanentFailure()).isTrue();
        assertThat(result.getFailureReason()).contains("Blocked by URL policy");
        verifyNoInteractions(restTemplate);
    }
}
