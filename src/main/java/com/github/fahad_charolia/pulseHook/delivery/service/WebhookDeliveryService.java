package com.github.fahad_charolia.pulseHook.delivery.service;

import com.github.fahad_charolia.pulseHook.endpoint.domain.WebhookEndpoint;
import com.github.fahad_charolia.pulseHook.delivery.dto.DeliveryResult;
import com.github.fahad_charolia.pulseHook.messaging.WebhookEventMessage;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import com.github.fahad_charolia.pulseHook.config.PulseHookProperties;
import com.github.fahad_charolia.pulseHook.security.ssrf.EndpointUrlValidator;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

@Service
@RequiredArgsConstructor
@Slf4j
public class WebhookDeliveryService {

    private final ObjectMapper objectMapper;
    private final HmacSigningService hmacSigningService;
    private final RestTemplate restTemplate;
    private final EndpointUrlValidator urlValidator;
    private final PulseHookProperties properties;

    public DeliveryResult deliver(WebhookEventMessage eventMessage, WebhookEndpoint endpoint, CircuitBreaker circuitBreaker) {
        // Re-check at delivery time: DNS may have changed since registration (SSRF guard).
        java.util.Optional<String> urlProblem = urlValidator.problemWith(endpoint.getUrl());
        if (urlProblem.isPresent()) {
            log.warn("Blocked delivery to endpoint={} url={}: {}", endpoint.getEndpointId(), endpoint.getUrl(), urlProblem.get());
            return DeliveryResult.permanentFailure(null, null, "Blocked by URL policy: " + urlProblem.get());
        }

        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        String body;
        try{
            body = objectMapper.writeValueAsString(eventMessage.getPayload());
        } catch (JacksonException e) {
            log.error("Failed to serialize payload for event {}: {}", eventMessage.getEventId(), e.getMessage());
            return DeliveryResult.permanentFailure(null,null,"Failed to serialize payload");
        }

        String signatureHeader = hmacSigningService.buildSignatureHeader(endpoint.getSigningSecret(), body, timestamp);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-PulseHook-Event-Id",  eventMessage.getEventId());
        headers.set("X-PulseHook-Event-Type", eventMessage.getEventType());
        headers.set("X-PulseHook-Signature", signatureHeader);
        headers.set("X-PulseHook-Timestamp", timestamp);

        String requestHeaders = objectMapper.writeValueAsString(headers.toSingleValueMap());

        long startTimeInMs  = System.currentTimeMillis();

        try {
            ResponseEntity<String> response = circuitBreaker.executeSupplier(() -> restTemplate.postForEntity(
                    endpoint.getUrl(),
                    new HttpEntity<>(body, headers),
                    String.class
            ));
            int latency = (int)(System.currentTimeMillis() - startTimeInMs);
            int statusCode = response.getStatusCode().value();

            if (statusCode >= 200 && statusCode < 300) {
                return DeliveryResult.success(statusCode, requestHeaders, truncate(response.getBody()), latency);
            }
            // Non-2xx but no exception thrown — treat as permanent failure
            return DeliveryResult.permanentFailure(statusCode, requestHeaders,"Non-2xx response: " + statusCode);

        } catch (HttpClientErrorException ex) {
            int latency = (int)(System.currentTimeMillis() - startTimeInMs);
            int code = ex.getStatusCode().value();
            // 408 Request Timeout, 425 Too Early and 429 Too Many Requests mean "try again later" —
            // dead-lettering them would drop events whenever a customer rate-limits us.
            if (code == 408 || code == 425 || code == 429) {
                return DeliveryResult.transientFailure(code, requestHeaders, truncate(ex.getResponseBodyAsString()), latency);
            }
            // Other 4xx: bad URL, 401, 403, 404 — permanent, don't retry
            return DeliveryResult.permanentFailure(ex.getStatusCode().value(), requestHeaders, truncate(ex.getResponseBodyAsString()));
        } catch (HttpServerErrorException ex) {
            // 5xx: server error — transient, retry with backoff
            int latency = (int)(System.currentTimeMillis() - startTimeInMs);
            return DeliveryResult.transientFailure(ex.getStatusCode().value(), requestHeaders, truncate(ex.getResponseBodyAsString()), latency);
        } catch (ResourceAccessException ex) {
            // Timeout or connection refused — transient, retry
            int latency = (int)(System.currentTimeMillis() - startTimeInMs);
            if (ex.getMessage() != null && (ex.getMessage().contains("UnknownHost") || ex.getMessage().contains("SSLHandshakeException"))) {
                // DNS failure or SSL error — permanent failure
                return DeliveryResult.permanentFailure(null, requestHeaders, ex.getMessage());
            }
            return DeliveryResult.timeout(requestHeaders, latency);
        }
    }

    private String truncate(String s) {
        if (s == null) return null;
        int max = properties.getDelivery().getMaxResponseBodyChars();
        return s.length() > max ? s.substring(0, max) : s;
    }

}
