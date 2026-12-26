package com.tomato.dispatch;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for durable {@link DispatchJob} tracking rows.
 */
public interface DispatchJobRepository extends JpaRepository<DispatchJob, UUID> {

    Optional<DispatchJob> findByOrderId(UUID orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM DispatchJob j WHERE j.orderId = :orderId")
    Optional<DispatchJob> findByOrderIdForUpdate(@Param("orderId") UUID orderId);

    @Query("""
            SELECT j.orderId FROM DispatchJob j
             WHERE j.status IN (com.tomato.dispatch.DispatchJobStatus.PENDING,
                                com.tomato.dispatch.DispatchJobStatus.WAITING_FOR_RIDER)
               AND j.nextAttemptAt <= :now
             ORDER BY j.nextAttemptAt ASC
            """)
    List<UUID> findDueOrderIds(@Param("now") Instant now);
}

