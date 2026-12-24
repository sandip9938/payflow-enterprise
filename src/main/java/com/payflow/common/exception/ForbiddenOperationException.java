package com.payflow.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an authenticated caller is not permitted to perform an operation ({@code 403 Forbidden}).
 */
public class ForbiddenOperationException extends PayFlowException {

    public static final String DEFAULT_ERROR_CODE = "FORBIDDEN_OPERATION";
    public static final String DEFAULT_TITLE = "Forbidden";

    public ForbiddenOperationException(String message) {
        super(HttpStatus.FORBIDDEN, DEFAULT_ERROR_CODE, DEFAULT_TITLE, message);
    }

    public ForbiddenOperationException(String errorCode, String message) {
        super(HttpStatus.FORBIDDEN, errorCode, DEFAULT_TITLE, message);
    }

    public ForbiddenOperationException(String errorCode, String title, String message) {
        super(HttpStatus.FORBIDDEN, errorCode, title, message);
    }
}
