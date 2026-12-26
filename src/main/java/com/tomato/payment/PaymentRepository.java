package com.tomato.payment;

import com.tomato.order.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link Payment} records.
 */
public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    List<Payment> findByOrderIdOrderByCreatedAtDesc(UUID orderId);

    Optional<Payment> findByProviderPaymentId(String providerPaymentId);

    boolean existsByOrderIdAndStatus(UUID orderId, PaymentStatus status);
}

