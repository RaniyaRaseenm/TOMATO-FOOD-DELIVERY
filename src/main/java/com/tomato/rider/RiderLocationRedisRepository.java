package com.tomato.rider;

import com.tomato.common.exception.ServiceUnavailableException;
import com.tomato.config.TomatoProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.data.redis.domain.geo.Metrics;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Redis GEO & heartbeat store for hot 5-second rider GPS pings (M3).
 *
 * <p>Redis data structures:
 * <ul>
 *   <li>{@code riders:geo} — GEO sorted set storing coordinates ({@code Point(lng, lat)} — lng first!).</li>
 *   <li>{@code riders:last_ping} — sorted set mapping {@code riderId -> epochMs} for O(log N + M) offline detection.</li>
 *   <li>{@code rider:heartbeat:<riderId>} — string key with TTL equal to the offline threshold (default 60s).</li>
 * </ul>
 */
@Repository
public class RiderLocationRedisRepository {

    public static final String RIDERS_GEO_KEY = "riders:geo";
    public static final String RIDERS_LAST_PING_KEY = "riders:last_ping";
    public static final String HEARTBEAT_KEY_PREFIX = "rider:heartbeat:";

    private static final Logger log = LoggerFactory.getLogger(RiderLocationRedisRepository.class);

    private final StringRedisTemplate redisTemplate;
    private final Duration heartbeatTtl;

    public RiderLocationRedisRepository(
            StringRedisTemplate redisTemplate,
            TomatoProperties properties) {
        this.redisTemplate = redisTemplate;
        this.heartbeatTtl = Duration.ofSeconds(properties.rider().offlineThresholdSeconds());
    }

    /**
     * Stores a rider's GPS coordinates in Redis GEO, updates their heartbeat TTL,
     * and refreshes their {@code last_ping} sorted-set score.
     */
    public void saveLocation(UUID riderId, double latitude, double longitude, Instant timestamp) {
        String member = riderId.toString();
        long epochMs = timestamp.toEpochMilli();
        try {
            // IMPORTANT: Redis GEO expects (longitude, latitude) — X=lng, Y=lat!
            redisTemplate.opsForGeo().add(RIDERS_GEO_KEY, new Point(longitude, latitude), member);
            redisTemplate.opsForZSet().add(RIDERS_LAST_PING_KEY, member, epochMs);
            redisTemplate.opsForValue().set(heartbeatKey(riderId), Long.toString(epochMs), heartbeatTtl);
        } catch (RuntimeException ex) {
            log.error("Failed to store rider {} location in Redis: {}", riderId, ex.getMessage());
            throw new ServiceUnavailableException("Location service (Redis) is temporarily unavailable");
        }
    }

    /**
     * Fetches a rider's latest coordinates and ping timestamp from Redis.
     */
    public Optional<RiderGeoLocation> getLocation(UUID riderId) {
        String member = riderId.toString();
        try {
            List<Point> positions = redisTemplate.opsForGeo().position(RIDERS_GEO_KEY, member);
            if (positions == null || positions.isEmpty() || positions.get(0) == null) {
                return Optional.empty();
            }
            Point point = positions.get(0);
            Double score = redisTemplate.opsForZSet().score(RIDERS_LAST_PING_KEY, member);
            Instant lastPingAt = score == null ? null : Instant.ofEpochMilli(score.longValue());
            boolean alive = Boolean.TRUE.equals(redisTemplate.hasKey(heartbeatKey(riderId)));
            return Optional.of(new RiderGeoLocation(riderId, point.getY(), point.getX(), lastPingAt, alive));
        } catch (RuntimeException ex) {
            log.warn("Failed to read rider {} location from Redis: {}", riderId, ex.getMessage());
            throw new ServiceUnavailableException("Location service (Redis) is temporarily unavailable");
        }
    }

    /**
     * Searches Redis GEO for riders within {@code radiusKm} sorted ascending by distance.
     */
    public List<NearbyGeoMatch> findNearby(double latitude, double longitude, double radiusKm, int limit) {
        try {
            GeoReference<String> center = GeoReference.fromCoordinate(longitude, latitude);
            Distance radius = new Distance(radiusKm, Metrics.KILOMETERS);
            RedisGeoCommands.GeoSearchCommandArgs args = RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs()
                    .includeCoordinates()
                    .includeDistance()
                    .sortAscending()
                    .limit(limit);

            GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                    redisTemplate.opsForGeo().search(RIDERS_GEO_KEY, center, radius, args);

            if (results == null || results.getContent().isEmpty()) {
                return List.of();
            }

            List<NearbyGeoMatch> matches = new ArrayList<>();
            for (GeoResult<RedisGeoCommands.GeoLocation<String>> result : results) {
                RedisGeoCommands.GeoLocation<String> content = result.getContent();
                if (content == null || content.getName() == null) {
                    continue;
                }
                UUID riderId;
                try {
                    riderId = UUID.fromString(content.getName());
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                Point point = content.getPoint();
                double distanceKm = result.getDistance() == null ? 0.0 : result.getDistance().getValue();
                boolean heartbeatAlive = Boolean.TRUE.equals(redisTemplate.hasKey(heartbeatKey(riderId)));
                Double score = redisTemplate.opsForZSet().score(RIDERS_LAST_PING_KEY, content.getName());
                Instant lastPingAt = score == null ? null : Instant.ofEpochMilli(score.longValue());

                if (point != null) {
                    matches.add(new NearbyGeoMatch(
                            riderId, point.getY(), point.getX(), distanceKm, lastPingAt, heartbeatAlive));
                }
            }
            return matches;
        } catch (RuntimeException ex) {
            log.error("Redis GEO search failed: {}", ex.getMessage());
            throw new ServiceUnavailableException("Location service (Redis) is temporarily unavailable");
        }
    }

    /**
     * Returns all rider IDs whose last recorded ping is older than {@code cutoff}.
     */
    public Set<UUID> findStaleRiderIds(Instant cutoff) {
        try {
            Set<String> rawIds = redisTemplate.opsForZSet().rangeByScore(
                    RIDERS_LAST_PING_KEY, Double.NEGATIVE_INFINITY, cutoff.toEpochMilli());
            if (rawIds == null || rawIds.isEmpty()) {
                return Set.of();
            }
            Set<UUID> riderIds = new LinkedHashSet<>();
            for (String raw : rawIds) {
                try {
                    riderIds.add(UUID.fromString(raw));
                } catch (IllegalArgumentException ignored) {
                    redisTemplate.opsForZSet().remove(RIDERS_LAST_PING_KEY, raw);
                }
            }
            return riderIds;
        } catch (RuntimeException ex) {
            log.error("Failed to query stale riders from Redis: {}", ex.getMessage());
            throw new ServiceUnavailableException("Location service (Redis) is temporarily unavailable");
        }
    }

    /**
     * Removes a rider from active Redis GEO, last-ping tracking, and heartbeat keys.
     */
    public void removeRider(UUID riderId) {
        String member = riderId.toString();
        try {
            redisTemplate.opsForGeo().remove(RIDERS_GEO_KEY, member);
            redisTemplate.opsForZSet().remove(RIDERS_LAST_PING_KEY, member);
            redisTemplate.delete(heartbeatKey(riderId));
        } catch (RuntimeException ex) {
            log.error("Failed to remove rider {} from Redis: {}", riderId, ex.getMessage());
            throw new ServiceUnavailableException("Location service (Redis) is temporarily unavailable");
        }
    }

    private String heartbeatKey(UUID riderId) {
        return HEARTBEAT_KEY_PREFIX + riderId;
    }

    public record RiderGeoLocation(
            UUID riderId,
            double latitude,
            double longitude,
            Instant lastPingAt,
            boolean heartbeatAlive
    ) {
    }

    public record NearbyGeoMatch(
            UUID riderId,
            double latitude,
            double longitude,
            double distanceKm,
            Instant lastPingAt,
            boolean heartbeatAlive
    ) {
    }
}

