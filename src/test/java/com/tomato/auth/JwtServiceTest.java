package com.tomato.auth;

import com.tomato.config.TomatoProperties;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link JwtService}: signing, parsing, expiry, tampering, and key validation.
 */
class JwtServiceTest {

    private static final String TEST_SECRET = "tomato-unit-test-secret-key-at-least-32-bytes-long";
    private static final String OTHER_SECRET = "different-secret-key-used-to-forge-tokens-32bytes";

    private TomatoProperties propertiesWith(String secret, long expirationMs) {
        return new TomatoProperties(
                new TomatoProperties.Jwt(secret, expirationMs),
                new TomatoProperties.Rider(2, 60),
                new TomatoProperties.Dispatch(30),
                new TomatoProperties.Payment("webhook-secret", 300),
                new TomatoProperties.Ai("none", "", "", "")
        );
    }

    private User buildUser(UUID id, String email, String fullName, UserRole role) {
        User user = new User(email, "bcrypt-hash", fullName, role);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    @Test
    void generatesAndParsesValidToken() {
        JwtService jwtService = new JwtService(propertiesWith(TEST_SECRET, 60_000));
        UUID userId = UUID.randomUUID();
        User user = buildUser(userId, "alice@tomato.local", "Alice", UserRole.RIDER);

        String token = jwtService.generateToken(user);
        TomatoUserDetails parsed = jwtService.parseAndValidate(token);

        assertThat(parsed.getUserId()).isEqualTo(userId);
        assertThat(parsed.getEmail()).isEqualTo("alice@tomato.local");
        assertThat(parsed.getFullName()).isEqualTo("Alice");
        assertThat(parsed.getRole()).isEqualTo(UserRole.RIDER);
        assertThat(parsed.getAuthorities())
                .extracting("authority")
                .containsExactly("ROLE_RIDER");
    }

    @Test
    void rejectsExpiredToken() {
        JwtService jwtService = new JwtService(propertiesWith(TEST_SECRET, -1_000));
        User user = buildUser(UUID.randomUUID(), "expired@tomato.local", "Expired", UserRole.CUSTOMER);

        String token = jwtService.generateToken(user);

        assertThatThrownBy(() -> jwtService.parseAndValidate(token))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTamperedTokenSignedWithDifferentKey() {
        JwtService jwtService = new JwtService(propertiesWith(TEST_SECRET, 60_000));
        JwtService forgedService = new JwtService(propertiesWith(OTHER_SECRET, 60_000));
        User user = buildUser(UUID.randomUUID(), "attacker@tomato.local", "Mallory", UserRole.ADMIN);

        String forgedToken = forgedService.generateToken(user);

        assertThatThrownBy(() -> jwtService.parseAndValidate(forgedToken))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenMissingRequiredClaims() {
        JwtService jwtService = new JwtService(propertiesWith(TEST_SECRET, 60_000));
        SecretKey key = Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8));
        Instant now = Instant.now();
        String incompleteToken = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(60)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();

        assertThatThrownBy(() -> jwtService.parseAndValidate(incompleteToken))
                .isInstanceOf(JwtException.class)
                .hasMessageContaining("missing required claims");
    }

    @Test
    void rejectsSecretShorterThan32Bytes() {
        assertThatThrownBy(() -> new JwtService(propertiesWith("too-short", 60_000)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
    }
}

