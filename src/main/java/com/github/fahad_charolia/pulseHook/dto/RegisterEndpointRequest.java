package com.github.fahad_charolia.pulseHook.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.*;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class RegisterEndpointRequest {

    @NotBlank(message = "URL is required")
    @Pattern(regexp = "^(http|https)://.*$", message = "URL must start with http:// or https://")
    private String url;

    @NotEmpty(message = "At least one event type is required")
    private List<@NotBlank(message = "Event type cannot be empty") String> eventTypes;

    // Optional: tenant can override the default retry policy
    private RetryPolicyDto retryPolicy;

    public static class RetryPolicyDto {

        @JsonProperty("max_attempts")
        @Min(value = 1, message = "Maximum attempts must be at least 1")
        @Max(value = 10, message = "Maximum attempts cannot exceed 10")
        private int maxAttempts = 5;

        @NotNull(message = "Backoff strategy is required")
        @JsonProperty("backoff")
        private BackoffStrategy backoff = BackoffStrategy.exponential;
    }

    public enum BackoffStrategy {
        exponential,
        linear,
        fixed
    }
}
