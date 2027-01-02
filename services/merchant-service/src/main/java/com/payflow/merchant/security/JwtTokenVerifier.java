package com.payflow.merchant.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.Date;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(JwtProperties.class)
public class JwtTokenVerifier {

    private static final int MIN_KEY_BYTES = 32;
    private static final String ROLES_CLAIM = "roles";

    private final SecretKey signingKey;
    private final String issuer;
    private final Clock clock;

    public JwtTokenVerifier(JwtProperties properties, Clock clock) {
        Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.issuer = properties.issuer();
        byte[] keyBytes = decodeSecret(properties.secret());
        if (keyBytes.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException("payflow.security.jwt.secret must decode to at least 32 bytes");
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
    }

    public JwtPrincipal parseAndValidate(String token) {
        if (token == null || token.isBlank()) {
            throw new InvalidJwtException("INVALID_TOKEN", "Missing or blank bearer token.");
        }
        try {
            var jws = Jwts.parser()
                    .verifyWith(signingKey)
                    .requireIssuer(issuer)
                    .clock(() -> Date.from(Instant.now(clock)))
                    .build()
                    .parseSignedClaims(token);

            if (!"HS256".equals(jws.getHeader().getAlgorithm())) {
                throw new InvalidJwtException("INVALID_TOKEN", "Unsupported JWT algorithm.");
            }
            Claims claims = jws.getPayload();
            UUID userId = parseUserId(claims.getSubject());
            String tokenId = claims.getId();
            if (tokenId == null || tokenId.isBlank()) {
                throw new InvalidJwtException("INVALID_TOKEN", "JWT missing jti claim.");
            }
            Date issuedAt = claims.getIssuedAt();
            Date expiresAt = claims.getExpiration();
            if (issuedAt == null || expiresAt == null || !expiresAt.after(issuedAt)) {
                throw new InvalidJwtException("INVALID_TOKEN", "JWT has invalid timestamps.");
            }
            Set<RoleName> roles = parseRoles(claims.get(ROLES_CLAIM));
            return new JwtPrincipal(userId, roles, tokenId, expiresAt.toInstant());
        } catch (ExpiredJwtException ex) {
            throw new InvalidJwtException("TOKEN_EXPIRED", "Access token has expired.", ex);
        } catch (InvalidJwtException ex) {
            throw ex;
        } catch (JwtException | IllegalArgumentException ex) {
            throw new InvalidJwtException("INVALID_TOKEN", "Access token is invalid.", ex);
        }
    }

    private static UUID parseUserId(String subject) {
        if (subject == null || subject.isBlank()) {
            throw new InvalidJwtException("INVALID_TOKEN", "JWT missing sub claim.");
        }
        try {
            return UUID.fromString(subject);
        } catch (IllegalArgumentException ex) {
            throw new InvalidJwtException("INVALID_TOKEN", "JWT sub claim is not a valid UUID.", ex);
        }
    }

    private static Set<RoleName> parseRoles(Object rawRoles) {
        if (!(rawRoles instanceof Collection<?> collection) || collection.isEmpty()) {
            throw new InvalidJwtException("INVALID_TOKEN", "JWT missing valid roles claim.");
        }
        Set<RoleName> roles = EnumSet.noneOf(RoleName.class);
        for (Object item : collection) {
            if (!(item instanceof String roleStr)) {
                throw new InvalidJwtException("INVALID_TOKEN", "JWT roles claim contains non-string entry.");
            }
            try {
                roles.add(RoleName.valueOf(roleStr));
            } catch (IllegalArgumentException ex) {
                throw new InvalidJwtException("INVALID_TOKEN", "JWT contains unrecognized role.", ex);
            }
        }
        return Set.copyOf(roles);
    }

    private static byte[] decodeSecret(String secret) {
        try {
            return Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException ignored) {
            return secret.getBytes(StandardCharsets.UTF_8);
        }
    }
}
