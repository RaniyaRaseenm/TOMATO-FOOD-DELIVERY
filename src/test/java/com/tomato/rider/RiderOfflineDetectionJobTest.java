package com.tomato.rider;

import com.tomato.common.exception.ServiceUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link RiderOfflineDetectionJob} and {@link RiderOfflineService}.
 */
@ExtendWith(MockitoExtension.class)
class RiderOfflineDetectionJobTest {

    private static final Instant NOW = Instant.parse("2026-12-24T04:05:00Z");
    private static final Instant CUTOFF = NOW.minusSeconds(60);

    @Mock
    private RiderRepository riderRepository;

    @Mock
    private RiderLocationRedisRepository redisRepository;

    private RiderOfflineService offlineService;
    private RiderOfflineDetectionJob job;

    @BeforeEach
    void setUp() {
        offlineService = new RiderOfflineService(riderRepository, redisRepository);
        job = new RiderOfflineDetectionJob(
                riderRepository, redisRepository, offlineService, 60L, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private Rider onlineRider(UUID riderId, Instant lastPingAt, int activeOrders) {
        Rider rider = new Rider(UUID.randomUUID(), 2);
        ReflectionTestUtils.setField(rider, "id", riderId);
        ReflectionTestUtils.setField(rider, "activeOrderCount", activeOrders);
        rider.recordLocationPing(12.9716, 77.5946, lastPingAt);
        return rider;
    }

    @Test
    void marksStaleRidersOfflineFromBothRedisAndPostgresAndPreservesLastKnownSnapshot() {
        UUID redisStaleId = UUID.randomUUID();
        UUID dbOnlyStaleId = UUID.randomUUID();
        Instant stalePing = NOW.minusSeconds(75);

        Rider redisRider = onlineRider(redisStaleId, stalePing, 1);
        Rider dbOnlyRider = onlineRider(dbOnlyStaleId, stalePing, 0);

        when(redisRepository.findStaleRiderIds(CUTOFF)).thenReturn(Set.of(redisStaleId));
        when(riderRepository.findByOnlineTrueAndLastPingAtBefore(CUTOFF)).thenReturn(List.of(dbOnlyRider));
        when(riderRepository.findById(redisStaleId)).thenReturn(Optional.of(redisRider));
        when(riderRepository.findById(dbOnlyStaleId)).thenReturn(Optional.of(dbOnlyRider));
        when(redisRepository.getLocation(any())).thenReturn(Optional.empty());

        int count = job.detectAndMarkOfflineRiders();

        assertThat(count).isEqualTo(2);
        assertThat(redisRider.isOnline()).isFalse();
        assertThat(redisRider.getAvailabilityStatus()).isEqualTo(RiderAvailabilityStatus.OFFLINE);
        // Active order count and last known coordinates must remain intact
        assertThat(redisRider.getActiveOrderCount()).isEqualTo(1);
        assertThat(redisRider.getLastLat()).isEqualTo(12.9716);
        assertThat(redisRider.getLastLng()).isEqualTo(77.5946);
        assertThat(redisRider.getLastPingAt()).isEqualTo(stalePing);

        verify(redisRepository).removeRider(redisStaleId);
        verify(redisRepository).removeRider(dbOnlyStaleId);
    }

    @Test
    void skipsRiderWhoReconnectedInPostgresOrRedisBeforeTransition() {
        UUID reconnectedInDbId = UUID.randomUUID();
        UUID reconnectedInRedisId = UUID.randomUUID();

        Rider dbReconnected = onlineRider(reconnectedInDbId, NOW.minusSeconds(5), 0);
        Rider redisReconnected = onlineRider(reconnectedInRedisId, NOW.minusSeconds(90), 0);

        when(riderRepository.findById(reconnectedInDbId)).thenReturn(Optional.of(dbReconnected));
        when(riderRepository.findById(reconnectedInRedisId)).thenReturn(Optional.of(redisReconnected));
        when(redisRepository.getLocation(reconnectedInRedisId)).thenReturn(Optional.of(
                new RiderLocationRedisRepository.RiderGeoLocation(
                        reconnectedInRedisId, 12.97, 77.59, NOW.minusSeconds(2), true)));

        assertThat(offlineService.markRiderOfflineIfStale(reconnectedInDbId, CUTOFF)).isFalse();
        assertThat(offlineService.markRiderOfflineIfStale(reconnectedInRedisId, CUTOFF)).isFalse();

        assertThat(dbReconnected.isOnline()).isTrue();
        assertThat(redisReconnected.isOnline()).isTrue();
        verify(riderRepository, never()).saveAndFlush(any());
        verify(redisRepository, never()).removeRider(any());
    }

    @Test
    void purgesOrphanedRedisEntryAndIsolatesPerRiderFailures() {
        UUID orphanId = UUID.randomUUID();
        UUID failingId = UUID.randomUUID();
        UUID healthyStaleId = UUID.randomUUID();

        Rider failingRider = onlineRider(failingId, NOW.minusSeconds(80), 0);
        Rider healthyStale = onlineRider(healthyStaleId, NOW.minusSeconds(80), 0);

        when(redisRepository.findStaleRiderIds(CUTOFF)).thenReturn(
                new java.util.LinkedHashSet<>(List.of(orphanId, failingId, healthyStaleId)));
        when(riderRepository.findByOnlineTrueAndLastPingAtBefore(CUTOFF)).thenReturn(List.of());
        when(riderRepository.findById(orphanId)).thenReturn(Optional.empty());
        when(riderRepository.findById(failingId)).thenReturn(Optional.of(failingRider));
        when(riderRepository.findById(healthyStaleId)).thenReturn(Optional.of(healthyStale));
        when(redisRepository.getLocation(any())).thenReturn(Optional.empty());
        doNothing().when(redisRepository).removeRider(orphanId);
        doThrow(new ServiceUnavailableException("redis blip")).when(redisRepository).removeRider(failingId);
        doNothing().when(redisRepository).removeRider(healthyStaleId);

        int count = job.detectAndMarkOfflineRiders();

        assertThat(count).isEqualTo(1);
        verify(redisRepository).removeRider(orphanId);
        verify(redisRepository).removeRider(healthyStaleId);
        assertThat(healthyStale.isOnline()).isFalse();
    }

    @Test
    void handlesRedisScanOutageWithoutCrashingSweep() {
        UUID staleId = UUID.randomUUID();
        Rider stale = onlineRider(staleId, NOW.minusSeconds(90), 0);

        when(redisRepository.findStaleRiderIds(CUTOFF)).thenThrow(new ServiceUnavailableException("redis down"));
        when(riderRepository.findByOnlineTrueAndLastPingAtBefore(CUTOFF)).thenReturn(List.of(stale));
        when(riderRepository.findById(staleId)).thenReturn(Optional.of(stale));
        when(redisRepository.getLocation(staleId)).thenThrow(new ServiceUnavailableException("redis down"));

        int count = job.detectAndMarkOfflineRiders();
        assertThat(count).isZero();
    }

    @Test
    void markRiderOfflineIfStalePropagatesRedisRemoveFailureSoTransactionRollsBack() {
        UUID riderId = UUID.randomUUID();
        Rider stale = onlineRider(riderId, NOW.minusSeconds(90), 0);

        when(riderRepository.findById(riderId)).thenReturn(Optional.of(stale));
        when(redisRepository.getLocation(riderId)).thenReturn(Optional.empty());
        doThrow(new ServiceUnavailableException("redis down")).when(redisRepository).removeRider(riderId);

        assertThatThrownBy(() -> offlineService.markRiderOfflineIfStale(riderId, CUTOFF))
                .isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void markRiderOfflineIfStalePublishesOfflineEventOnlyOnActiveTransition() {
        ApplicationEventPublisher publisher = org.mockito.Mockito.mock(ApplicationEventPublisher.class);
        RiderOfflineService publishingService =
                new RiderOfflineService(riderRepository, redisRepository, publisher);

        UUID staleId = UUID.randomUUID();
        UUID alreadyOfflineId = UUID.randomUUID();
        Rider stale = onlineRider(staleId, NOW.minusSeconds(90), 0);
        Rider alreadyOffline = onlineRider(alreadyOfflineId, NOW.minusSeconds(90), 0);
        alreadyOffline.markOffline();

        when(riderRepository.findById(staleId)).thenReturn(Optional.of(stale));
        when(riderRepository.findById(alreadyOfflineId)).thenReturn(Optional.of(alreadyOffline));
        when(redisRepository.getLocation(any())).thenReturn(Optional.empty());

        assertThat(publishingService.markRiderOfflineIfStale(staleId, CUTOFF)).isTrue();
        org.mockito.ArgumentCaptor<Object> eventCaptor = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue())
                .isInstanceOfSatisfying(RiderOfflineEvent.class,
                        roe -> assertThat(roe.riderId()).isEqualTo(staleId));

        org.mockito.Mockito.reset(publisher);
        assertThat(publishingService.markRiderOfflineIfStale(alreadyOfflineId, CUTOFF)).isFalse();
        verify(publisher, never()).publishEvent(any(Object.class));
    }
}

