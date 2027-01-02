package com.payflow.merchant.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;

final class ProblemDetailResponseWriter {

    private static final String ERROR_TYPE_PREFIX = "https://api.payflow.dev/errors/";
    private static final String UNKNOWN_CORRELATION_ID = "unknown";

    private final ObjectMapper objectMapper;
    private final Clock clock;

    ProblemDetailResponseWriter(ObjectMapper objectMapper, Clock clock) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    void write(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            String title,
            String detail,
            String errorCode
    ) throws IOException {
        String correlationId = resolveCorrelationId(response);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(ERROR_TYPE_PREFIX + errorCode.toLowerCase(Locale.ROOT).replace('_', '-')));
        problem.setTitle(title);
        URI instance = safeUri(request.getRequestURI());
        if (instance != null) {
            problem.setInstance(instance);
        }
        problem.setProperty("errorCode", errorCode);
        problem.setProperty("correlationId", correlationId);
        problem.setProperty("timestamp", Instant.now(clock).toString());

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    private static URI safeUri(String requestUri) {
        if (requestUri == null || requestUri.isBlank()) {
            return null;
        }
        try {
            return URI.create(requestUri);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String resolveCorrelationId(HttpServletResponse response) {
        String mdc = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (mdc != null && !mdc.isBlank()) {
            return mdc;
        }
        String header = response.getHeader(CorrelationIdFilter.CORRELATION_ID_HEADER);
        return (header != null && !header.isBlank()) ? header : UNKNOWN_CORRELATION_ID;
    }
}
