package com.payflow.identity.security;

import com.payflow.identity.domain.RoleName;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * Signs and cryptographically verifies short-lived HS256 JWT access tokens.
 * Tokens contain {@code sub} (user UUID), {@code roles}, {@code jti}, {@code iss}, {@code iat}, and {@code exp}.
 */
@Service
public class JwtTokenService {

    static final String CLAIM_ROLES = "roles";
    private static final int MIN_SECRET_BYTES = 32;
    private static final String REQUIRED_ALGORITHM = Jwts.SIG.HS256.getId();

    private final SecretKey secretKey;
    private final String issuer;
    private final Duration accessTokenTtl;
    private final Clock clock;
    private final JwtParser jwtParser;

    public JwtTokenService(JwtProperties properties, Clock clock) {
        Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.secretKey = decodeSecretKey(properties.secret());
        this.issuer = properties.issuer();
        this.accessTokenTtl = properties.accessTokenTtl();
        this.jwtParser = Jwts.parser()
                .verifyWith(this.secretKey)
                .requireIssuer(this.issuer)
                .clock(() -> Date.from(this.clock.instant()))
                .build();
    }

    /**
     * Generates a signed HS256 access token for the given user identifier and roles.
     */
    public String generateAccessToken(UUID userId, Collection<RoleName> roles) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(roles, "roles must not be null");

        List<String> roleNames = roles.stream()
                .map(role -> Objects.requireNonNull(role, "role must not be null").name())
                .distinct()
                .sorted()
                .toList();

        Instant now = clock.instant();
        Instant expiresAt = now.plus(accessTokenTtl);

        return Jwts.builder()
                .issuer(issuer)
                .subject(userId.toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .claim(CLAIM_ROLES, roleNames)
                .signWith(secretKey, Jwts.SIG.HS256)
                .compact();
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
