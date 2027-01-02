package com.payflow.account.api;

import com.payflow.account.service.InternalServiceTokenVerifier;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Objects;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Authenticates internal service-to-service requests via {@code X-Internal-Service-Token}
 * before {@code @RequestBody} JSON deserialization and {@code @Valid} validation execute.
 */
public class InternalServiceAuthInterceptor implements HandlerInterceptor {

    private final InternalServiceTokenVerifier tokenVerifier;

    public InternalServiceAuthInterceptor(InternalServiceTokenVerifier tokenVerifier) {
        this.tokenVerifier = Objects.requireNonNull(tokenVerifier, "tokenVerifier must not be null");
    }

    @Override
    public boolean preHandle(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler
    ) {
        tokenVerifier.verify(request.getHeader(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER));
        return true;
    }
}
