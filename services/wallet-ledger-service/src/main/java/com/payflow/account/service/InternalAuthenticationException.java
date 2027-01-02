package com.payflow.account.service;

import com.payflow.common.exception.PayFlowException;
import org.springframework.http.HttpStatus;

/**
 * Raised when an internal service-to-service request fails shared-token authentication.
 */
public class InternalAuthenticationException extends PayFlowException {

    public static final String ERROR_CODE = "INTERNAL_UNAUTHORIZED";

    public InternalAuthenticationException() {
        super(
                HttpStatus.UNAUTHORIZED,
                ERROR_CODE,
                "Unauthorized",
                "Valid internal service authentication is required."
        );
    }
}
