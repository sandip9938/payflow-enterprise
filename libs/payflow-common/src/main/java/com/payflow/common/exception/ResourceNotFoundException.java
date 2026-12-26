package com.payflow.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a requested domain resource does not exist ({@code 404 Not Found}).
 */
public class ResourceNotFoundException extends PayFlowException {

    public static final String DEFAULT_ERROR_CODE = "RESOURCE_NOT_FOUND";
    public static final String DEFAULT_TITLE = "Resource Not Found";

    public ResourceNotFoundException(String message) {
        super(HttpStatus.NOT_FOUND, DEFAULT_ERROR_CODE, DEFAULT_TITLE, message);
    }

    public ResourceNotFoundException(String errorCode, String message) {
        super(HttpStatus.NOT_FOUND, errorCode, DEFAULT_TITLE, message);
    }

    public ResourceNotFoundException(String errorCode, String title, String message) {
        super(HttpStatus.NOT_FOUND, errorCode, title, message);
    }
}
