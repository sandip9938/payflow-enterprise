package com.payflow.common.exception;

import java.util.Objects;
import org.springframework.http.HttpStatus;

/**
 * Base runtime exception for PayFlow errors rendered as RFC 7807 {@code ProblemDetail}.
 */
public abstract class PayFlowException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;
    private final String title;

    protected PayFlowException(HttpStatus status, String errorCode, String title, String message) {
        this(status, errorCode, title, message, null);
    }

    protected PayFlowException(
            HttpStatus status,
            String errorCode,
            String title,
            String message,
            Throwable cause
    ) {
        super(Objects.requireNonNull(message, "message must not be null"), cause);
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
        this.title = Objects.requireNonNull(title, "title must not be null");
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getTitle() {
        return title;
    }
}
