package com.tomato.payment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link WebhookEvent} replay-protection records.
 */
public interface WebhookEventRepository extends JpaRepository<WebhookEvent, UUID> {

    boolean existsByEventId(String eventId);

    /**
     * Atomically claims a verified {@code event_id} using PostgreSQL {@code ON CONFLICT DO NOTHING}.
     * Returns {@code 1} if this transaction won the claim, or {@code 0} if the event was already
     * processed (including by a concurrent duplicate request).
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO webhook_events (
                id, event_id, event_type, payload_timestamp, signature_valid, status, processed_at
            )
            VALUES (
                :id, :eventId, :eventType, :payloadTimestamp, true, :status, :processedAt
            )
            ON CONFLICT (event_id) DO NOTHING
            """, nativeQuery = true)
    int tryClaimVerifiedEvent(
            @Param("id") UUID id,
            @Param("eventId") String eventId,
            @Param("eventType") String eventType,
            @Param("payloadTimestamp") Instant payloadTimestamp,
            @Param("status") String status,
            @Param("processedAt") Instant processedAt);
}

