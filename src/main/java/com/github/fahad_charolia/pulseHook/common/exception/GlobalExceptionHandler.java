package com.github.fahad_charolia.pulseHook.common.exception;

import io.swagger.v3.oas.annotations.Hidden;
import com.github.fahad_charolia.pulseHook.event.dto.PublishEventResponse;
import com.github.fahad_charolia.pulseHook.ratelimit.RateLimitStatus;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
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
    public ResponseEntity<ErrorResponse> handleRateLimit(RateLimitExceededException ex) {
        RateLimitStatus status = ex.getStatus();
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(status.retryAfterSeconds()))
                .header("X-RateLimit-Limit", String.valueOf(status.limit()))
                .header("X-RateLimit-Remaining","0")
                .header("X-RateLimit-Reset", String.valueOf(status.resetEpochSeconds()))
                .body(new ErrorResponse("RATE_LIMIT_EXCEEDED", ex.getMessage(), null));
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
    // @Hidden: otherwise springdoc copies this 200 body onto every operation in the OpenAPI document.
    @Hidden
    @ExceptionHandler(DuplicateEventException.class)
    @ResponseStatus(HttpStatus.OK)
    public PublishEventResponse handleDuplicateEvent(DuplicateEventException ex) {
        return PublishEventResponse.duplicate(ex.getWebhookEvent());
    }

    @ExceptionHandler(CircuitBreakerOpenException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public ErrorResponse handleCircuitOpen(CircuitBreakerOpenException ex) {
        return new ErrorResponse("CIRCUIT_OPEN", ex.getMessage(), null);
    }

    // Client mistakes must be 4xx, not 500: they are not server failures and would pollute error metrics/alerts.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleUnreadableBody(HttpMessageNotReadableException ex) {
        return new ErrorResponse("MALFORMED_REQUEST", "Request body is missing or is not valid JSON", null);
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleBadParameter(Exception ex) {
        return new ErrorResponse("INVALID_PARAMETER", "A request parameter is missing or has the wrong type", null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ErrorResponse handleUnknownRoute(NoResourceFoundException ex) {
        return new ErrorResponse("NOT_FOUND", "No such endpoint", null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    @ResponseStatus(HttpStatus.METHOD_NOT_ALLOWED)
    public ErrorResponse handleWrongMethod(HttpRequestMethodNotSupportedException ex) {
        return new ErrorResponse("METHOD_NOT_ALLOWED", "HTTP method " + ex.getMethod() + " is not supported here", null);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    @ResponseStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
    public ErrorResponse handleWrongContentType(HttpMediaTypeNotSupportedException ex) {
        return new ErrorResponse("UNSUPPORTED_MEDIA_TYPE", "Content-Type must be application/json", null);
    }

    // Database / Redis unreachable: a temporary outage, not a bug. 503 tells clients and load balancers to retry later.
    @ExceptionHandler({DataAccessResourceFailureException.class, CannotCreateTransactionException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public ErrorResponse handleBackingServiceDown(Exception ex) {
        log.error("A backing service is unavailable: {}", ex.getMessage());
        return new ErrorResponse("SERVICE_UNAVAILABLE", "A required service is temporarily unavailable, please retry shortly", null);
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
