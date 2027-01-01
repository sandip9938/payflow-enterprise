package com.payflow.account.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Constant-time validator for the {@code X-Internal-Service-Token} header on internal endpoints.
 */
@Component
public class InternalServiceTokenVerifier {

    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Service-Token";

    private final byte[] expectedTokenBytes;

    public InternalServiceTokenVerifier(InternalSecurityProperties properties) {
        Objects.requireNonNull(properties, "properties must not be null");
        this.expectedTokenBytes = properties.serviceToken().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Throws {@link InternalAuthenticationException} if the supplied token is missing or does not match.
     */
    public void verify(String providedToken) {
        if (providedToken == null || providedToken.isBlank()) {
            throw new InternalAuthenticationException();
        }
        byte[] providedBytes = providedToken.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedTokenBytes, providedBytes)) {
            throw new InternalAuthenticationException();
        }
    }
}
