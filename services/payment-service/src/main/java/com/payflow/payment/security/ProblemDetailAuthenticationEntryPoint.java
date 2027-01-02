package com.payflow.payment.security;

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

@Component
public class ProblemDetailAuthenticationEntryPoint implements AuthenticationEntryPoint {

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
        String errorCode = "UNAUTHORIZED";
        String detail = "Authentication is required to access this resource.";
        String challenge = BEARER_CHALLENGE;

        Object authError = request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE);
        if (authError instanceof InvalidJwtException jwtException) {
            errorCode = jwtException.getErrorCode();
            detail = jwtException.getMessage();
            challenge = INVALID_TOKEN_CHALLENGE;
        }
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, challenge);
        writer.write(request, response, HttpStatus.UNAUTHORIZED, "Unauthorized", detail, errorCode);
    }
}
