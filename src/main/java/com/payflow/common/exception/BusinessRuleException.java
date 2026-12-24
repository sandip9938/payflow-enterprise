package com.payflow.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a syntactically valid request violates a domain business rule ({@code 422 Unprocessable Entity}).
 */
public class BusinessRuleException extends PayFlowException {

    public static final String DEFAULT_ERROR_CODE = "BUSINESS_RULE_VIOLATION";
    public static final String DEFAULT_TITLE = "Business Rule Violation";

    public BusinessRuleException(String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, DEFAULT_ERROR_CODE, DEFAULT_TITLE, message);
    }

    public BusinessRuleException(String errorCode, String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, errorCode, DEFAULT_TITLE, message);
    }

    public BusinessRuleException(String errorCode, String title, String message) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, errorCode, title, message);
    }
}
