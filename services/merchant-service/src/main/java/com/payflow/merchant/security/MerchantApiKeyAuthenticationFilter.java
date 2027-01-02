package com.payflow.merchant.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.PayFlowException;
import com.payflow.merchant.service.MerchantApiKeyService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates server-to-server merchant requests presenting the {@code X-API-Key} header
 * against SHA-256 hashed keys persisted in {@code merchant_api_keys}.
 */
public class MerchantApiKeyAuthenticationFilter extends OncePerRequestFilter {

    public static final String API_KEY_HEADER = "X-API-Key";
    public static final String MERCHANT_API_KEY_AUTHORITY = "ROLE_MERCHANT_API_KEY";

    private final MerchantApiKeyService apiKeyService;
    private final ProblemDetailResponseWriter writer;

    public MerchantApiKeyAuthenticationFilter(
            MerchantApiKeyService apiKeyService,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.apiKeyService = Objects.requireNonNull(apiKeyService, "apiKeyService must not be null");
        this.writer = new ProblemDetailResponseWriter(objectMapper, clock);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        return "/internal".equals(path) || path.startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String rawApiKey = request.getHeader(API_KEY_HEADER);
        if (rawApiKey == null) {
            filterChain.doFilter(request, response);
            return;
        }
        try {
            MerchantApiKeyPrincipal principal = apiKeyService.authenticate(rawApiKey);
            var auth = new UsernamePasswordAuthenticationToken(
                    principal,
                    null,
                    List.of(new SimpleGrantedAuthority(MERCHANT_API_KEY_AUTHORITY))
            );
            auth.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(auth);
            filterChain.doFilter(request, response);
        } catch (PayFlowException ex) {
            SecurityContextHolder.clearContext();
            writer.write(request, response, HttpStatus.UNAUTHORIZED, ex.getTitle(), ex.getMessage(), ex.getErrorCode());
        }
    }
}
