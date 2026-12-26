package com.tomato.rider;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.BadRequestException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.common.exception.ServiceUnavailableException;
import com.tomato.rider.dto.NearbyRiderResponse;
import com.tomato.rider.dto.RiderProfileResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link RiderService} covering coordinate validation, DB/Redis consistency,
 * reconnect behavior, capacity preservation, and nearby rider filtering (PDF Rider A/B/C scenario).
 */
@ExtendWith(MockitoExtension.class)
class RiderServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-24T04:00:00Z");

    @Mock
    private RiderRepository riderRepository;

    @Mock
    private RiderLocationRedisRepository redisRepository;

    private RiderService riderService;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        riderService = new RiderService(riderRepository, redisRepository, fixedClock);
    }

    private TomatoUserDetails caller(UUID userId, UserRole role) {
        return new TomatoUserDetails(userId, "u@tomato.local", "hash", role);
    }

    private Rider rider(UUID riderId, UUID userId, int maxCapacity, int activeOrders) {
        Rider rider = new Rider(userId, maxCapacity);
        ReflectionTestUtils.setField(rider, "id", riderId);
        ReflectionTestUtils.setField(rider, "activeOrderCount", activeOrders);
        return rider;
    }

    @Test
    void updateLocationFlushesPostgresBeforeWritingRedisAndHandlesReconnect() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Rider existing = rider(riderId, userId, 2, 0);
        // Rider starts offline (simulating reconnect after 60s timeout)
        assertThat(existing.isOnline()).isFalse();
        assertThat(existing.getAvailabilityStatus()).isEqualTo(RiderAvailabilityStatus.OFFLINE);

        when(riderRepository.findByUserId(userId)).thenReturn(Optional.of(existing));
        when(riderRepository.saveAndFlush(existing)).thenReturn(existing);

        RiderProfileResponse response = riderService.updateLocation(12.9716, 77.5946, caller(userId, UserRole.RIDER));

        InOrder order = inOrder(riderRepository, redisRepository);
        order.verify(riderRepository).saveAndFlush(existing);
        order.verify(redisRepository).saveLocation(riderId, 12.9716, 77.5946, FIXED_NOW);

        assertThat(response.riderId()).isEqualTo(riderId);
        assertThat(response.userId()).isEqualTo(userId);
        assertThat(response.online()).isTrue();
        assertThat(response.availabilityStatus()).isEqualTo(RiderAvailabilityStatus.AVAILABLE);
        assertThat(response.hasAvailableCapacity()).isTrue();
        assertThat(response.lastLatitude()).isEqualTo(12.9716);
        assertThat(response.lastLongitude()).isEqualTo(77.5946);
        assertThat(response.lastPingAt()).isEqualTo(FIXED_NOW);
        assertThat(response.heartbeatAlive()).isTrue();
    }

    @Test
    void updateLocationKeepsBusyStatusWhenRiderAtMaxCapacityReconnects() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Rider fullRider = rider(riderId, userId, 2, 2);
        fullRider.markOffline();

        when(riderRepository.findByUserId(userId)).thenReturn(Optional.of(fullRider));
        when(riderRepository.saveAndFlush(fullRider)).thenReturn(fullRider);

        RiderProfileResponse response = riderService.updateLocation(12.97, 77.59, caller(userId, UserRole.RIDER));

        assertThat(response.online()).isTrue();
        assertThat(response.availabilityStatus()).isEqualTo(RiderAvailabilityStatus.BUSY);
        assertThat(response.hasAvailableCapacity()).isFalse();
    }

    @Test
    void updateLocationDoesNotWriteRedisWhenPostgresSaveFails() {
        UUID userId = UUID.randomUUID();
        Rider existing = rider(UUID.randomUUID(), userId, 2, 0);

        when(riderRepository.findByUserId(userId)).thenReturn(Optional.of(existing));
        when(riderRepository.saveAndFlush(existing)).thenThrow(new OptimisticLockingFailureException("stale version"));

        assertThatThrownBy(() -> riderService.updateLocation(12.97, 77.59, caller(userId, UserRole.RIDER)))
                .isInstanceOf(OptimisticLockingFailureException.class);

        verify(redisRepository, never()).saveLocation(any(), any(Double.class), any(Double.class), any());
    }

    @Test
    void updateLocationPropagatesServiceUnavailableWhenRedisFailsSoTransactionRollsBack() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Rider existing = rider(riderId, userId, 2, 0);

        when(riderRepository.findByUserId(userId)).thenReturn(Optional.of(existing));
        when(riderRepository.saveAndFlush(existing)).thenReturn(existing);
        doThrow(new ServiceUnavailableException("Location service (Redis) is temporarily unavailable"))
                .when(redisRepository).saveLocation(riderId, 12.97, 77.59, FIXED_NOW);

        assertThatThrownBy(() -> riderService.updateLocation(12.97, 77.59, caller(userId, UserRole.RIDER)))
                .isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void updateLocationRejectsInvalidNaNAndInfiniteCoordinatesWithoutTouchingStores() {
        TomatoUserDetails riderCaller = caller(UUID.randomUUID(), UserRole.RIDER);

        double[][] invalidCoords = {
                {Double.NaN, 77.59},
                {12.97, Double.NaN},
                {Double.POSITIVE_INFINITY, 77.59},
                {12.97, Double.NEGATIVE_INFINITY},
                {90.0001, 77.59},
                {-90.0001, 77.59},
                {12.97, 180.0001},
                {12.97, -180.0001}
        };

        for (double[] pair : invalidCoords) {
            assertThatThrownBy(() -> riderService.updateLocation(pair[0], pair[1], riderCaller))
                    .isInstanceOf(BadRequestException.class);
        }

        verify(riderRepository, never()).findByUserId(any());
        verify(redisRepository, never()).saveLocation(any(), any(Double.class), any(Double.class), any());
    }

    @Test
    void updateAvailabilityOfflineRemovesFromRedisAndOnlinePreservesCapacityRule() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Rider busyRider = rider(riderId, userId, 2, 2);

        when(riderRepository.findByUserId(userId)).thenReturn(Optional.of(busyRider));
        when(riderRepository.saveAndFlush(busyRider)).thenReturn(busyRider);

        RiderProfileResponse offline = riderService.updateAvailability(false, caller(userId, UserRole.RIDER));
        assertThat(offline.online()).isFalse();
        assertThat(offline.availabilityStatus()).isEqualTo(RiderAvailabilityStatus.OFFLINE);
        assertThat(offline.heartbeatAlive()).isFalse();
        verify(redisRepository).removeRider(riderId);

        when(redisRepository.getLocation(riderId)).thenReturn(Optional.empty());
        RiderProfileResponse online = riderService.updateAvailability(true, caller(userId, UserRole.RIDER));
        assertThat(online.online()).isTrue();
        assertThat(online.availabilityStatus()).isEqualTo(RiderAvailabilityStatus.BUSY);
        assertThat(online.heartbeatAlive()).isFalse();
    }

    @Test
    void updateAvailabilityOfflinePropagatesRedisFailureSoTransactionRollsBack() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Rider existing = rider(riderId, userId, 2, 0);
        existing.recordLocationPing(12.97, 77.59, FIXED_NOW);

        when(riderRepository.findByUserId(userId)).thenReturn(Optional.of(existing));
        when(riderRepository.saveAndFlush(existing)).thenReturn(existing);
        doThrow(new ServiceUnavailableException("redis down")).when(redisRepository).removeRider(riderId);

        assertThatThrownBy(() -> riderService.updateAvailability(false, caller(userId, UserRole.RIDER)))
                .isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void getMyProfileResolvesFromJwtUserIdAndGracefullyHandlesRedisOutage() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Rider existing = rider(riderId, userId, 2, 0);
        existing.recordLocationPing(12.97, 77.59, FIXED_NOW);

        when(riderRepository.findByUserId(userId)).thenReturn(Optional.of(existing));
        when(redisRepository.getLocation(riderId)).thenThrow(new ServiceUnavailableException("redis down"));

        RiderProfileResponse profile = riderService.getMyProfile(caller(userId, UserRole.RIDER));
        assertThat(profile.riderId()).isEqualTo(riderId);
        assertThat(profile.online()).isTrue();
        assertThat(profile.heartbeatAlive()).isNull();
    }

    @Test
    void getMyProfileThrows404WhenRiderRowMissing() {
        UUID userId = UUID.randomUUID();
        when(riderRepository.findByUserId(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> riderService.getMyProfile(caller(userId, UserRole.RIDER)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void findNearbyRidersSkipsStaleAndBusyRidersWhenOverFetchingForLimitOne() {
        UUID staleId = UUID.randomUUID();
        UUID riderCId = UUID.randomUUID();
        UUID riderAId = UUID.randomUUID();
        UUID riderBId = UUID.randomUUID();

        Rider riderC = rider(riderCId, UUID.randomUUID(), 2, 2);
        riderC.recordLocationPing(12.972, 77.595, FIXED_NOW); // BUSY (0.5 km)

        Rider riderA = rider(riderAId, UUID.randomUUID(), 2, 0);
        riderA.recordLocationPing(12.975, 77.600, FIXED_NOW); // AVAILABLE (1.0 km)

        Rider riderB = rider(riderBId, UUID.randomUUID(), 2, 0);
        riderB.recordLocationPing(12.980, 77.610, FIXED_NOW); // AVAILABLE (2.0 km)

        when(redisRepository.findNearby(eq(12.9716), eq(77.5946), eq(5.0), eq(50)))
                .thenReturn(List.of(
                        new RiderLocationRedisRepository.NearbyGeoMatch(staleId, 12.9717, 77.5947, 0.2, FIXED_NOW.minusSeconds(90), false),
                        new RiderLocationRedisRepository.NearbyGeoMatch(riderCId, 12.972, 77.595, 0.5, FIXED_NOW, true),
                        new RiderLocationRedisRepository.NearbyGeoMatch(riderAId, 12.975, 77.600, 1.0, FIXED_NOW, true),
                        new RiderLocationRedisRepository.NearbyGeoMatch(riderBId, 12.980, 77.610, 2.0, FIXED_NOW, true)
                ));
        when(riderRepository.findAllById(List.of(staleId, riderCId, riderAId, riderBId)))
                .thenReturn(List.of(riderC, riderA, riderB));

        List<NearbyRiderResponse> result = riderService.findNearbyRiders(
                12.9716, 77.5946, 5.0, 1, true, caller(UUID.randomUUID(), UserRole.ADMIN));

        assertThat(result).hasSize(1);
        assertThat(result.get(0).riderId()).isEqualTo(riderAId);
        assertThat(result.get(0).distanceKm()).isEqualTo(1.0);
        assertThat(result.get(0).availabilityStatus()).isEqualTo(RiderAvailabilityStatus.AVAILABLE);
    }

    @Test
    void findNearbyRidersIncludesBusyRidersWhenAvailableOnlyIsFalse() {
        UUID riderCId = UUID.randomUUID();
        UUID riderAId = UUID.randomUUID();

        Rider riderC = rider(riderCId, UUID.randomUUID(), 2, 2);
        riderC.recordLocationPing(12.972, 77.595, FIXED_NOW);
        Rider riderA = rider(riderAId, UUID.randomUUID(), 2, 0);
        riderA.recordLocationPing(12.975, 77.600, FIXED_NOW);

        when(redisRepository.findNearby(12.9716, 77.5946, 5.0, 50)).thenReturn(List.of(
                new RiderLocationRedisRepository.NearbyGeoMatch(riderCId, 12.972, 77.595, 0.5, FIXED_NOW, true),
                new RiderLocationRedisRepository.NearbyGeoMatch(riderAId, 12.975, 77.600, 1.0, FIXED_NOW, true)
        ));
        when(riderRepository.findAllById(List.of(riderCId, riderAId))).thenReturn(List.of(riderC, riderA));

        List<NearbyRiderResponse> result = riderService.findNearbyRiders(
                12.9716, 77.5946, 5.0, 10, false, caller(UUID.randomUUID(), UserRole.ADMIN));

        assertThat(result).extracting(NearbyRiderResponse::riderId).containsExactly(riderCId, riderAId);
    }

    @Test
    void findNearbyRidersEnforcesAdminRoleAndValidatesRadiusAndLimit() {
        assertThatThrownBy(() -> riderService.findNearbyRiders(
                12.97, 77.59, 5.0, 10, true, caller(UUID.randomUUID(), UserRole.RIDER)))
                .isInstanceOf(ForbiddenException.class);

        TomatoUserDetails admin = caller(UUID.randomUUID(), UserRole.ADMIN);
        assertThatThrownBy(() -> riderService.findNearbyRiders(12.97, 77.59, 0.0, 10, true, admin))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> riderService.findNearbyRiders(12.97, 77.59, Double.NaN, 10, true, admin))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> riderService.findNearbyRiders(12.97, 77.59, 101.0, 10, true, admin))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> riderService.findNearbyRiders(12.97, 77.59, 5.0, 0, true, admin))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> riderService.findNearbyRiders(12.97, 77.59, 5.0, 101, true, admin))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> riderService.findNearbyRiders(Double.POSITIVE_INFINITY, 77.59, 5.0, 10, true, admin))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void publishesRiderLocationAndOfflineEventsOnlyWhenStoresSucceed() {
        ApplicationEventPublisher publisher = org.mockito.Mockito.mock(ApplicationEventPublisher.class);
        RiderService publishingService = new RiderService(
                riderRepository, redisRepository, publisher, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Rider existing = rider(riderId, userId, 2, 0);

        when(riderRepository.findByUserId(userId)).thenReturn(Optional.of(existing));
        when(riderRepository.saveAndFlush(existing)).thenReturn(existing);

        publishingService.updateLocation(12.9716, 77.5946, caller(userId, UserRole.RIDER));
        verify(publisher).publishEvent(new RiderLocationUpdatedEvent(riderId, 12.9716, 77.5946, FIXED_NOW));

        publishingService.updateAvailability(false, caller(userId, UserRole.RIDER));
        verify(publisher).publishEvent(new RiderOfflineEvent(riderId, FIXED_NOW));

        // Online toggle does NOT emit RiderOfflineEvent
        publishingService.updateAvailability(true, caller(userId, UserRole.RIDER));
        verify(publisher, org.mockito.Mockito.times(1)).publishEvent(any(RiderOfflineEvent.class));

        // Redis failure rolls back before event publishing
        org.mockito.Mockito.reset(publisher);
        doThrow(new ServiceUnavailableException("redis down"))
                .when(redisRepository).saveLocation(riderId, 12.98, 77.60, FIXED_NOW);
        assertThatThrownBy(() -> publishingService.updateLocation(12.98, 77.60, caller(userId, UserRole.RIDER)))
                .isInstanceOf(ServiceUnavailableException.class);
        verify(publisher, never()).publishEvent(any());
    }
}

