package com.payflow.merchant.security;

import com.fasterxml.jackson.databind.ObjectMapper;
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
                "Forbidden",
                "You do not have permission to perform this operation.",
                "FORBIDDEN_OPERATION"
        );
    }
}
