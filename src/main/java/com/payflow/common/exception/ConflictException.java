package com.payflow.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an operation conflicts with existing state ({@code 409 Conflict}).
 */
public class ConflictException extends PayFlowException {

    public static final String DEFAULT_ERROR_CODE = "CONFLICT";
    public static final String DEFAULT_TITLE = "Conflict";

    public ConflictException(String message) {
        super(HttpStatus.CONFLICT, DEFAULT_ERROR_CODE, DEFAULT_TITLE, message);
    }

    public ConflictException(String errorCode, String message) {
        super(HttpStatus.CONFLICT, errorCode, DEFAULT_TITLE, message);
    }

    public ConflictException(String errorCode, String title, String message) {
        super(HttpStatus.CONFLICT, errorCode, title, message);
    }
}
