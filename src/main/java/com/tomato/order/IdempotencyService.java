package com.tomato.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.common.exception.BadRequestException;
import com.tomato.common.exception.ConflictException;
import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL-backed idempotency manager scoped to {@code (user_id, endpoint, idempotency_key)}.
 *
 * <p>Concurrency safety strategy:
 * <ol>
 *   <li>First, atomically claim the key inside the caller's DB transaction using
 *       {@code INSERT ... ON CONFLICT (user_id, endpoint, idempotency_key) DO NOTHING}.</li>
 *   <li>If two identical requests arrive at the exact same millisecond, PostgreSQL blocks the
 *       second insert on the unique index until the first transaction commits or rolls back.</li>
 *   <li>Once the winner commits, the second request sees {@code 0} rows inserted, reads the
 *       committed record, verifies {@code request_hash}, and replays the exact saved response
 *       (or rejects with {@code 409 Conflict} if the payload differs).</li>
 *   <li>If the winner fails and rolls back, its claim row rolls back too — no zombie locks!</li>
 * </ol>
 */
@Service
public class IdempotencyService {

    private static final int MAX_KEY_LENGTH = 255;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final long ttlHours;

    public IdempotencyService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            @Value("${tomato.order.idempotency-ttl-hours:24}") long ttlHours) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.ttlHours = ttlHours;
    }

    /**
     * Trims and validates an optional {@code Idempotency-Key} header.
     * Returns {@code null} when the header was omitted.
     */
    public String normalizeAndValidateKey(String rawKey) {
        if (rawKey == null) {
            return null;
        }
        String trimmed = rawKey.trim();
        if (trimmed.isEmpty()) {
            throw new BadRequestException("Idempotency-Key header must not be blank");
        }
        if (trimmed.length() > MAX_KEY_LENGTH) {
            throw new BadRequestException("Idempotency-Key header must not exceed " + MAX_KEY_LENGTH + " characters");
        }
        return trimmed;
    }

    /**
     * Computes a deterministic SHA-256 hex digest of an order creation payload.
     * Sorted merged item quantities ensure identical logical orders yield the same hash
     * regardless of JSON item ordering.
     */
    public String computeCreateOrderHash(CreateOrderRequest request, Map<UUID, Integer> mergedItems) {
        StringBuilder canonical = new StringBuilder();
        canonical.append("restaurantId=").append(request.restaurantId()).append('|');
        String normalizedAddress = request.deliveryAddress() == null ? "" : request.deliveryAddress().trim();
        canonical.append("address=").append(normalizedAddress).append('|');
        canonical.append("lat=").append(canonicalDecimal(request.deliveryLat())).append('|');
        canonical.append("lng=").append(canonicalDecimal(request.deliveryLng())).append('|');
        canonical.append("items=");
        mergedItems.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> canonical.append(entry.getKey()).append(':').append(entry.getValue()).append(','));

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    /**
     * Looks up a non-expired saved idempotency record.
     */
    public Optional<StoredResponse> findActive(UUID userId, String endpoint, String idempotencyKey) {
        List<StoredResponse> matches = jdbcTemplate.query(
                """
                SELECT request_hash, response_status, response_body::text AS response_body_text
                FROM idempotency_keys
                WHERE user_id = ? AND endpoint = ? AND idempotency_key = ? AND expires_at >= NOW()
                """,
                (rs, rowNum) -> new StoredResponse(
                        rs.getString("request_hash"),
                        rs.getInt("response_status"),
                        rs.getString("response_body_text")
                ),
                userId, endpoint, idempotencyKey
        );
        return matches.stream().findFirst();
    }

    /**
     * Attempts to atomically claim {@code (userId, endpoint, idempotencyKey)} inside the active TX.
     *
     * @return {@code true} if this transaction claimed the key and should create the order;
     *         {@code false} if another transaction already persisted a non-expired record.
     */
    public boolean tryClaim(UUID userId, String endpoint, String idempotencyKey, String requestHash) {
        // Remove stale expired rows for this exact key so it can be reused safely after TTL
        jdbcTemplate.update(
                """
                DELETE FROM idempotency_keys
                WHERE user_id = ? AND endpoint = ? AND idempotency_key = ? AND expires_at < NOW()
                """,
                userId, endpoint, idempotencyKey
        );

        Timestamp expiresAt = Timestamp.from(Instant.now().plus(Duration.ofHours(ttlHours)));
        int inserted = jdbcTemplate.update(
                """
                INSERT INTO idempotency_keys
                    (id, idempotency_key, user_id, endpoint, request_hash, response_status, response_body, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, 0, NULL, NOW(), ?)
                ON CONFLICT (user_id, endpoint, idempotency_key) DO NOTHING
                """,
                UUID.randomUUID(), idempotencyKey, userId, endpoint, requestHash, expiresAt
        );
        return inserted == 1;
    }

    /**
     * Stores the finalized HTTP status and JSON response body before the transaction commits.
     */
    public void complete(
            UUID userId,
            String endpoint,
            String idempotencyKey,
            int responseStatus,
            OrderResponse responseBody) {
        String json = serialize(responseBody);
        jdbcTemplate.update(
                """
                UPDATE idempotency_keys
                SET response_status = ?, response_body = CAST(? AS jsonb)
                WHERE user_id = ? AND endpoint = ? AND idempotency_key = ?
                """,
                responseStatus, json, userId, endpoint, idempotencyKey
        );
    }

    /**
     * Validates that a replayed request matches the original payload hash and deserializes the saved body.
     */
    public OrderResponse verifyHashAndDeserialize(StoredResponse stored, String expectedHash) {
        if (!stored.requestHash().equals(expectedHash)) {
            throw new ConflictException(
                    "Idempotency-Key was already used with a different request payload");
        }
        if (stored.responseBodyJson() == null || stored.responseStatus() <= 0) {
            throw new ConflictException(
                    "A request with this Idempotency-Key is still being processed. Please retry shortly.");
        }
        try {
            return objectMapper.readValue(stored.responseBodyJson(), OrderResponse.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize cached idempotency response", ex);
        }
    }

    private String canonicalDecimal(Double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private String serialize(OrderResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize idempotency response", ex);
        }
    }

    public record StoredResponse(String requestHash, int responseStatus, String responseBodyJson) {
    }
}

