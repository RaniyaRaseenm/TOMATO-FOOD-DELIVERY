package com.tomato.rider;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.BadRequestException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.common.exception.ServiceUnavailableException;
import com.tomato.rider.dto.NearbyRiderResponse;
import com.tomato.rider.dto.RiderProfileResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Core business logic for M3: Rider Location Management.
 *
 * <p>Coordinates PostgreSQL (authoritative rider profile, online flag, availability, capacity,
 * latest GPS snapshot) with Redis GEO ({@code riders:geo}, {@code riders:last_ping}, and
 * {@code rider:heartbeat:<riderId>}).
 */
@Service
public class RiderService {

    public static final double MIN_LATITUDE = -90.0;
    public static final double MAX_LATITUDE = 90.0;
    public static final double MIN_LONGITUDE = -180.0;
    public static final double MAX_LONGITUDE = 180.0;
    public static final double MAX_RADIUS_KM = 100.0;
    public static final int MAX_NEARBY_LIMIT = 100;
    private static final int MAX_GEO_FETCH_LIMIT = 500;

    private static final Logger log = LoggerFactory.getLogger(RiderService.class);

    private final RiderRepository riderRepository;
    private final RiderLocationRedisRepository redisRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @Autowired
    public RiderService(
            RiderRepository riderRepository,
            RiderLocationRedisRepository redisRepository,
            ApplicationEventPublisher eventPublisher) {
        this(riderRepository, redisRepository, eventPublisher, Clock.systemUTC());
    }

    RiderService(
            RiderRepository riderRepository,
            RiderLocationRedisRepository redisRepository,
            Clock clock) {
        this(riderRepository, redisRepository, null, clock);
    }

    RiderService(
            RiderRepository riderRepository,
            RiderLocationRedisRepository redisRepository,
            ApplicationEventPublisher eventPublisher,
            Clock clock) {
        this.riderRepository = riderRepository;
        this.redisRepository = redisRepository;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    /**
     * Records a validated GPS ping for the authenticated rider in both PostgreSQL and Redis.
     *
     * <p>Flushes PostgreSQL first so constraints and optimistic locking trigger before Redis is
     * mutated. If Redis throws {@link ServiceUnavailableException}, the enclosing transaction
     * rolls back PostgreSQL so both stores stay consistent.
     */
    @Transactional
    public RiderProfileResponse updateLocation(double latitude, double longitude, TomatoUserDetails caller) {
        requireRiderRole(caller, "Only RIDER accounts can update rider location");
        validateCoordinates(latitude, longitude);

        Rider rider = findRiderByUserIdOrThrow(caller.getUserId());
        Instant pingAt = clock.instant();

        rider.recordLocationPing(latitude, longitude, pingAt);
        Rider saved = riderRepository.saveAndFlush(rider);

        // If Redis fails, ServiceUnavailableException rolls back the PostgreSQL transaction
        redisRepository.saveLocation(saved.getId(), latitude, longitude, pingAt);

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new RiderLocationUpdatedEvent(saved.getId(), latitude, longitude, pingAt));
        }

        return RiderProfileResponse.from(saved, true);
    }

    /**
     * Toggles the authenticated rider's online/offline status while preserving capacity rules.
     *
     * <p>When going offline, the rider is removed from Redis GEO/last_ping/heartbeat inside the
     * transaction so a Redis failure rolls back the PostgreSQL status update. When going online,
     * the rider appears on the GEO radar once they send a fresh GPS ping.
     */
    @Transactional
    public RiderProfileResponse updateAvailability(boolean online, TomatoUserDetails caller) {
        requireRiderRole(caller, "Only RIDER accounts can update rider availability");

        Rider rider = findRiderByUserIdOrThrow(caller.getUserId());
        rider.setOnlineStatus(online);
        Rider saved = riderRepository.saveAndFlush(rider);

        if (!online) {
            redisRepository.removeRider(saved.getId());
            if (eventPublisher != null) {
                eventPublisher.publishEvent(new RiderOfflineEvent(saved.getId(), clock.instant()));
            }
            return RiderProfileResponse.from(saved, false);
        }

        Boolean heartbeatAlive = lookupHeartbeatSafely(saved.getId());
        return RiderProfileResponse.from(saved, heartbeatAlive);
    }

    /**
     * Returns the authenticated rider's profile, capacity, and latest location snapshot.
     */
    @Transactional(readOnly = true)
    public RiderProfileResponse getMyProfile(TomatoUserDetails caller) {
        requireRiderRole(caller, "Only RIDER accounts can view their rider profile");

        Rider rider = findRiderByUserIdOrThrow(caller.getUserId());
        Boolean heartbeatAlive = lookupHeartbeatSafely(rider.getId());
        return RiderProfileResponse.from(rider, heartbeatAlive);
    }

    /**
     * Finds nearby active riders sorted ascending by distance (ADMIN only in M3).
     *
     * <p>Over-fetches from Redis GEO before cross-checking live heartbeat and PostgreSQL
     * availability/capacity so closer BUSY or stale riders do not hide eligible riders behind them.
     */
    @Transactional(readOnly = true)
    public List<NearbyRiderResponse> findNearbyRiders(
            double latitude,
            double longitude,
            double radiusKm,
            int limit,
            boolean availableOnly,
            TomatoUserDetails caller) {
        if (caller.getRole() != UserRole.ADMIN) {
            throw new ForbiddenException("Only ADMIN accounts can query nearby riders");
        }
        validateCoordinates(latitude, longitude);
        validateNearbyQuery(radiusKm, limit);

        int geoLimit = Math.min(Math.max(limit * 5, 50), MAX_GEO_FETCH_LIMIT);
        List<RiderLocationRedisRepository.NearbyGeoMatch> matches =
                redisRepository.findNearby(latitude, longitude, radiusKm, geoLimit);
        if (matches.isEmpty()) {
            return List.of();
        }

        List<UUID> candidateIds = matches.stream()
                .map(RiderLocationRedisRepository.NearbyGeoMatch::riderId)
                .toList();
        Map<UUID, Rider> ridersById = riderRepository.findAllById(candidateIds).stream()
                .collect(Collectors.toMap(Rider::getId, Function.identity()));

        List<NearbyRiderResponse> results = new ArrayList<>();
        for (RiderLocationRedisRepository.NearbyGeoMatch match : matches) {
            if (!match.heartbeatAlive()) {
                continue;
            }
            Rider rider = ridersById.get(match.riderId());
            if (rider == null) {
                continue;
            }
            if (availableOnly && !rider.hasAvailableCapacity()) {
                continue;
            }
            results.add(new NearbyRiderResponse(
                    rider.getId(),
                    rider.getUserId(),
                    match.latitude(),
                    match.longitude(),
                    match.distanceKm(),
                    rider.isOnline(),
                    rider.getAvailabilityStatus(),
                    rider.getActiveOrderCount(),
                    rider.getMaxCapacity(),
                    rider.hasAvailableCapacity(),
                    match.lastPingAt(),
                    match.heartbeatAlive()
            ));
            if (results.size() >= limit) {
                break;
            }
        }
        return results;
    }

    /**
     * Validates that latitude and longitude are finite numbers within valid WGS84 bounds.
     * Explicitly rejects {@code NaN}, {@code Infinity}, and {@code -Infinity}.
     */
    public static void validateCoordinates(double latitude, double longitude) {
        if (!Double.isFinite(latitude) || latitude < MIN_LATITUDE || latitude > MAX_LATITUDE) {
            throw new BadRequestException("latitude must be a finite number between -90 and 90");
        }
        if (!Double.isFinite(longitude) || longitude < MIN_LONGITUDE || longitude > MAX_LONGITUDE) {
            throw new BadRequestException("longitude must be a finite number between -180 and 180");
        }
    }

    /**
     * Validates radius and result limit for nearby rider queries.
     */
    public static void validateNearbyQuery(double radiusKm, int limit) {
        if (!Double.isFinite(radiusKm) || radiusKm <= 0.0 || radiusKm > MAX_RADIUS_KM) {
            throw new BadRequestException("radiusKm must be a finite number greater than 0 and at most 100");
        }
        if (limit <= 0 || limit > MAX_NEARBY_LIMIT) {
            throw new BadRequestException("limit must be between 1 and 100");
        }
    }

    private void requireRiderRole(TomatoUserDetails caller, String message) {
        if (caller.getRole() != UserRole.RIDER) {
            throw new ForbiddenException(message);
        }
    }

    private Rider findRiderByUserIdOrThrow(UUID userId) {
        return riderRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider profile not found for authenticated user"));
    }

    private Boolean lookupHeartbeatSafely(UUID riderId) {
        try {
            return redisRepository.getLocation(riderId)
                    .map(RiderLocationRedisRepository.RiderGeoLocation::heartbeatAlive)
                    .orElse(false);
        } catch (ServiceUnavailableException ex) {
            log.warn("Unable to read heartbeat status for rider {} from Redis: {}", riderId, ex.getMessage());
            return null;
        }
    }
}

