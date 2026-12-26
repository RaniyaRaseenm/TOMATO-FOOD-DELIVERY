package com.tomato.rider;

import com.tomato.config.TomatoProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Live Redis integration test for {@link RiderLocationRedisRepository} against the local
 * Redis container ({@code localhost:6379}).
 *
 * <p>Uses unique random UUIDs per test and removes only those members in {@link #tearDown()},
 * never flushing or touching existing Redis keys.
 */
class RiderLocationRedisRepositoryIntegrationTest {

    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redisTemplate;
    private RiderLocationRedisRepository repository;
    private final List<UUID> createdRiderIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        String host = System.getProperty("test.redis.host", "localhost");
        int port = Integer.parseInt(System.getProperty("test.redis.port", "6379"));

        connectionFactory = new LettuceConnectionFactory(host, port);
        connectionFactory.afterPropertiesSet();

        redisTemplate = new StringRedisTemplate(connectionFactory);
        redisTemplate.afterPropertiesSet();

        TomatoProperties props = new TomatoProperties(
                new TomatoProperties.Jwt("secret-32-bytes-minimum-test-value!", 3600000),
                new TomatoProperties.Rider(2, 60),
                new TomatoProperties.Dispatch(30),
                new TomatoProperties.Payment("wh-secret", 300),
                new TomatoProperties.Ai("none", "", "", "")
        );
        repository = new RiderLocationRedisRepository(redisTemplate, props);
    }

    @AfterEach
    void tearDown() {
        for (UUID riderId : createdRiderIds) {
            try {
                repository.removeRider(riderId);
            } catch (RuntimeException ignored) {
                // Best-effort cleanup of test members only
            }
        }
        createdRiderIds.clear();
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    private UUID newTestRiderId() {
        UUID id = UUID.randomUUID();
        createdRiderIds.add(id);
        return id;
    }

    @Test
    void roundTripsKnownCityCoordinatesWithLngFirstAndFindsNearbySortedByDistance() {
        UUID nearRiderId = newTestRiderId();
        UUID midRiderId = newTestRiderId();
        UUID farRiderId = newTestRiderId();
        Instant now = Instant.now();

        // Bangalore coordinates: if (lat, lng) were swapped in GEOADD, distances would not match ~5 km
        double centerLat = 12.9716;
        double centerLng = 77.5946;

        repository.saveLocation(nearRiderId, 12.9750, 77.5980, now); // ~0.5 km from MG Road
        repository.saveLocation(midRiderId, 12.9784, 77.6408, now);  // ~5.0 km (Indiranagar)
        repository.saveLocation(farRiderId, 13.1986, 77.7066, now);  // ~28 km (Airport)

        Optional<RiderLocationRedisRepository.RiderGeoLocation> fetched = repository.getLocation(nearRiderId);
        assertThat(fetched).isPresent();
        assertThat(fetched.get().latitude()).isCloseTo(12.9750, within(0.001));
        assertThat(fetched.get().longitude()).isCloseTo(77.5980, within(0.001));
        assertThat(fetched.get().heartbeatAlive()).isTrue();
        assertThat(fetched.get().lastPingAt()).isNotNull();

        List<RiderLocationRedisRepository.NearbyGeoMatch> nearbyWithin8Km =
                repository.findNearby(centerLat, centerLng, 8.0, 20);

        List<UUID> returnedTestIds = nearbyWithin8Km.stream()
                .map(RiderLocationRedisRepository.NearbyGeoMatch::riderId)
                .filter(createdRiderIds::contains)
                .toList();

        assertThat(returnedTestIds).containsExactly(nearRiderId, midRiderId);
        assertThat(nearbyWithin8Km.stream()
                .filter(m -> m.riderId().equals(nearRiderId))
                .findFirst().orElseThrow().distanceKm()).isLessThan(1.0);
        assertThat(nearbyWithin8Km.stream()
                .filter(m -> m.riderId().equals(midRiderId))
                .findFirst().orElseThrow().distanceKm()).isBetween(4.0, 6.0);
    }

    @Test
    void detectsOnlyStaleRidersAndRemovesAllRedisKeysOnRemoveRider() {
        UUID staleRiderId = newTestRiderId();
        UUID freshRiderId = newTestRiderId();

        Instant now = Instant.now();
        Instant staleTimestamp = now.minusSeconds(120);
        Instant cutoff = now.minusSeconds(60);

        repository.saveLocation(staleRiderId, 12.9716, 77.5946, staleTimestamp);
        repository.saveLocation(freshRiderId, 12.9720, 77.5950, now);

        Set<UUID> staleIds = repository.findStaleRiderIds(cutoff);
        assertThat(staleIds).contains(staleRiderId);
        assertThat(staleIds).doesNotContain(freshRiderId);

        repository.removeRider(staleRiderId);

        assertThat(repository.getLocation(staleRiderId)).isEmpty();
        assertThat(repository.findStaleRiderIds(cutoff)).doesNotContain(staleRiderId);
        assertThat(redisTemplate.hasKey(RiderLocationRedisRepository.HEARTBEAT_KEY_PREFIX + staleRiderId))
                .isFalse();
        assertThat(repository.getLocation(freshRiderId)).isPresent();
    }
}

