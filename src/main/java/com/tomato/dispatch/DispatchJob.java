package com.tomato.dispatch;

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
 * Durable per-order dispatch state stored in PostgreSQL ({@code dispatch_jobs}).
 *
 * <p>Guarantees zero lost dispatch work across Redis outages, duplicate events, and
 * application restarts.
 */
@Entity
@Table(name = "dispatch_jobs")
public class DispatchJob {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_id", nullable = false, unique = true)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private DispatchJobStatus status = DispatchJobStatus.PENDING;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 0;

    @Column(name = "current_radius_km", nullable = false)
    private double currentRadiusKm;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected DispatchJob() {
        // Required by JPA
    }

    public DispatchJob(UUID orderId, double initialRadiusKm, Instant nextAttemptAt) {
        this.orderId = orderId;
        this.status = DispatchJobStatus.PENDING;
        this.attemptCount = 0;
        this.currentRadiusKm = initialRadiusKm;
        this.nextAttemptAt = nextAttemptAt;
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

    public void markOffered(Instant now) {
        this.status = DispatchJobStatus.OFFERED;
        this.attemptCount += 1;
        this.lastError = null;
        this.nextAttemptAt = now;
    }

    public void markWaitingForRider(double nextRadiusKm, Instant nextAttemptAt, String reason) {
        this.status = DispatchJobStatus.WAITING_FOR_RIDER;
        this.attemptCount += 1;
        this.currentRadiusKm = nextRadiusKm;
        this.nextAttemptAt = nextAttemptAt;
        this.lastError = reason;
    }

    public void scheduleImmediateRedispatch(Instant now, String reason) {
        this.status = DispatchJobStatus.PENDING;
        this.nextAttemptAt = now;
        this.lastError = reason;
    }

    public void markAssigned(Instant now) {
        this.status = DispatchJobStatus.ASSIGNED;
        this.lastError = null;
        this.nextAttemptAt = now;
    }

    public void markCancelled(Instant now, String reason) {
        this.status = DispatchJobStatus.CANCELLED;
        this.lastError = reason;
        this.nextAttemptAt = now;
    }

    public boolean isTerminal() {
        return status == DispatchJobStatus.ASSIGNED
                || status == DispatchJobStatus.CANCELLED
                || status == DispatchJobStatus.FAILED;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public DispatchJobStatus getStatus() {
        return status;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public double getCurrentRadiusKm() {
        return currentRadiusKm;
    }

    public String getLastError() {
        return lastError;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }
}

