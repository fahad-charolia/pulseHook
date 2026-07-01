package com.github.fahad_charolia.pulseHook.exception;



public class RateLimitExceededException extends RuntimeException {
    public RateLimitExceededException(String message) {
        super(message);
    }
}
