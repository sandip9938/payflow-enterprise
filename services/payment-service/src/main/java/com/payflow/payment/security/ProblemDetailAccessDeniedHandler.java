package com.payflow.payment.security;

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

@Component
public class ProblemDetailAccessDeniedHandler implements AccessDeniedHandler {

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
                "You do not have permission to access this resource.",
                ForbiddenOperationException.DEFAULT_ERROR_CODE
        );
    }
}
