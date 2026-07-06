package com.github.fahad_charolia.pulseHook.exception;

import com.github.fahad_charolia.pulseHook.dto.PublishEventResponse;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    // Bean validation failures (@Valid on request DTO)
    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleValidation(MethodArgumentNotValidException ex) {
        List<String> details = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .toList();
        return new ErrorResponse("VALIDATION_ERROR", "Request validation failed", details);
    }

    // Rate limit exceeded
    @ExceptionHandler(RateLimitExceededException.class)
    @ResponseStatus(HttpStatus.TOO_MANY_REQUESTS)
    public ErrorResponse handleRateLimit(RateLimitExceededException ex) {
        return new ErrorResponse("RATE_LIMIT_EXCEEDED", ex.getMessage(), null);
    }

    // API-specific exceptions with custom error codes and HTTP status
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> handleApi(ApiException ex) {
        return ResponseEntity
                .status(ex.getHttpStatus())
                .body(new ErrorResponse(ex.getCode(), ex.getMessage(), null));
    }

    // Redis-down fallback: DB constraint caught the duplicate.
    // Return 200 (not an error) with the original event_id — same as the
    // normal idempotency path, just via a different detection mechanism.
    @ExceptionHandler(DuplicateEventException.class)
    @ResponseStatus(HttpStatus.OK)
    public PublishEventResponse handleDuplicateEvent(DuplicateEventException ex) {
        return PublishEventResponse.duplicate(ex.getWebhookEvent());
    }

    // Catch-all for unexpected server errors
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ErrorResponse handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return new ErrorResponse("INTERNAL_ERROR", "An unexpected error occurred", null);
    }

    @Data
    @AllArgsConstructor
    public static class ErrorResponse {
        private String error;
        private String message;
        private List<String> details; // field-level errors from @Valid
    }
}
