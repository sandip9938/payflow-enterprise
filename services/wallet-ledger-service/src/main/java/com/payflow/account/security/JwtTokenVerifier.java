package com.payflow.account.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * Cryptographically verifies HS256 JWT access tokens issued by {@code identity-kyc-service}.
 * Validates signature, algorithm, issuer, timestamps, and required claims ({@code sub}, {@code jti},
 * {@code iat}, {@code exp}, {@code roles}).
 */
@Service
public class JwtTokenVerifier {

    static final String CLAIM_ROLES = "roles";
    private static final int MIN_SECRET_BYTES = 32;
    private static final String REQUIRED_ALGORITHM = Jwts.SIG.HS256.getId();

    private final SecretKey secretKey;
    private final Clock clock;
    private final JwtParser jwtParser;

    public JwtTokenVerifier(JwtProperties properties, Clock clock) {
        Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.secretKey = decodeSecretKey(properties.secret());
        this.jwtParser = Jwts.parser()
                .verifyWith(this.secretKey)
                .requireIssuer(properties.issuer())
                .clock(() -> Date.from(this.clock.instant()))
                .build();
    }

    /**
     * Validates signature, algorithm, issuer, timestamps, and required claims of an access token.
     *
     * @throws InvalidJwtException if the token is missing, malformed, expired, tampered with, or has invalid claims
     */
    public JwtPrincipal parseAndValidate(String token) {
        if (token == null || token.isBlank()) {
            throw InvalidJwtException.invalid("Authentication token is missing or blank.");
        }

        Jws<Claims> jws;
        try {
            jws = jwtParser.parseSignedClaims(token);
        } catch (ExpiredJwtException ex) {
            throw InvalidJwtException.expired(ex);
        } catch (JwtException | IllegalArgumentException ex) {
            throw InvalidJwtException.invalid("Authentication token is invalid.", ex);
        }

        if (!REQUIRED_ALGORITHM.equals(jws.getHeader().getAlgorithm())) {
            throw InvalidJwtException.invalid("Authentication token uses an unsupported signing algorithm.");
        }

        Claims claims = jws.getPayload();
        UUID userId = parseUserId(claims.getSubject());
        String tokenId = parseTokenId(claims.getId());
        Instant issuedAt = requireInstant(claims.getIssuedAt(), "iat");
        Instant expiresAt = requireInstant(claims.getExpiration(), "exp");
        if (!expiresAt.isAfter(issuedAt)) {
            throw InvalidJwtException.invalid("Authentication token has an invalid validity window.");
        }
        Set<RoleName> roles = parseRoles(claims.get(CLAIM_ROLES));

        return new JwtPrincipal(userId, roles, tokenId, issuedAt, expiresAt);
    }

    private static SecretKey decodeSecretKey(String base64Secret) {
        if (base64Secret == null || base64Secret.isBlank()) {
            throw new IllegalArgumentException("JWT secret must not be blank");
        }
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(base64Secret);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("JWT secret must be valid Base64", ex);
        }
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException(
                    "JWT secret must decode to at least " + MIN_SECRET_BYTES + " bytes (256 bits)");
        }
        return Keys.hmacShaKeyFor(keyBytes);
    }

    private static UUID parseUserId(String subject) {
        if (subject == null || subject.isBlank()) {
            throw InvalidJwtException.invalid("Authentication token is missing a valid subject.");
        }
        try {
            return UUID.fromString(subject);
        } catch (IllegalArgumentException ex) {
            throw InvalidJwtException.invalid("Authentication token is missing a valid subject.", ex);
        }
    }

    private static String parseTokenId(String tokenId) {
        if (tokenId == null || tokenId.isBlank()) {
            throw InvalidJwtException.invalid("Authentication token is missing a token identifier.");
        }
        return tokenId;
    }

    private static Instant requireInstant(Date date, String claimName) {
        if (date == null) {
            throw InvalidJwtException.invalid("Authentication token is missing required claim '" + claimName + "'.");
        }
        return date.toInstant();
    }

    private static Set<RoleName> parseRoles(Object rawRoles) {
        if (!(rawRoles instanceof Collection<?> roleCollection)) {
            throw InvalidJwtException.invalid("Authentication token is missing a valid roles claim.");
        }
        Set<RoleName> roles = new LinkedHashSet<>();
        for (Object item : roleCollection) {
            if (!(item instanceof String roleName)) {
                throw InvalidJwtException.invalid("Authentication token contains an invalid role claim.");
            }
            try {
                roles.add(RoleName.valueOf(roleName));
            } catch (IllegalArgumentException ex) {
                throw InvalidJwtException.invalid("Authentication token contains an unrecognized role.", ex);
            }
        }
        return Collections.unmodifiableSet(roles);
    }
}
