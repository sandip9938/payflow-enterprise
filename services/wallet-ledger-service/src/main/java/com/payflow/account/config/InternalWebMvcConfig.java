package com.payflow.account.config;

import com.payflow.account.api.InternalServiceAuthInterceptor;
import com.payflow.account.service.InternalServiceTokenVerifier;
import java.util.Objects;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registers {@link InternalServiceAuthInterceptor} for all {@code /internal/**} routes so
 * unauthenticated callers are rejected with {@code 401} before payload parsing or validation.
 */
@Configuration
public class InternalWebMvcConfig implements WebMvcConfigurer {

    private final InternalServiceTokenVerifier tokenVerifier;

    public InternalWebMvcConfig(InternalServiceTokenVerifier tokenVerifier) {
        this.tokenVerifier = Objects.requireNonNull(tokenVerifier, "tokenVerifier must not be null");
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new InternalServiceAuthInterceptor(tokenVerifier))
                .addPathPatterns("/internal/**");
    }
}
