package com.tomato.rider;

import com.tomato.config.TomatoProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Scheduled job that detects riders who have stopped sending GPS pings past the configured
 * offline threshold (default 60 seconds) and marks them {@code OFFLINE}.
 *
 * <p>Scans both Redis ({@code riders:last_ping} sorted set — O(log N + M)) and PostgreSQL
 * ({@code is_online = true AND last_ping_at < cutoff}) as a safety net against drift.
 */
@Component
public class RiderOfflineDetectionJob {

    private static final Logger log = LoggerFactory.getLogger(RiderOfflineDetectionJob.class);

    private final RiderRepository riderRepository;
    private final RiderLocationRedisRepository redisRepository;
    private final RiderOfflineService riderOfflineService;
    private final long offlineThresholdSeconds;
    private final Clock clock;

    @Autowired
    public RiderOfflineDetectionJob(
            RiderRepository riderRepository,
            RiderLocationRedisRepository redisRepository,
            RiderOfflineService riderOfflineService,
            TomatoProperties properties) {
        this(riderRepository, redisRepository, riderOfflineService,
                properties.rider().offlineThresholdSeconds(), Clock.systemUTC());
    }

    RiderOfflineDetectionJob(
            RiderRepository riderRepository,
            RiderLocationRedisRepository redisRepository,
            RiderOfflineService riderOfflineService,
            long offlineThresholdSeconds,
            Clock clock) {
        this.riderRepository = riderRepository;
        this.redisRepository = redisRepository;
        this.riderOfflineService = riderOfflineService;
        this.offlineThresholdSeconds = offlineThresholdSeconds;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${tomato.rider.offline-check-interval-ms:10000}")
    public void runScheduledCheck() {
        detectAndMarkOfflineRiders();
    }

    /**
     * Executes a single offline detection sweep.
     *
     * @return number of riders transitioned to {@code OFFLINE} during this sweep.
     */
    public int detectAndMarkOfflineRiders() {
        Instant cutoff = clock.instant().minusSeconds(offlineThresholdSeconds);
        Set<UUID> candidateIds = new LinkedHashSet<>();

        try {
            candidateIds.addAll(redisRepository.findStaleRiderIds(cutoff));
        } catch (RuntimeException ex) {
            log.warn("Redis stale-rider scan failed; continuing with PostgreSQL fallback: {}", ex.getMessage());
        }

        List<Rider> staleInDb = riderRepository.findByOnlineTrueAndLastPingAtBefore(cutoff);
        for (Rider rider : staleInDb) {
            candidateIds.add(rider.getId());
        }

        int markedOffline = 0;
        for (UUID riderId : candidateIds) {
            try {
                if (riderOfflineService.markRiderOfflineIfStale(riderId, cutoff)) {
                    markedOffline++;
                }
            } catch (RuntimeException ex) {
                log.warn("Failed to mark rider {} offline during sweep: {}", riderId, ex.getMessage());
            }
        }
        return markedOffline;
    }
}

