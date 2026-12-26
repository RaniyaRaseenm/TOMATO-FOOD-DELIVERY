package com.tomato.order;

import com.tomato.auth.UserRole;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity mapped to the {@code orders} table created in {@code V1__initial_schema.sql}.
 *
 * <p>Uses {@link BigDecimal} for {@code totalAmount} (never floating point) and {@code @Version}
 * optimistic locking so two concurrent state transitions cannot silently overwrite each other.
 */
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "restaurant_id", nullable = false)
    private UUID restaurantId;

    @Column(name = "assigned_rider_id")
    private UUID assignedRiderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private OrderStatus status = OrderStatus.PLACED;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 32)
    private PaymentStatus paymentStatus = PaymentStatus.PENDING;

    @Column(name = "delivery_address", columnDefinition = "TEXT")
    private String deliveryAddress;

    @Column(name = "delivery_lat", nullable = false)
    private double deliveryLat;

    @Column(name = "delivery_lng", nullable = false)
    private double deliveryLng;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "estimated_eta_minutes")
    private Integer estimatedEtaMinutes;

    @Column(name = "estimated_delivery_at")
    private Instant estimatedDeliveryAt;

    @Column(name = "cancellation_reason", columnDefinition = "TEXT")
    private String cancellationReason;

    @Column(name = "cancelled_by_role", length = 32)
    private String cancelledByRole;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Order() {
        // Required by JPA
    }

    public Order(
            UUID customerId,
            UUID restaurantId,
            String deliveryAddress,
            double deliveryLat,
            double deliveryLng,
            BigDecimal totalAmount) {
        this.customerId = customerId;
        this.restaurantId = restaurantId;
        this.deliveryAddress = deliveryAddress;
        this.deliveryLat = deliveryLat;
        this.deliveryLng = deliveryLng;
        this.totalAmount = totalAmount;
        this.status = OrderStatus.PLACED;
        this.paymentStatus = PaymentStatus.PENDING;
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
     * Package-private transition mutator — always invoked through {@code OrderService}
     * after {@link OrderStateMachine} validates the transition and caller permissions.
     */
    void applyStatusTransition(OrderStatus targetStatus) {
        this.status = targetStatus;
    }

    void applyCancellation(UserRole cancelledByRole, String reason) {
        this.status = OrderStatus.CANCELLED;
        this.cancelledByRole = cancelledByRole.name();
        this.cancellationReason = reason;
    }

    /**
     * Controlled payment-status mutator invoked by M6 {@code PaymentWebhookService} under a
     * pessimistic lock on the {@code orders} row. Never downgrades {@code SUCCEEDED} or
     * {@code REFUNDED} to {@code PENDING}/{@code FAILED}.
     */
    public void applyPaymentStatus(PaymentStatus newStatus) {
        if (newStatus == null) {
            return;
        }
        if ((this.paymentStatus == PaymentStatus.SUCCEEDED || this.paymentStatus == PaymentStatus.REFUNDED)
                && (newStatus == PaymentStatus.PENDING || newStatus == PaymentStatus.FAILED)) {
            return;
        }
        if (this.paymentStatus == PaymentStatus.FAILED && newStatus == PaymentStatus.PENDING) {
            return;
        }
        this.paymentStatus = newStatus;
    }

    public UUID getId() {
        return id;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getRestaurantId() {
        return restaurantId;
    }

    public UUID getAssignedRiderId() {
        return assignedRiderId;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public PaymentStatus getPaymentStatus() {
        return paymentStatus;
    }

    public String getDeliveryAddress() {
        return deliveryAddress;
    }

    public double getDeliveryLat() {
        return deliveryLat;
    }

    public double getDeliveryLng() {
        return deliveryLng;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public Integer getEstimatedEtaMinutes() {
        return estimatedEtaMinutes;
    }

    public Instant getEstimatedDeliveryAt() {
        return estimatedDeliveryAt;
    }

    public String getCancellationReason() {
        return cancellationReason;
    }

    public String getCancelledByRole() {
        return cancelledByRole;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}

