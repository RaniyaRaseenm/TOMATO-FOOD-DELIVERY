package com.tomato.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity mapped to {@code webhook_events} created in {@code V1__initial_schema.sql}.
 *
 * <p>Only stores verified webhook event IDs so forged requests can never poison the unique
 * {@code event_id} index and block legitimate provider retries.
 */
@Entity
@Table(name = "webhook_events")
public class WebhookEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "event_id", nullable = false, unique = true, length = 255)
    private String eventId;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    @Column(name = "payload_timestamp", nullable = false)
    private Instant payloadTimestamp;

    @Column(name = "signature_valid", nullable = false)
    private boolean signatureValid;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private WebhookEventStatus status;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected WebhookEvent() {
        // Required by JPA
    }

    public WebhookEvent(
            String eventId,
            String eventType,
            Instant payloadTimestamp,
            boolean signatureValid,
            WebhookEventStatus status,
            Instant processedAt) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.payloadTimestamp = payloadTimestamp;
        this.signatureValid = signatureValid;
        this.status = status;
        this.processedAt = processedAt;
    }

    @PrePersist
    void onCreate() {
        if (this.processedAt == null) {
            this.processedAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public String getEventId() {
        return eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public Instant getPayloadTimestamp() {
        return payloadTimestamp;
    }

    public boolean isSignatureValid() {
        return signatureValid;
    }

    public WebhookEventStatus getStatus() {
        return status;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}

