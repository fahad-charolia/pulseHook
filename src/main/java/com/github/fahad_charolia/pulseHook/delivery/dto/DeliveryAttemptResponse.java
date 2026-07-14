package com.github.fahad_charolia.pulseHook.delivery.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.delivery.domain.DeliveryAttempt;
import lombok.Builder;
import lombok.Getter;

import java.time.OffsetDateTime;
import java.util.Map;

@Getter
@Builder
public class DeliveryAttemptResponse {

    @JsonProperty("attempt_id")
    private String attemptId;

    @JsonProperty("endpoint_id")
    private String endpointId;

    @JsonProperty("attempt_number")
    private int attemptNumber;

    @JsonProperty("status")
    private String status;

    @JsonProperty("http_status_code")
    private Integer httpStatusCode;

     @JsonProperty("request_headers")
     private Map<String, String> requestHeaders;

    @JsonProperty("response_body")
    private String responseBody;

    @JsonProperty("response_time_ms")
    private Integer responseTimeMs;

    @JsonProperty("next_retry_at")
    private OffsetDateTime nextRetryAt;

    @JsonProperty("attempted_at")
    private OffsetDateTime attemptedAt;

    public static DeliveryAttemptResponse from(DeliveryAttempt attempt) {
        return DeliveryAttemptResponse.builder()
                .attemptId(attempt.getAttemptId())
                .endpointId(attempt.getEndpoint().getEndpointId())
                .attemptNumber(attempt.getAttemptNumber())
                .status(attempt.getStatus().toString())
                .httpStatusCode(attempt.getHttpStatusCode())
                .responseBody(attempt.getResponseBody())
                .responseTimeMs(attempt.getResponseTimeMs())
                .nextRetryAt(attempt.getNextRetryAt())
                .attemptedAt(attempt.getAttemptedAt())
                .build();
    }

}
