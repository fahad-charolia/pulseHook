package com.github.fahad_charolia.pulseHook.common.exception;

import com.github.fahad_charolia.pulseHook.ratelimit.RateLimitStatus;
import lombok.Getter;

@Getter
public class RateLimitExceededException extends RuntimeException {
    private final RateLimitStatus status;

    public RateLimitExceededException(String message,  RateLimitStatus status) {
        super(message);
        this.status = status;
    }

}
