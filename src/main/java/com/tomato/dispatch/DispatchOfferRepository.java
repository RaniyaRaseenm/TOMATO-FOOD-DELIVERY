package com.tomato.dispatch;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link DispatchOffer} with locking and atomic conditional updates.
 */
public interface DispatchOfferRepository extends JpaRepository<DispatchOffer, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DispatchOffer o WHERE o.id = :id")
    Optional<DispatchOffer> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT new com.tomato.dispatch.DispatchOfferRepository$OfferTarget(o.orderId, o.riderId) FROM DispatchOffer o WHERE o.id = :id")
    Optional<OfferTarget> findOfferTargetById(@Param("id") UUID id);

    record OfferTarget(UUID orderId, UUID riderId) {
    }

    List<DispatchOffer> findByRiderIdOrderByOfferedAtDesc(UUID riderId);

    List<DispatchOffer> findByRiderIdAndStatusOrderByOfferedAtDesc(UUID riderId, DispatchOfferStatus status);

    List<DispatchOffer> findByOrderIdOrderByOfferedAtAsc(UUID orderId);

    Optional<DispatchOffer> findByOrderIdAndStatus(UUID orderId, DispatchOfferStatus status);

    @Query("SELECT o.id FROM DispatchOffer o WHERE o.status = 'PENDING' AND o.expiresAt <= :now ORDER BY o.expiresAt ASC")
    List<UUID> findExpiredPendingOfferIds(@Param("now") Instant now);

    @Query("SELECT DISTINCT o.riderId FROM DispatchOffer o WHERE o.orderId = :orderId AND o.status IN :statuses")
    Set<UUID> findRiderIdsByOrderIdAndStatusIn(
            @Param("orderId") UUID orderId,
            @Param("statuses") Collection<DispatchOfferStatus> statuses);

    @Query("""
            SELECT o.riderId
              FROM DispatchOffer o
             WHERE o.orderId = :orderId
               AND o.status = com.tomato.dispatch.DispatchOfferStatus.EXPIRED
             GROUP BY o.riderId
            HAVING MAX(COALESCE(o.respondedAt, o.expiresAt)) > :cooldownCutoff
                OR COUNT(o) >= :maxExpiredOffersPerRider
            """)
    Set<UUID> findExcludedExpiredRiderIds(
            @Param("orderId") UUID orderId,
            @Param("cooldownCutoff") Instant cooldownCutoff,
            @Param("maxExpiredOffersPerRider") long maxExpiredOffersPerRider);

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE DispatchOffer o
               SET o.status = com.tomato.dispatch.DispatchOfferStatus.ACCEPTED,
                   o.respondedAt = :now,
                   o.version = o.version + 1
             WHERE o.id = :offerId
               AND o.riderId = :riderId
               AND o.status = com.tomato.dispatch.DispatchOfferStatus.PENDING
               AND o.expiresAt > :now
            """)
    int acceptIfPendingAndNotExpired(
            @Param("offerId") UUID offerId,
            @Param("riderId") UUID riderId,
            @Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE DispatchOffer o
               SET o.status = com.tomato.dispatch.DispatchOfferStatus.REJECTED,
                   o.respondedAt = :now,
                   o.version = o.version + 1
             WHERE o.id = :offerId
               AND o.riderId = :riderId
               AND o.status = com.tomato.dispatch.DispatchOfferStatus.PENDING
               AND o.expiresAt > :now
            """)
    int rejectIfPendingAndNotExpired(
            @Param("offerId") UUID offerId,
            @Param("riderId") UUID riderId,
            @Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE DispatchOffer o
               SET o.status = com.tomato.dispatch.DispatchOfferStatus.EXPIRED,
                   o.respondedAt = :now,
                   o.version = o.version + 1
             WHERE o.id = :offerId
               AND o.status = com.tomato.dispatch.DispatchOfferStatus.PENDING
               AND o.expiresAt <= :now
            """)
    int expireIfPendingAndPastDeadline(
            @Param("offerId") UUID offerId,
            @Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE DispatchOffer o
               SET o.status = com.tomato.dispatch.DispatchOfferStatus.CANCELLED,
                   o.respondedAt = :now,
                   o.version = o.version + 1
             WHERE o.orderId = :orderId
               AND o.status = com.tomato.dispatch.DispatchOfferStatus.PENDING
            """)
    int cancelPendingOffersForOrder(
            @Param("orderId") UUID orderId,
            @Param("now") Instant now);
}

