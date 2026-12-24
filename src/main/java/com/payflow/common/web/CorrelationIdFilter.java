package com.payflow.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Ensures every HTTP request carries a safe correlation identifier in SLF4J MDC
 * and echoes it in the {@value #CORRELATION_ID_HEADER} response header.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String CORRELATION_ID_HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    private static final int MAX_LENGTH = 64;
    private static final Pattern VALID_CORRELATION_ID =
            Pattern.compile("^[A-Za-z0-9._-]{1," + MAX_LENGTH + "}$");

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String correlationId = resolveCorrelationId(request, response);
        MDC.put(MDC_KEY, correlationId);
        response.setHeader(CORRELATION_ID_HEADER, correlationId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    private static String resolveCorrelationId(HttpServletRequest request, HttpServletResponse response) {
        String existing = sanitize(response.getHeader(CORRELATION_ID_HEADER));
        if (existing != null) {
            return existing;
        }
        String incoming = sanitize(request.getHeader(CORRELATION_ID_HEADER));
        if (incoming != null) {
            return incoming;
        }
        return UUID.randomUUID().toString();
    }

    private static String sanitize(String candidate) {
        if (candidate == null) {
            return null;
        }
        String trimmed = candidate.trim();
        if (VALID_CORRELATION_ID.matcher(trimmed).matches()) {
            return trimmed;
        }
        return null;
    }
}
