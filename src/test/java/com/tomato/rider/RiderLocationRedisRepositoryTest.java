package com.tomato.rider;

import com.tomato.common.exception.ServiceUnavailableException;
import com.tomato.config.TomatoProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.GeoOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.domain.geo.GeoReference;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link RiderLocationRedisRepository} verifying (lng, lat) ordering and
 * consistent {@link ServiceUnavailableException} wrapping across all Redis operations.
 */
@ExtendWith(MockitoExtension.class)
class RiderLocationRedisRepositoryTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private GeoOperations<String, String> geoOps;
    @Mock
    private ZSetOperations<String, String> zSetOps;
    @Mock
    private ValueOperations<String, String> valueOps;

    private RiderLocationRedisRepository repository;

    @BeforeEach
    void setUp() {
        TomatoProperties props = new TomatoProperties(
                new TomatoProperties.Jwt("secret-32-bytes-minimum-test-value!", 3600000),
                new TomatoProperties.Rider(2, 60),
                new TomatoProperties.Dispatch(30),
                new TomatoProperties.Payment("wh-secret", 300),
                new TomatoProperties.Ai("none", "", "", "")
        );
        repository = new RiderLocationRedisRepository(redisTemplate, props);
    }

    @Test
    void saveLocationStoresLongitudeFirstThenLatitudeAndSets60sHeartbeatTtl() {
        UUID riderId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-24T04:00:00Z");

        when(redisTemplate.opsForGeo()).thenReturn(geoOps);
        when(redisTemplate.opsForZSet()).thenReturn(zSetOps);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        repository.saveLocation(riderId, 12.9716, 77.5946, now);

        ArgumentCaptor<Point> pointCaptor = ArgumentCaptor.forClass(Point.class);
        verify(geoOps).add(eq(RiderLocationRedisRepository.RIDERS_GEO_KEY), pointCaptor.capture(), eq(riderId.toString()));
        // Redis GEO requires X=longitude, Y=latitude
        assertThat(pointCaptor.getValue().getX()).isEqualTo(77.5946);
        assertThat(pointCaptor.getValue().getY()).isEqualTo(12.9716);

        verify(zSetOps).add(RiderLocationRedisRepository.RIDERS_LAST_PING_KEY, riderId.toString(), now.toEpochMilli());
        verify(valueOps).set(
                RiderLocationRedisRepository.HEARTBEAT_KEY_PREFIX + riderId,
                Long.toString(now.toEpochMilli()),
                Duration.ofSeconds(60));
    }

    @Test
    void allRepositoryOperationsWrapRedisFailuresAsServiceUnavailableException() {
        UUID riderId = UUID.randomUUID();
        Instant now = Instant.now();

        when(redisTemplate.opsForGeo()).thenReturn(geoOps);
        when(redisTemplate.opsForZSet()).thenReturn(zSetOps);
        when(geoOps.add(any(), any(Point.class), any())).thenThrow(new RedisConnectionFailureException("down"));
        when(geoOps.position(any(), any())).thenThrow(new RedisConnectionFailureException("down"));
        when(geoOps.search(any(), any(GeoReference.class), any(Distance.class), any(RedisGeoCommands.GeoSearchCommandArgs.class)))
                .thenThrow(new RedisConnectionFailureException("down"));
        when(zSetOps.rangeByScore(any(), eq(Double.NEGATIVE_INFINITY), any(Double.class)))
                .thenThrow(new RedisConnectionFailureException("down"));
        when(geoOps.remove(any(), any(String[].class))).thenThrow(new RedisConnectionFailureException("down"));

        assertThatThrownBy(() -> repository.saveLocation(riderId, 12.97, 77.59, now))
                .isInstanceOf(ServiceUnavailableException.class);
        assertThatThrownBy(() -> repository.getLocation(riderId))
                .isInstanceOf(ServiceUnavailableException.class);
        assertThatThrownBy(() -> repository.findNearby(12.97, 77.59, 5.0, 10))
                .isInstanceOf(ServiceUnavailableException.class);
        assertThatThrownBy(() -> repository.findStaleRiderIds(now))
                .isInstanceOf(ServiceUnavailableException.class);
        assertThatThrownBy(() -> repository.removeRider(riderId))
                .isInstanceOf(ServiceUnavailableException.class);
    }
}

