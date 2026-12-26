package com.tomato.auth;

import com.tomato.config.TomatoProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues and verifies stateless HMAC-SHA256 JWT access tokens.
 *
 * <p>Think of a JWT like a stamped event wristband:
 * <ul>
 *   <li>At login/register, the server signs a token containing {@code userId}, {@code email},
 *       {@code fullName}, and {@code role}.</li>
 *   <li>On later requests, the server verifies the signature and expiration date without
 *       needing to store session objects in memory.</li>
 * </ul>
 */
@Service
public class JwtService {

    private static final int MIN_SECRET_LENGTH_BYTES = 32;

    private final SecretKey signingKey;
    private final long expirationMs;

    public JwtService(TomatoProperties properties) {
        String secret = properties.jwt().secret();
        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < MIN_SECRET_LENGTH_BYTES) {
            throw new IllegalStateException(
                    "tomato.jwt.secret must be at least " + MIN_SECRET_LENGTH_BYTES + " bytes for HS256");
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.expirationMs = properties.jwt().expirationMs();
    }

    /**
     * Generates a signed JWT for the given user.
     */
    public String generateToken(User user) {
        Instant now = Instant.now();
        Instant expiry = now.plusMillis(expirationMs);

        return Jwts.builder()
                .subject(user.getId().toString())
                .claim("email", user.getEmail())
                .claim("fullName", user.getFullName())
                .claim("role", user.getRole().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * Parses and verifies a JWT's signature and expiration timestamp.
     *
     * @throws JwtException if the token is malformed, tampered with, or expired.
     */
    public TomatoUserDetails parseAndValidate(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();

        UUID userId = UUID.fromString(claims.getSubject());
        String email = claims.get("email", String.class);
        String fullName = claims.get("fullName", String.class);
        String roleName = claims.get("role", String.class);

        if (email == null || roleName == null) {
            throw new JwtException("JWT missing required claims");
        }

        UserRole role = UserRole.valueOf(roleName);
        return new TomatoUserDetails(userId, email, fullName == null ? "" : fullName, role);
    }

    public long getExpirationMs() {
        return expirationMs;
    }
}

