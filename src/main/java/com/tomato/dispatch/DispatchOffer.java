package com.tomato.dispatch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity mapped to the {@code dispatch_offers} table (created in {@code V1__initial_schema.sql}).
 *
 * <p>Backed by partial unique indexes guaranteeing at most one {@code PENDING} offer per order
 * and at most one {@code ACCEPTED} offer per order.
 */
@Entity
@Table(name = "dispatch_offers")
public class DispatchOffer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "rider_id", nullable = false)
    private UUID riderId;

    @Column(name = "distance_km", nullable = false)
    private double distanceKm;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private DispatchOfferStatus status = DispatchOfferStatus.PENDING;

    @Column(name = "offered_at", nullable = false, updatable = false)
    private Instant offeredAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected DispatchOffer() {
        // Required by JPA
    }

    public DispatchOffer(
            UUID orderId,
            UUID riderId,
            double distanceKm,
            Instant offeredAt,
            Instant expiresAt) {
        this.orderId = orderId;
        this.riderId = riderId;
        this.distanceKm = distanceKm;
        this.status = DispatchOfferStatus.PENDING;
        this.offeredAt = offeredAt;
        this.expiresAt = expiresAt;
    }

    public void markAccepted(Instant respondedAt) {
        this.status = DispatchOfferStatus.ACCEPTED;
        this.respondedAt = respondedAt;
    }

    public void markRejected(Instant respondedAt) {
        this.status = DispatchOfferStatus.REJECTED;
        this.respondedAt = respondedAt;
    }

    public void markExpired(Instant respondedAt) {
        this.status = DispatchOfferStatus.EXPIRED;
        this.respondedAt = respondedAt;
    }

    public void markCancelled(Instant respondedAt) {
        this.status = DispatchOfferStatus.CANCELLED;
        this.respondedAt = respondedAt;
    }

    public boolean isExpiredAt(Instant instant) {
        return !expiresAt.isAfter(instant);
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public UUID getRiderId() {
        return riderId;
    }

    public double getDistanceKm() {
        return distanceKm;
    }

    public DispatchOfferStatus getStatus() {
        return status;
    }

    public Instant getOfferedAt() {
        return offeredAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getRespondedAt() {
        return respondedAt;
    }

    public long getVersion() {
        return version;
    }
}

