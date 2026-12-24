package com.payflow.identity.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

/**
 * Returns RFC 7807 {@code 401 Unauthorized} responses for missing, expired, or invalid bearer tokens.
 */
@Component
public class ProblemDetailAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private static final String DEFAULT_ERROR_CODE = "UNAUTHORIZED";
    private static final String DEFAULT_DETAIL = "Authentication is required to access this resource.";
    private static final String BEARER_CHALLENGE = "Bearer realm=\"payflow\"";
    private static final String INVALID_TOKEN_CHALLENGE = "Bearer realm=\"payflow\", error=\"invalid_token\"";

    private final ProblemDetailResponseWriter writer;

    public ProblemDetailAuthenticationEntryPoint(ObjectMapper objectMapper, Clock clock) {
        this.writer = new ProblemDetailResponseWriter(objectMapper, clock);
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException
    ) throws IOException {
        String errorCode = DEFAULT_ERROR_CODE;
        String detail = DEFAULT_DETAIL;
        String challenge = BEARER_CHALLENGE;

        Object authError = request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE);
        if (authError instanceof InvalidJwtException jwtException) {
            errorCode = jwtException.getErrorCode();
            detail = jwtException.getMessage();
            challenge = INVALID_TOKEN_CHALLENGE;
        } else if (authException instanceof InvalidJwtException jwtException) {
            errorCode = jwtException.getErrorCode();
            detail = jwtException.getMessage();
            challenge = INVALID_TOKEN_CHALLENGE;
        }

        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, challenge);
        writer.write(request, response, HttpStatus.UNAUTHORIZED, "Unauthorized", detail, errorCode);
    }
}
