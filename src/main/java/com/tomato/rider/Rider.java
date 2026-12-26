package com.tomato.rider;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity mapped to the {@code riders} table.
 *
 * <p>Created automatically in Phase 1 (M1) whenever a user registers with the {@code RIDER} role.
 * Location pings (M3) and atomic capacity enforcement (M4) will build on this entity in later phases.
 */
@Entity
@Table(name = "riders")
public class Rider {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false, unique = true)
    private UUID userId;

    @Column(name = "is_online", nullable = false)
    private boolean online = false;

    @Enumerated(EnumType.STRING)
    @Column(name = "availability_status", nullable = false, length = 32)
    private RiderAvailabilityStatus availabilityStatus = RiderAvailabilityStatus.OFFLINE;

    @Column(name = "active_order_count", nullable = false)
    private int activeOrderCount = 0;

    @Column(name = "max_capacity", nullable = false)
    private int maxCapacity;

    @Column(name = "last_lat")
    private Double lastLat;

    @Column(name = "last_lng")
    private Double lastLng;

    @Column(name = "last_ping_at")
    private Instant lastPingAt;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Rider() {
        // Required by JPA
    }

    public Rider(UUID userId, int maxCapacity) {
        this.userId = userId;
        this.maxCapacity = maxCapacity;
        this.online = false;
        this.availabilityStatus = RiderAvailabilityStatus.OFFLINE;
        this.activeOrderCount = 0;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    /**
     * Records a validated GPS ping, marks the rider online, and synchronizes availability
     * status based on current carrying capacity.
     */
    public void recordLocationPing(double latitude, double longitude, Instant pingAt) {
        this.lastLat = latitude;
        this.lastLng = longitude;
        this.lastPingAt = pingAt;
        this.online = true;
        refreshAvailabilityStatus();
    }

    /**
     * Updates the rider's intended online/offline state while preserving capacity rules.
     */
    public void setOnlineStatus(boolean online) {
        if (!online) {
            markOffline();
            return;
        }
        this.online = true;
        refreshAvailabilityStatus();
    }

    /**
     * Marks the rider offline (e.g., manual toggle or 60s silence detected by M3 job).
     */
    public void markOffline() {
        this.online = false;
        this.availabilityStatus = RiderAvailabilityStatus.OFFLINE;
    }

    public boolean hasAvailableCapacity() {
        return online
                && availabilityStatus == RiderAvailabilityStatus.AVAILABLE
                && activeOrderCount < maxCapacity;
    }

    /**
     * Releases one active order slot (on delivery or cancellation) without dropping below zero.
     * Offline riders remain {@code OFFLINE}; online riders become {@code AVAILABLE} only when
     * remaining capacity exists.
     */
    public void decrementActiveOrderCount() {
        if (this.activeOrderCount > 0) {
            this.activeOrderCount -= 1;
        }
        if (this.online) {
            refreshAvailabilityStatus();
        } else {
            this.availabilityStatus = RiderAvailabilityStatus.OFFLINE;
        }
    }

    private void refreshAvailabilityStatus() {
        this.availabilityStatus = (activeOrderCount < maxCapacity)
                ? RiderAvailabilityStatus.AVAILABLE
                : RiderAvailabilityStatus.BUSY;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public boolean isOnline() {
        return online;
    }

    public RiderAvailabilityStatus getAvailabilityStatus() {
        return availabilityStatus;
    }

    public int getActiveOrderCount() {
        return activeOrderCount;
    }

    public int getMaxCapacity() {
        return maxCapacity;
    }

    public Double getLastLat() {
        return lastLat;
    }

    public Double getLastLng() {
        return lastLng;
    }

    public Instant getLastPingAt() {
        return lastPingAt;
    }

    public long getVersion() {
        return version;
    }
}

