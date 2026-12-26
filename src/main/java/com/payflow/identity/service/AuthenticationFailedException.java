package com.payflow.identity.service;

import com.payflow.common.exception.PayFlowException;
import org.springframework.http.HttpStatus;

/**
 * Thrown when credential verification or refresh token validation fails ({@code 401 Unauthorized}).
 * Messages must never expose raw credentials, tokens, or token hashes.
 */
public class AuthenticationFailedException extends PayFlowException {

    public static final String CODE_INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    public static final String CODE_ACCOUNT_SUSPENDED = "ACCOUNT_SUSPENDED";
    public static final String CODE_INVALID_REFRESH_TOKEN = "INVALID_REFRESH_TOKEN";
    public static final String CODE_REFRESH_TOKEN_REUSED = "REFRESH_TOKEN_REUSED";

    private AuthenticationFailedException(String errorCode, String title, String message) {
        super(HttpStatus.UNAUTHORIZED, errorCode, title, message);
    }

    public static AuthenticationFailedException invalidCredentials() {
        return new AuthenticationFailedException(
                CODE_INVALID_CREDENTIALS,
                "Invalid Credentials",
                "Invalid email or password."
        );
    }

    public static AuthenticationFailedException accountSuspended() {
        return new AuthenticationFailedException(
                CODE_ACCOUNT_SUSPENDED,
                "Account Suspended",
                "This account is suspended and cannot authenticate."
        );
    }

    public static AuthenticationFailedException invalidRefreshToken() {
        return new AuthenticationFailedException(
                CODE_INVALID_REFRESH_TOKEN,
                "Invalid Refresh Token",
                "Refresh token is invalid or expired."
        );
    }

    public static AuthenticationFailedException refreshTokenReused() {
        return new AuthenticationFailedException(
                CODE_REFRESH_TOKEN_REUSED,
                "Refresh Token Reused",
                "Refresh token reuse detected. All sessions in this token family have been revoked."
        );
    }
}
