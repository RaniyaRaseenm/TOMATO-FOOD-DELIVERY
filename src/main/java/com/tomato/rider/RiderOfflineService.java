package com.tomato.rider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Transactional per-rider helper invoked by {@link RiderOfflineDetectionJob}.
 *
 * <p>Kept in a separate Spring bean so {@code @Transactional} executes inside a clean proxy
 * boundary for each rider, isolating failures and keeping PostgreSQL and Redis consistent.
 */
@Service
public class RiderOfflineService {

    private static final Logger log = LoggerFactory.getLogger(RiderOfflineService.class);

    private final RiderRepository riderRepository;
    private final RiderLocationRedisRepository redisRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Autowired
    public RiderOfflineService(
            RiderRepository riderRepository,
            RiderLocationRedisRepository redisRepository,
            ApplicationEventPublisher eventPublisher) {
        this.riderRepository = riderRepository;
        this.redisRepository = redisRepository;
        this.eventPublisher = eventPublisher;
    }

    RiderOfflineService(
            RiderRepository riderRepository,
            RiderLocationRedisRepository redisRepository) {
        this(riderRepository, redisRepository, null);
    }

    /**
     * Marks a single rider offline in PostgreSQL and removes them from Redis if they are still
     * silent past {@code cutoff}. Re-checks both stores to avoid clobbering a rider who just
     * reconnected between the scan and this transition.
     *
     * @return {@code true} if the rider was actively transitioned to offline in PostgreSQL.
     */
    @Transactional
    public boolean markRiderOfflineIfStale(UUID riderId, Instant cutoff) {
        Optional<Rider> maybeRider = riderRepository.findById(riderId);
        if (maybeRider.isEmpty()) {
            log.debug("Purging orphaned rider {} from Redis (no PostgreSQL row)", riderId);
            redisRepository.removeRider(riderId);
            return false;
        }

        Rider rider = maybeRider.get();

        // Guard 1: rider just reconnected in PostgreSQL
        if (rider.getLastPingAt() != null && !rider.getLastPingAt().isBefore(cutoff)) {
            return false;
        }

        // Guard 2: rider just sent a fresh ping in Redis
        Optional<RiderLocationRedisRepository.RiderGeoLocation> redisLocation = redisRepository.getLocation(riderId);
        if (redisLocation.isPresent()) {
            Instant redisPingAt = redisLocation.get().lastPingAt();
            if (redisPingAt != null && !redisPingAt.isBefore(cutoff)) {
                return false;
            }
        }

        boolean needsDbUpdate = rider.isOnline()
                || rider.getAvailabilityStatus() != RiderAvailabilityStatus.OFFLINE;

        if (needsDbUpdate) {
            rider.markOffline();
            riderRepository.saveAndFlush(rider);
        }

        // If Redis throws ServiceUnavailableException, the DB update above rolls back so both stores stay consistent
        redisRepository.removeRider(riderId);

        if (needsDbUpdate) {
            log.info("Marked silent rider {} OFFLINE (lastPingAt={}, cutoff={})",
                    riderId, rider.getLastPingAt(), cutoff);
            if (eventPublisher != null) {
                eventPublisher.publishEvent(new RiderOfflineEvent(riderId, Instant.now()));
            }
        }
        return needsDbUpdate;
    }
}

