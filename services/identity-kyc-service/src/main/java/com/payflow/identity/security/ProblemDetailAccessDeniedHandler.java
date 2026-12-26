package com.payflow.identity.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.ForbiddenOperationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

/**
 * Returns RFC 7807 {@code 403 Forbidden} responses when an authenticated caller lacks required authority.
 */
@Component
public class ProblemDetailAccessDeniedHandler implements AccessDeniedHandler {

    private static final String DEFAULT_DETAIL = "You do not have permission to access this resource.";

    private final ProblemDetailResponseWriter writer;

    public ProblemDetailAccessDeniedHandler(ObjectMapper objectMapper, Clock clock) {
        this.writer = new ProblemDetailResponseWriter(objectMapper, clock);
    }

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException accessDeniedException
    ) throws IOException {
        writer.write(
                request,
                response,
                HttpStatus.FORBIDDEN,
                ForbiddenOperationException.DEFAULT_TITLE,
                DEFAULT_DETAIL,
                ForbiddenOperationException.DEFAULT_ERROR_CODE
        );
    }
}
