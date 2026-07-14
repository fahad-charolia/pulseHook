package com.github.fahad_charolia.pulseHook.delivery.dto;

import com.github.fahad_charolia.pulseHook.delivery.domain.enums.DeliveryAttemptStatus;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class DeliveryResult {

    public enum Outcome {
        SUCCESS,
        TRANSIENT_FAILURE,
        PERMANENT_FAILURE,
        TIMEOUT
    }

    private final Outcome outcome;
    private final Integer httpStatusCode;   // null for timeouts / DNS failures
    private final String requestHeaders;
    private final String responseBody;      // truncated to 4096 chars
    private final Integer responseTimeMs;   // null for fast circuit-open fails
    private final String failureReason;     // human-readable, for logs

    public static DeliveryResult success(int httpStatusCode, String requestHeaders, String responseBody, int responseTimeMs) {
        return DeliveryResult.builder()
                .outcome(Outcome.SUCCESS)
                .httpStatusCode(httpStatusCode)
                .requestHeaders(requestHeaders)
                .responseBody(responseBody)
                .responseTimeMs(responseTimeMs)
                .failureReason(null)
                .build();
    }

    public static DeliveryResult transientFailure(int httpStatusCode, String requestHeaders, String responseBody, int responseTimeMs) {
        return DeliveryResult.builder()
                .outcome(Outcome.TRANSIENT_FAILURE)
                .httpStatusCode(httpStatusCode)
                .requestHeaders(requestHeaders)
                .responseBody(responseBody)
                .responseTimeMs(responseTimeMs)
                .failureReason("HTTP "+httpStatusCode)
                .build();
    }

    public static DeliveryResult permanentFailure(Integer httpStatusCode, String requestHeaders, String failureReason) {
        return DeliveryResult.builder()
                .outcome(Outcome.PERMANENT_FAILURE)
                .httpStatusCode(httpStatusCode)
                .requestHeaders(requestHeaders)
                .responseBody(null)
                .responseTimeMs(null)
                .failureReason(failureReason)
                .build();
    }
    public static DeliveryResult timeout(String requestHeaders, int responseTimeMs) {
        return DeliveryResult.builder()
                .outcome(Outcome.TIMEOUT)
                .httpStatusCode(null)
                .requestHeaders(requestHeaders)
                .responseBody(null)
                .responseTimeMs(responseTimeMs)
                .failureReason("Timeout")
                .build();
    }

    public boolean isSuccess() {
        return outcome == Outcome.SUCCESS;
    }

    public boolean isPermanentFailure() {
        return outcome == Outcome.PERMANENT_FAILURE;
    }

    public boolean isRetryable() {
        return outcome == Outcome.TRANSIENT_FAILURE || outcome == Outcome.TIMEOUT;
    }

    // Maps to the delivery_attempts.status column value
    public DeliveryAttemptStatus toAttemptStatus() {
        return switch (outcome) {
            case SUCCESS -> DeliveryAttemptStatus.SUCCESS;
            case TIMEOUT -> DeliveryAttemptStatus.TIMEOUT;
            default -> DeliveryAttemptStatus.FAILED;
        };
    }
}
