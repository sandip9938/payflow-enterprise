package com.payflow.kyc.config;

import com.payflow.common.exception.PayFlowException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Protects all {@code /internal/**} endpoints on {@code identity-kyc-service} using constant-time
 * verification of {@code X-Internal-Service-Token}.
 */
@Configuration
public class InternalKycWebMvcConfig implements WebMvcConfigurer {

    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Service-Token";

    private final byte[] expectedTokenBytes;

    public InternalKycWebMvcConfig(
            @Value("${payflow.wallet-ledger.internal-service-token}") String token
    ) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("payflow.wallet-ledger.internal-service-token must not be blank");
        }
        this.expectedTokenBytes = token.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String provided = request.getHeader(INTERNAL_TOKEN_HEADER);
                if (provided == null || provided.isBlank()
                        || !MessageDigest.isEqual(expectedTokenBytes, provided.getBytes(StandardCharsets.UTF_8))) {
                    throw new PayFlowException(
                            HttpStatus.UNAUTHORIZED,
                            "INTERNAL_UNAUTHORIZED",
                            "Unauthorized",
                            "Missing or invalid internal service token."
                    ) {};
                }
                return true;
            }
        }).addPathPatterns("/internal/**");
    }
}
