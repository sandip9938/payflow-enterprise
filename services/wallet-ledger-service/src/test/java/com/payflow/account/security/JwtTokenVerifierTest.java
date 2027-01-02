package com.payflow.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;

class JwtTokenVerifierTest {

    private static final String TEST_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";
    private static final String OTHER_SECRET =
            "YW5vdGhlci10ZXN0LW9ubHktand0LXNlY3JldC1rZXktZm9yLXRhbXBlci0yNg==";
    private static final String ISSUER = "payflow-enterprise";
    private static final Instant NOW = Instant.parse("2027-01-02T05:30:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final JwtTokenVerifier verifier =
            new JwtTokenVerifier(new JwtProperties(TEST_SECRET, ISSUER), clock);

    @Test
    void parsesValidHs256AccessToken() {
        UUID userId = UUID.randomUUID();
        String token = signToken(TEST_SECRET, ISSUER, userId.toString(), NOW, NOW.plus(Duration.ofMinutes(15)),
                List.of("ROLE_USER", "ROLE_AUDITOR"));

        JwtPrincipal principal = verifier.parseAndValidate(token);

        assertThat(principal.userId()).isEqualTo(userId);
        assertThat(principal.roles()).isEqualTo(Set.of(RoleName.ROLE_USER, RoleName.ROLE_AUDITOR));
        assertThat(principal.issuedAt()).isEqualTo(NOW);
        assertThat(principal.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
    }

    @Test
    void rejectsExpiredWrongKeyWrongIssuerAndInvalidClaims() {
        String userId = UUID.randomUUID().toString();

        String expired = signToken(TEST_SECRET, ISSUER, userId, NOW.minus(Duration.ofMinutes(20)),
                NOW.minus(Duration.ofMinutes(5)), List.of("ROLE_USER"));
        assertThatThrownBy(() -> verifier.parseAndValidate(expired))
                .isInstanceOf(InvalidJwtException.class)
                .extracting("errorCode")
                .isEqualTo(InvalidJwtException.CODE_TOKEN_EXPIRED);

        String wrongKey = signToken(OTHER_SECRET, ISSUER, userId, NOW,
                NOW.plus(Duration.ofMinutes(15)), List.of("ROLE_USER"));
        assertThatThrownBy(() -> verifier.parseAndValidate(wrongKey))
                .isInstanceOf(InvalidJwtException.class)
                .extracting("errorCode")
                .isEqualTo(InvalidJwtException.CODE_INVALID_TOKEN);

        String wrongIssuer = signToken(TEST_SECRET, "other-issuer", userId, NOW,
                NOW.plus(Duration.ofMinutes(15)), List.of("ROLE_USER"));
        assertThatThrownBy(() -> verifier.parseAndValidate(wrongIssuer))
                .isInstanceOf(InvalidJwtException.class)
                .extracting("errorCode")
                .isEqualTo(InvalidJwtException.CODE_INVALID_TOKEN);

        String badSubject = signToken(TEST_SECRET, ISSUER, "not-a-uuid", NOW,
                NOW.plus(Duration.ofMinutes(15)), List.of("ROLE_USER"));
        assertThatThrownBy(() -> verifier.parseAndValidate(badSubject))
                .isInstanceOf(InvalidJwtException.class)
                .extracting("errorCode")
                .isEqualTo(InvalidJwtException.CODE_INVALID_TOKEN);

        String unknownRole = signToken(TEST_SECRET, ISSUER, userId, NOW,
                NOW.plus(Duration.ofMinutes(15)), List.of("ROLE_SUPERUSER"));
        assertThatThrownBy(() -> verifier.parseAndValidate(unknownRole))
                .isInstanceOf(InvalidJwtException.class)
                .extracting("errorCode")
                .isEqualTo(InvalidJwtException.CODE_INVALID_TOKEN);
    }

    @Test
    void rejectsUnsupportedAlgorithmMissingRequiredClaimsInvalidWindowRolesAndBlankTokens() {
        String userId = UUID.randomUUID().toString();
        Instant exp = NOW.plus(Duration.ofMinutes(15));

        // 48-byte key valid for both HS256 and HS384 so HS384 signing itself succeeds
        String hs384Secret = Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef0123456789abcdef".getBytes());
        JwtTokenVerifier hs384Verifier =
                new JwtTokenVerifier(new JwtProperties(hs384Secret, ISSUER), clock);
        SecretKey hs384Key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(hs384Secret));
        String hs384Token = Jwts.builder()
                .issuer(ISSUER)
                .subject(userId)
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(NOW))
                .expiration(Date.from(exp))
                .claim(JwtTokenVerifier.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(hs384Key, Jwts.SIG.HS384)
                .compact();
        assertInvalidToken(() -> hs384Verifier.parseAndValidate(hs384Token));

        SecretKey testKey = Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_SECRET));

        // Missing and blank jti
        String missingJti = Jwts.builder()
                .issuer(ISSUER)
                .subject(userId)
                .issuedAt(Date.from(NOW))
                .expiration(Date.from(exp))
                .claim(JwtTokenVerifier.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(testKey, Jwts.SIG.HS256)
                .compact();
        assertInvalidToken(() -> verifier.parseAndValidate(missingJti));

        String blankJti = Jwts.builder()
                .issuer(ISSUER)
                .subject(userId)
                .id("   ")
                .issuedAt(Date.from(NOW))
                .expiration(Date.from(exp))
                .claim(JwtTokenVerifier.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(testKey, Jwts.SIG.HS256)
                .compact();
        assertInvalidToken(() -> verifier.parseAndValidate(blankJti));

        // Missing iat
        String missingIat = Jwts.builder()
                .issuer(ISSUER)
                .subject(userId)
                .id(UUID.randomUUID().toString())
                .expiration(Date.from(exp))
                .claim(JwtTokenVerifier.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(testKey, Jwts.SIG.HS256)
                .compact();
        assertInvalidToken(() -> verifier.parseAndValidate(missingIat));

        // Missing exp
        String missingExp = Jwts.builder()
                .issuer(ISSUER)
                .subject(userId)
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(NOW))
                .claim(JwtTokenVerifier.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(testKey, Jwts.SIG.HS256)
                .compact();
        assertInvalidToken(() -> verifier.parseAndValidate(missingExp));

        // exp equal to iat and exp before iat
        String expEqualsIat = signToken(TEST_SECRET, ISSUER, userId, NOW, NOW, List.of("ROLE_USER"));
        assertInvalidToken(() -> verifier.parseAndValidate(expEqualsIat));

        Instant futureIat = NOW.plus(Duration.ofMinutes(10));
        String expBeforeIat = signToken(TEST_SECRET, ISSUER, userId,
                futureIat, futureIat.minus(Duration.ofSeconds(1)), List.of("ROLE_USER"));
        assertInvalidToken(() -> verifier.parseAndValidate(expBeforeIat));

        // Missing roles claim and non-collection roles claim
        String missingRoles = Jwts.builder()
                .issuer(ISSUER)
                .subject(userId)
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(NOW))
                .expiration(Date.from(exp))
                .signWith(testKey, Jwts.SIG.HS256)
                .compact();
        assertInvalidToken(() -> verifier.parseAndValidate(missingRoles));

        String nonCollectionRoles = Jwts.builder()
                .issuer(ISSUER)
                .subject(userId)
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(NOW))
                .expiration(Date.from(exp))
                .claim(JwtTokenVerifier.CLAIM_ROLES, "ROLE_USER")
                .signWith(testKey, Jwts.SIG.HS256)
                .compact();
        assertInvalidToken(() -> verifier.parseAndValidate(nonCollectionRoles));

        // Null and blank tokens
        assertInvalidToken(() -> verifier.parseAndValidate(null));
        assertInvalidToken(() -> verifier.parseAndValidate(""));
        assertInvalidToken(() -> verifier.parseAndValidate("   "));
    }

    private static void assertInvalidToken(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(InvalidJwtException.class)
                .extracting("errorCode")
                .isEqualTo(InvalidJwtException.CODE_INVALID_TOKEN);
    }

    @Test
    void validatesSecretLengthAndRedactsPropertiesToString() {
        String shortSecret = Base64.getEncoder().encodeToString("too-short".getBytes());
        assertThatThrownBy(() -> new JwtTokenVerifier(new JwtProperties(shortSecret, ISSUER), clock))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("256 bits");

        JwtProperties props = new JwtProperties(TEST_SECRET, ISSUER);
        assertThat(props.toString()).doesNotContain(TEST_SECRET).contains("REDACTED");
    }

    private static String signToken(
            String base64Secret,
            String issuer,
            String subject,
            Instant issuedAt,
            Instant expiresAt,
            List<String> roles
    ) {
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(base64Secret));
        return Jwts.builder()
                .issuer(issuer)
                .subject(subject)
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt))
                .claim(JwtTokenVerifier.CLAIM_ROLES, roles)
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }
}
