package com.payflow.merchant.security;

import com.payflow.common.exception.PayFlowException;
import org.springframework.http.HttpStatus;

public class InvalidJwtException extends PayFlowException {

    public InvalidJwtException(String errorCode, String detail) {
        super(HttpStatus.UNAUTHORIZED, errorCode, "Unauthorized", detail);
    }

    public InvalidJwtException(String errorCode, String detail, Throwable cause) {
        super(HttpStatus.UNAUTHORIZED, errorCode, "Unauthorized", detail, cause);
    }
}
