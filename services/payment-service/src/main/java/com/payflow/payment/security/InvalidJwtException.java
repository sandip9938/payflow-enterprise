package com.payflow.payment.security;

import java.util.Objects;
import org.springframework.security.core.AuthenticationException;

public class InvalidJwtException extends AuthenticationException {

    public static final String CODE_INVALID_TOKEN = "INVALID_TOKEN";
    public static final String CODE_TOKEN_EXPIRED = "TOKEN_EXPIRED";

    private final String errorCode;

    public InvalidJwtException(String errorCode, String message) {
        super(Objects.requireNonNull(message, "message must not be null"));
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
    }

    public InvalidJwtException(String errorCode, String message, Throwable cause) {
        super(Objects.requireNonNull(message, "message must not be null"), cause);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
    }

    public String getErrorCode() {
        return errorCode;
    }

    public static InvalidJwtException expired(Throwable cause) {
        return new InvalidJwtException(CODE_TOKEN_EXPIRED, "Authentication token has expired.", cause);
    }

    public static InvalidJwtException invalid(String message) {
        return new InvalidJwtException(CODE_INVALID_TOKEN, message);
    }

    public static InvalidJwtException invalid(String message, Throwable cause) {
        return new InvalidJwtException(CODE_INVALID_TOKEN, message, cause);
    }
}
