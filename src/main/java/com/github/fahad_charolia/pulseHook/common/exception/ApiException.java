package com.github.fahad_charolia.pulseHook.common.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class ApiException extends RuntimeException {

    private final String code;       // machine-readable error code, e.g. "DUPLICATE_ENDPOINT"
    private final int httpStatus;    // numeric HTTP status to return

    public ApiException(String code, String message, int httpStatus) {
        super(message);
        this.code = code;
        this.httpStatus = httpStatus;
    }

    public ApiException(String code, String message, HttpStatus httpStatus) {
        this(code, message, httpStatus.value());
    }
}
