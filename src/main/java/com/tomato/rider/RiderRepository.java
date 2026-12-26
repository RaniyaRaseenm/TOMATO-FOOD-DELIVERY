package com.tomato.rider;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for {@link Rider} profiles with pessimistic locking and atomic capacity updates.
 */
public interface RiderRepository extends JpaRepository<Rider, UUID> {

    Optional<Rider> findByUserId(UUID userId);

    @Query("SELECT r.id FROM Rider r WHERE r.userId = :userId")
    Optional<UUID> findIdByUserId(@Param("userId") UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Rider r WHERE r.id = :id")
    Optional<Rider> findByIdForUpdate(@Param("id") UUID id);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE riders
               SET active_order_count = active_order_count + 1,
                   availability_status = CASE
                       WHEN active_order_count + 1 >= max_capacity THEN 'BUSY'
                       ELSE 'AVAILABLE'
                   END,
                   version = version + 1,
                   updated_at = NOW()
             WHERE id = :riderId
               AND is_online = TRUE
               AND availability_status = 'AVAILABLE'
               AND active_order_count < max_capacity
            """, nativeQuery = true)
    int incrementActiveOrdersIfAvailable(@Param("riderId") UUID riderId);

    List<Rider> findByOnlineTrueAndLastPingAtBefore(Instant cutoff);
}

