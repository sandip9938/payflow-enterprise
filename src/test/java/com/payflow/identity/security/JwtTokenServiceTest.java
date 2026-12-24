package com.payflow.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.identity.domain.RoleName;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;

class JwtTokenServiceTest {

    private static final byte[] PRIMARY_KEY_BYTES =
            "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final String PRIMARY_SECRET = Base64.getEncoder().encodeToString(PRIMARY_KEY_BYTES);
    private static final String OTHER_SECRET =
            Base64.getEncoder().encodeToString("fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8));
    private static final String ISSUER = "payflow-enterprise";
    private static final Duration TTL = Duration.ofMinutes(15);

    private static JwtProperties properties(String secret) {
        return new JwtProperties(secret, ISSUER, TTL);
    }

    private static Clock mutableClock(AtomicReference<Instant> currentInstant) {
        return new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };
    }

    @Test
    void generatesAndValidatesAccessTokenWithExpectedClaims() {
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        JwtTokenService service = new JwtTokenService(properties(PRIMARY_SECRET), Clock.fixed(now, ZoneOffset.UTC));
        UUID userId = UUID.randomUUID();

        String token = service.generateAccessToken(userId, List.of(RoleName.ROLE_USER, RoleName.ROLE_ADMIN, RoleName.ROLE_USER));
        JwtPrincipal principal = service.parseAndValidate(token);

        assertThat(principal.userId()).isEqualTo(userId);
        assertThat(principal.getName()).isEqualTo(userId.toString());
        assertThat(principal.roles()).containsExactlyInAnyOrder(RoleName.ROLE_USER, RoleName.ROLE_ADMIN);
        assertThat(UUID.fromString(principal.tokenId())).isNotNull();
        assertThat(principal.issuedAt()).isEqualTo(now.truncatedTo(ChronoUnit.SECONDS));
        assertThat(principal.expiresAt()).isEqualTo(now.plus(TTL).truncatedTo(ChronoUnit.SECONDS));
    }

    @Test
    void generatesDistinctJtiForEachToken() {
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        JwtTokenService service = new JwtTokenService(properties(PRIMARY_SECRET), Clock.fixed(now, ZoneOffset.UTC));
        UUID userId = UUID.randomUUID();

        String first = service.generateAccessToken(userId, Set.of(RoleName.ROLE_USER));
        String second = service.generateAccessToken(userId, Set.of(RoleName.ROLE_USER));

        assertThat(service.parseAndValidate(first).tokenId())
                .isNotEqualTo(service.parseAndValidate(second).tokenId());
    }

    @Test
    void acceptsEmptyRolesClaim() {
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        JwtTokenService service = new JwtTokenService(properties(PRIMARY_SECRET), Clock.fixed(now, ZoneOffset.UTC));
        UUID userId = UUID.randomUUID();

        String token = service.generateAccessToken(userId, Set.of());
        JwtPrincipal principal = service.parseAndValidate(token);

        assertThat(principal.userId()).isEqualTo(userId);
        assertThat(principal.roles()).isEmpty();
    }

    @Test
    void rejectsExpiredTokenWithTokenExpiredCode() {
        AtomicReference<Instant> clockRef = new AtomicReference<>(Instant.parse("2026-12-24T12:00:00Z"));
        JwtTokenService service = new JwtTokenService(properties(PRIMARY_SECRET), mutableClock(clockRef));

        String token = service.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER));
        clockRef.set(Instant.parse("2026-12-24T12:15:01Z"));

        assertThatThrownBy(() -> service.parseAndValidate(token))
                .isInstanceOf(InvalidJwtException.class)
                .hasMessage("Authentication token has expired.")
                .satisfies(ex -> assertThat(((InvalidJwtException) ex).getErrorCode())
                        .isEqualTo(InvalidJwtException.CODE_TOKEN_EXPIRED));
    }

    @Test
    void rejectsTamperedPayload() {
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        JwtTokenService service = new JwtTokenService(properties(PRIMARY_SECRET), Clock.fixed(now, ZoneOffset.UTC));
        String token = service.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER));

        String[] parts = token.split("\\.");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":\"00000000-0000-0000-0000-000000000001\",\"roles\":[\"ROLE_ADMIN\"]}"
                        .getBytes(StandardCharsets.UTF_8));
        String tampered = parts[0] + "." + forgedPayload + "." + parts[2];

        assertThatThrownBy(() -> service.parseAndValidate(tampered))
                .isInstanceOf(InvalidJwtException.class)
                .satisfies(ex -> assertThat(((InvalidJwtException) ex).getErrorCode())
                        .isEqualTo(InvalidJwtException.CODE_INVALID_TOKEN))
                .hasMessageNotContaining(tampered);
    }

    @Test
    void rejectsTokenSignedWithWrongKey() {
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        JwtTokenService issuerService = new JwtTokenService(properties(OTHER_SECRET), clock);
        JwtTokenService verifierService = new JwtTokenService(properties(PRIMARY_SECRET), clock);

        String token = issuerService.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER));

        assertThatThrownBy(() -> verifierService.parseAndValidate(token))
                .isInstanceOf(InvalidJwtException.class)
                .satisfies(ex -> assertThat(((InvalidJwtException) ex).getErrorCode())
                        .isEqualTo(InvalidJwtException.CODE_INVALID_TOKEN));
    }

    @Test
    void rejectsTokenSignedWithDifferentHmacAlgorithm() {
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        byte[] fortyEightByteKey = "0123456789abcdef0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
        String secret = Base64.getEncoder().encodeToString(fortyEightByteKey);
        SecretKey key = Keys.hmacShaKeyFor(fortyEightByteKey);
        JwtTokenService service = new JwtTokenService(properties(secret), Clock.fixed(now, ZoneOffset.UTC));

        String hs384Token = Jwts.builder()
                .issuer(ISSUER)
                .subject(UUID.randomUUID().toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(TTL)))
                .claim(JwtTokenService.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(key, Jwts.SIG.HS384)
                .compact();

        assertThatThrownBy(() -> service.parseAndValidate(hs384Token))
                .isInstanceOf(InvalidJwtException.class)
                .hasMessageContaining("unsupported signing algorithm");
    }

    @Test
    void rejectsUnsignedAlgNoneToken() {
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        JwtTokenService service = new JwtTokenService(properties(PRIMARY_SECRET), Clock.fixed(now, ZoneOffset.UTC));
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"iss\":\"" + ISSUER + "\",\"sub\":\"" + UUID.randomUUID()
                        + "\",\"jti\":\"" + UUID.randomUUID() + "\",\"roles\":[\"ROLE_ADMIN\"]}")
                        .getBytes(StandardCharsets.UTF_8));
        String unsigned = header + "." + payload + ".";

        assertThatThrownBy(() -> service.parseAndValidate(unsigned))
                .isInstanceOf(InvalidJwtException.class);
    }

    @Test
    void rejectsTokenWithWrongIssuerOrInvalidClaims() {
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        SecretKey key = Keys.hmacShaKeyFor(PRIMARY_KEY_BYTES);
        JwtTokenService service = new JwtTokenService(properties(PRIMARY_SECRET), Clock.fixed(now, ZoneOffset.UTC));

        String wrongIssuer = Jwts.builder()
                .issuer("other-issuer")
                .subject(UUID.randomUUID().toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(TTL)))
                .claim(JwtTokenService.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        assertThatThrownBy(() -> service.parseAndValidate(wrongIssuer))
                .isInstanceOf(InvalidJwtException.class);

        String badSubject = Jwts.builder()
                .issuer(ISSUER)
                .subject("not-a-uuid")
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(TTL)))
                .claim(JwtTokenService.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        assertThatThrownBy(() -> service.parseAndValidate(badSubject))
                .isInstanceOf(InvalidJwtException.class);

        String missingJti = Jwts.builder()
                .issuer(ISSUER)
                .subject(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(TTL)))
                .claim(JwtTokenService.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        assertThatThrownBy(() -> service.parseAndValidate(missingJti))
                .isInstanceOf(InvalidJwtException.class);

        String unknownRole = Jwts.builder()
                .issuer(ISSUER)
                .subject(UUID.randomUUID().toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(TTL)))
                .claim(JwtTokenService.CLAIM_ROLES, List.of("ROLE_SUPERUSER"))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        assertThatThrownBy(() -> service.parseAndValidate(unknownRole))
                .isInstanceOf(InvalidJwtException.class);
    }

    @Test
    void rejectsTokenWhoseExpirationIsNotAfterIssuedAt() {
        Instant now = Instant.parse("2026-12-24T12:00:00Z");
        SecretKey key = Keys.hmacShaKeyFor(PRIMARY_KEY_BYTES);
        JwtTokenService service = new JwtTokenService(properties(PRIMARY_SECRET), Clock.fixed(now, ZoneOffset.UTC));

        String equalWindowToken = Jwts.builder()
                .issuer(ISSUER)
                .subject(UUID.randomUUID().toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now.plusSeconds(60)))
                .expiration(Date.from(now.plusSeconds(60)))
                .claim(JwtTokenService.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        assertThatThrownBy(() -> service.parseAndValidate(equalWindowToken))
                .isInstanceOf(InvalidJwtException.class)
                .satisfies(ex -> assertThat(((InvalidJwtException) ex).getErrorCode())
                        .isEqualTo(InvalidJwtException.CODE_INVALID_TOKEN));

        String invertedWindowToken = Jwts.builder()
                .issuer(ISSUER)
                .subject(UUID.randomUUID().toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now.plusSeconds(60)))
                .expiration(Date.from(now.plusSeconds(30)))
                .claim(JwtTokenService.CLAIM_ROLES, List.of("ROLE_USER"))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
        assertThatThrownBy(() -> service.parseAndValidate(invertedWindowToken))
                .isInstanceOf(InvalidJwtException.class)
                .satisfies(ex -> assertThat(((InvalidJwtException) ex).getErrorCode())
                        .isEqualTo(InvalidJwtException.CODE_INVALID_TOKEN));
    }

    @Test
    void rejectsNullOrBlankToken() {
        JwtTokenService service = new JwtTokenService(properties(PRIMARY_SECRET), Clock.systemUTC());

        assertThatThrownBy(() -> service.parseAndValidate(null))
                .isInstanceOf(InvalidJwtException.class);
        assertThatThrownBy(() -> service.parseAndValidate("   "))
                .isInstanceOf(InvalidJwtException.class);
    }

    @Test
    void rejectsInvalidSecretAndRedactsSecretInToString() {
        String shortSecret = Base64.getEncoder().encodeToString("short".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> new JwtTokenService(properties(shortSecret), Clock.systemUTC()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least 32 bytes");

        assertThatThrownBy(() -> new JwtTokenService(properties("not!valid!base64"), Clock.systemUTC()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Base64");

        JwtProperties props = properties(PRIMARY_SECRET);
        assertThat(props.toString())
                .doesNotContain(PRIMARY_SECRET)
                .contains("REDACTED");
    }
}
