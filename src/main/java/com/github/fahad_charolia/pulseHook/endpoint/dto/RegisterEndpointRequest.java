package com.github.fahad_charolia.pulseHook.endpoint.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.fahad_charolia.pulseHook.retry.dto.BackoffStrategy;
import jakarta.validation.constraints.*;
import lombok.Getter;

import java.util.List;

@Getter
public class RegisterEndpointRequest {

    @NotBlank(message = "URL is required")
    @Pattern(regexp = "^(http|https)://.*$", message = "URL must start with http:// or https://")
    @Schema(description = "Where deliveries are sent. Must start with http:// or https://", example = "https://example.com/hooks")
    private String url;

    @NotEmpty(message = "At least one event type is required")
    @Schema(description = "Event types this endpoint receives", example = "[\"payment.succeeded\"]")
    private List<@NotBlank(message = "Event type cannot be empty") String> eventTypes;

    // Optional: tenant can override the default retry policy
    @Schema(description = "Optional. Defaults to 5 attempts with exponential backoff.")
    private RetryPolicyDto retryPolicy;

    public static class RetryPolicyDto {

        @JsonProperty("max_attempts")
        @Min(value = 1, message = "Maximum attempts must be at least 1")
        @Max(value = 10, message = "Maximum attempts cannot exceed 10")
        @Schema(description = "Total delivery attempts before the event is dead-lettered", defaultValue = "5", minimum = "1", maximum = "10")
    private int maxAttempts = 5;

        @NotNull(message = "Backoff strategy is required")
        @JsonProperty("backoff")
        @Schema(description = "How the wait between attempts grows (jitter is always added)", defaultValue = "EXPONENTIAL")
    private BackoffStrategy backoff = BackoffStrategy.EXPONENTIAL;
    }
}
