package com.github.fahad_charolia.pulseHook.delivery.dto;

import io.swagger.v3.oas.annotations.media.Schema;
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
    @Schema(description = "Outcome of this attempt", allowableValues = {"SUCCESS", "FAILED", "TIMEOUT"})
    private String status;

    @JsonProperty("http_status_code")
    @Schema(description = "HTTP status returned by the receiver; absent when no response was received (for example a timeout)")
    private Integer httpStatusCode;

     @JsonProperty("request_headers")
     private Map<String, String> requestHeaders;

    @JsonProperty("response_body")
    private String responseBody;

    @JsonProperty("response_time_ms")
    @Schema(description = "Time the receiver took to answer, in milliseconds")
    private Integer responseTimeMs;

    @JsonProperty("next_retry_at")
    @Schema(description = "When the next retry is scheduled; absent for a successful or final attempt")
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
