package com.tomato.dispatch;

import com.tomato.common.exception.ServiceUnavailableException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.order.PaymentStatus;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderLocationRedisRepository;
import com.tomato.rider.RiderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link DispatchEngine} covering nearest eligible rider selection,
 * payment gating, exclusions, radius expansion, Redis outage retries, and idempotency.
 */
@ExtendWith(MockitoExtension.class)
class DispatchEngineTest {

    private static final Instant NOW = Instant.parse("2026-12-24T04:30:00Z");

    @Mock private OrderRepository orderRepository;
    @Mock private RestaurantRepository restaurantRepository;
    @Mock private RiderRepository riderRepository;
    @Mock private RiderLocationRedisRepository redisRepository;
    @Mock private DispatchOfferRepository offerRepository;
    @Mock private DispatchJobRepository jobRepository;

    private DispatchEngine engine;

    @BeforeEach
    void setUp() {
        engine = new DispatchEngine(
                orderRepository, restaurantRepository, riderRepository, redisRepository,
                offerRepository, jobRepository,
                true, 30L, 60L, 5.0, 5.0, 20.0, 50, 10L, 60L,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private Order readyOrder(UUID orderId, UUID restaurantId, PaymentStatus paymentStatus, UUID assignedRiderId) {
        Order order = new Order(UUID.randomUUID(), restaurantId, "12 MG Rd", 12.97, 77.59, new BigDecimal("300.00"));
        ReflectionTestUtils.setField(order, "id", orderId);
        ReflectionTestUtils.setField(order, "status", OrderStatus.READY);
        ReflectionTestUtils.setField(order, "paymentStatus", paymentStatus);
        ReflectionTestUtils.setField(order, "assignedRiderId", assignedRiderId);
        return order;
    }

    private Restaurant restaurant(UUID restaurantId) {
        Restaurant r = new Restaurant(UUID.randomUUID(), "ABC Restaurant", "MG Rd", 12.9716, 77.5946, true);
        ReflectionTestUtils.setField(r, "id", restaurantId);
        return r;
    }

    private Rider rider(UUID riderId, int activeOrders, int maxCapacity, boolean online, Instant lastPingAt) {
        Rider r = new Rider(UUID.randomUUID(), maxCapacity);
        ReflectionTestUtils.setField(r, "id", riderId);
        ReflectionTestUtils.setField(r, "activeOrderCount", activeOrders);
        if (online) {
            r.recordLocationPing(12.972, 77.595, lastPingAt);
        } else {
            r.markOffline();
        }
        return r;
    }

    @Test
    void skipsBusyOfflineStaleFullAndExcludedRidersAndSelectsNextNearestEligible() {
        UUID orderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        UUID staleHbId = UUID.randomUUID();
        UUID excludedId = UUID.randomUUID();
        UUID busyId = UUID.randomUUID();
        UUID offlineId = UUID.randomUUID();
        UUID staleDbPingId = UUID.randomUUID();
        UUID eligibleAId = UUID.randomUUID();
        UUID eligibleBId = UUID.randomUUID();

        Order order = readyOrder(orderId, restId, PaymentStatus.SUCCEEDED, null);
        DispatchJob job = new DispatchJob(orderId, 5.0, NOW);

        Rider busy = rider(busyId, 2, 2, true, NOW);
        Rider offline = rider(offlineId, 0, 2, false, NOW);
        Rider staleDb = rider(staleDbPingId, 0, 2, true, NOW.minusSeconds(120));
        Rider eligibleA = rider(eligibleAId, 0, 2, true, NOW.minusSeconds(5));
        Rider eligibleB = rider(eligibleBId, 0, 2, true, NOW.minusSeconds(5));

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));
        when(offerRepository.findByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING)).thenReturn(Optional.empty());
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(restaurant(restId)));
        when(redisRepository.findNearby(12.9716, 77.5946, 5.0, 50)).thenReturn(List.of(
                new RiderLocationRedisRepository.NearbyGeoMatch(staleHbId, 12.97, 77.59, 0.1, NOW.minusSeconds(90), false),
                new RiderLocationRedisRepository.NearbyGeoMatch(excludedId, 12.97, 77.59, 0.2, NOW, true),
                new RiderLocationRedisRepository.NearbyGeoMatch(busyId, 12.97, 77.59, 0.5, NOW, true),
                new RiderLocationRedisRepository.NearbyGeoMatch(offlineId, 12.97, 77.59, 0.6, NOW, true),
                new RiderLocationRedisRepository.NearbyGeoMatch(staleDbPingId, 12.97, 77.59, 0.7, NOW, true),
                new RiderLocationRedisRepository.NearbyGeoMatch(eligibleAId, 12.97, 77.59, 1.0, NOW, true),
                new RiderLocationRedisRepository.NearbyGeoMatch(eligibleBId, 12.98, 77.60, 2.0, NOW, true)
        ));
        when(offerRepository.findRiderIdsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(Set.of(excludedId));
        when(riderRepository.findAllById(any())).thenReturn(List.of(busy, offline, staleDb, eligibleA, eligibleB));
        when(riderRepository.findByIdForUpdate(eligibleAId)).thenReturn(Optional.of(eligibleA));
        when(offerRepository.saveAndFlush(any(DispatchOffer.class))).thenAnswer(inv -> inv.getArgument(0));

        DispatchEngine.DispatchOutcome outcome = engine.attemptDispatch(orderId);

        assertThat(outcome).isEqualTo(DispatchEngine.DispatchOutcome.OFFER_CREATED);
        ArgumentCaptor<DispatchOffer> offerCaptor = ArgumentCaptor.forClass(DispatchOffer.class);
        verify(offerRepository).saveAndFlush(offerCaptor.capture());
        assertThat(offerCaptor.getValue().getRiderId()).isEqualTo(eligibleAId);
        assertThat(offerCaptor.getValue().getDistanceKm()).isEqualTo(1.0);
        assertThat(offerCaptor.getValue().getExpiresAt()).isEqualTo(NOW.plusSeconds(30));
        assertThat(job.getStatus()).isEqualTo(DispatchJobStatus.OFFERED);
    }

    @Test
    void refusesToDispatchUnpaidOrderOrAlreadyAssignedOrNonReadyOrder() {
        UUID orderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();

        // Unpaid
        Order unpaid = readyOrder(orderId, restId, PaymentStatus.PENDING, null);
        DispatchJob job1 = new DispatchJob(orderId, 5.0, NOW);
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(unpaid));
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job1));

        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.PAYMENT_NOT_SUCCEEDED);
        verify(offerRepository, never()).saveAndFlush(any());

        // Already assigned
        Order assigned = readyOrder(orderId, restId, PaymentStatus.SUCCEEDED, UUID.randomUUID());
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(assigned));
        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.ALREADY_ASSIGNED);
        assertThat(job1.getStatus()).isEqualTo(DispatchJobStatus.ASSIGNED);

        // Cancelled
        Order cancelled = readyOrder(orderId, restId, PaymentStatus.SUCCEEDED, null);
        ReflectionTestUtils.setField(cancelled, "status", OrderStatus.CANCELLED);
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(cancelled));
        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.INELIGIBLE);
        assertThat(job1.getStatus()).isEqualTo(DispatchJobStatus.CANCELLED);
    }

    @Test
    void returnsAlreadyOfferedWhenPendingOfferExistsOrUniqueIndexFires() {
        UUID orderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        Order order = readyOrder(orderId, restId, PaymentStatus.SUCCEEDED, null);
        DispatchJob job = new DispatchJob(orderId, 5.0, NOW);
        DispatchOffer existing = new DispatchOffer(orderId, UUID.randomUUID(), 1.0, NOW, NOW.plusSeconds(30));

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));
        when(offerRepository.findByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING))
                .thenReturn(Optional.of(existing));

        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.ALREADY_OFFERED);
        verify(offerRepository, never()).saveAndFlush(any());

        // Simulate race where unique index catches concurrent duplicate insert
        UUID riderId = UUID.randomUUID();
        Rider eligible = rider(riderId, 0, 2, true, NOW);
        when(offerRepository.findByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING)).thenReturn(Optional.empty());
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(restaurant(restId)));
        when(redisRepository.findNearby(12.9716, 77.5946, 5.0, 50)).thenReturn(List.of(
                new RiderLocationRedisRepository.NearbyGeoMatch(riderId, 12.97, 77.59, 1.0, NOW, true)));
        when(offerRepository.findRiderIdsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(Set.of());
        when(riderRepository.findAllById(any())).thenReturn(List.of(eligible));
        when(riderRepository.findByIdForUpdate(riderId)).thenReturn(Optional.of(eligible));
        when(offerRepository.saveAndFlush(any(DispatchOffer.class)))
                .thenThrow(new DataIntegrityViolationException("ux_dispatch_offers_one_pending_per_order"));

        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.ALREADY_OFFERED);
    }

    @Test
    void expandsRadiusWhenNoEligibleRiderFoundAndSchedulesRetryOnRedisOutage() {
        UUID orderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        Order order = readyOrder(orderId, restId, PaymentStatus.SUCCEEDED, null);
        DispatchJob job = new DispatchJob(orderId, 5.0, NOW);

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));
        when(offerRepository.findByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING)).thenReturn(Optional.empty());
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(restaurant(restId)));
        when(redisRepository.findNearby(12.9716, 77.5946, 5.0, 50)).thenReturn(List.of());

        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.WAITING_FOR_RIDER);
        assertThat(job.getStatus()).isEqualTo(DispatchJobStatus.WAITING_FOR_RIDER);
        assertThat(job.getCurrentRadiusKm()).isEqualTo(10.0);
        assertThat(job.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(10));

        // Redis outage on retry
        when(redisRepository.findNearby(12.9716, 77.5946, 10.0, 50))
                .thenThrow(new ServiceUnavailableException("redis down"));
        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.REDIS_UNAVAILABLE);
        assertThat(job.getLastError()).contains("Redis");
        assertThat(job.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(20));
    }

    @Test
    void fallsThroughToNextRiderIfNearestRiderBecomesUnavailableDuringLock() {
        UUID orderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        UUID riderAId = UUID.randomUUID();
        UUID riderBId = UUID.randomUUID();

        Order order = readyOrder(orderId, restId, PaymentStatus.SUCCEEDED, null);
        DispatchJob job = new DispatchJob(orderId, 5.0, NOW);

        Rider riderAInitiallyAvailable = rider(riderAId, 0, 2, true, NOW);
        Rider riderANowBusy = rider(riderAId, 2, 2, true, NOW);
        Rider riderB = rider(riderBId, 0, 2, true, NOW);

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));
        when(offerRepository.findByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING)).thenReturn(Optional.empty());
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(restaurant(restId)));
        when(redisRepository.findNearby(12.9716, 77.5946, 5.0, 50)).thenReturn(List.of(
                new RiderLocationRedisRepository.NearbyGeoMatch(riderAId, 12.97, 77.59, 0.5, NOW, true),
                new RiderLocationRedisRepository.NearbyGeoMatch(riderBId, 12.98, 77.60, 1.2, NOW, true)
        ));
        when(offerRepository.findRiderIdsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(Set.of());
        when(riderRepository.findAllById(any())).thenReturn(List.of(riderAInitiallyAvailable, riderB));
        when(riderRepository.findByIdForUpdate(riderAId)).thenReturn(Optional.of(riderANowBusy));
        when(riderRepository.findByIdForUpdate(riderBId)).thenReturn(Optional.of(riderB));
        when(offerRepository.saveAndFlush(any(DispatchOffer.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.OFFER_CREATED);
        ArgumentCaptor<DispatchOffer> captor = ArgumentCaptor.forClass(DispatchOffer.class);
        verify(offerRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getRiderId()).isEqualTo(riderBId);
    }

    @Test
    void reportsAccurateDiagnosticReasonWhenNearbyRidersAreStaleOrExcluded() {
        UUID orderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        UUID staleRiderId = UUID.randomUUID();
        UUID excludedRiderId = UUID.randomUUID();

        Order order = readyOrder(orderId, restId, PaymentStatus.SUCCEEDED, null);
        DispatchJob job = new DispatchJob(orderId, 20.0, NOW);

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));
        when(offerRepository.findByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING))
                .thenReturn(Optional.empty());
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(restaurant(restId)));

        // Case 1: 0 riders in Redis GEO
        when(redisRepository.findNearby(12.9716, 77.5946, 20.0, 50)).thenReturn(List.of());
        when(offerRepository.findRiderIdsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(Set.of());
        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.WAITING_FOR_RIDER);
        assertThat(job.getLastError()).isEqualTo("No eligible riders found within 20.0 km (0 in Redis GEO)");

        // Case 2: 2 riders in Redis GEO — 1 stale heartbeat, 1 excluded by prior EXPIRED/REJECTED offer
        when(redisRepository.findNearby(12.9716, 77.5946, 20.0, 50)).thenReturn(List.of(
                new RiderLocationRedisRepository.NearbyGeoMatch(staleRiderId, 12.97, 77.59, 1.0, NOW.minusSeconds(90), false),
                new RiderLocationRedisRepository.NearbyGeoMatch(excludedRiderId, 12.97, 77.59, 1.5, NOW, true)
        ));
        when(offerRepository.findRiderIdsByOrderIdAndStatusIn(eq(orderId), any()))
                .thenReturn(Set.of(excludedRiderId));
        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.WAITING_FOR_RIDER);
        assertThat(job.getLastError())
                .isEqualTo("No eligible riders found within 20.0 km (2 in Redis GEO, 1 stale heartbeat, 1 excluded by prior offers)");
        verify(offerRepository, never()).saveAndFlush(any());
    }

    @Test
    void usesPermanentExclusionsSeparatelyFromExpiredOfferCooldownAndCap() {
        UUID orderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        UUID permanentlyExcludedId = UUID.randomUUID();
        UUID expiredInCooldownId = UUID.randomUUID();
        UUID expiredEligibleId = UUID.randomUUID();

        Order order = readyOrder(orderId, restId, PaymentStatus.SUCCEEDED, null);
        DispatchJob job = new DispatchJob(orderId, 10.0, NOW);
        Rider eligibleRider = rider(expiredEligibleId, 0, 2, true, NOW.minusSeconds(5));

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));
        when(offerRepository.findByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING))
                .thenReturn(Optional.empty());
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(restaurant(restId)));
        when(redisRepository.findNearby(12.9716, 77.5946, 10.0, 50)).thenReturn(List.of(
                new RiderLocationRedisRepository.NearbyGeoMatch(permanentlyExcludedId, 12.97, 77.59, 1.0, NOW, true),
                new RiderLocationRedisRepository.NearbyGeoMatch(expiredInCooldownId, 12.97, 77.59, 2.0, NOW, true),
                new RiderLocationRedisRepository.NearbyGeoMatch(expiredEligibleId, 12.97, 77.59, 5.93, NOW, true)
        ));
        when(offerRepository.findRiderIdsByOrderIdAndStatusIn(orderId, DispatchEngine.PERMANENT_EXCLUDED_STATUSES))
                .thenReturn(Set.of(permanentlyExcludedId));
        when(offerRepository.findExcludedExpiredRiderIds(orderId, NOW.minusSeconds(120), 3L))
                .thenReturn(Set.of(expiredInCooldownId));
        when(riderRepository.findAllById(List.of(expiredEligibleId))).thenReturn(List.of(eligibleRider));
        when(riderRepository.findByIdForUpdate(expiredEligibleId)).thenReturn(Optional.of(eligibleRider));
        when(offerRepository.saveAndFlush(any(DispatchOffer.class))).thenAnswer(inv -> inv.getArgument(0));

        DispatchEngine.DispatchOutcome outcome = engine.attemptDispatch(orderId);

        assertThat(outcome).isEqualTo(DispatchEngine.DispatchOutcome.OFFER_CREATED);
        verify(offerRepository).findRiderIdsByOrderIdAndStatusIn(orderId, DispatchEngine.PERMANENT_EXCLUDED_STATUSES);
        assertThat(DispatchEngine.PERMANENT_EXCLUDED_STATUSES).containsExactlyInAnyOrder(
                DispatchOfferStatus.PENDING, DispatchOfferStatus.ACCEPTED, DispatchOfferStatus.REJECTED);
        verify(offerRepository).findExcludedExpiredRiderIds(orderId, NOW.minusSeconds(120), 3L);

        ArgumentCaptor<DispatchOffer> captor = ArgumentCaptor.forClass(DispatchOffer.class);
        verify(offerRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getRiderId()).isEqualTo(expiredEligibleId);
        assertThat(captor.getValue().getDistanceKm()).isEqualTo(5.93);
    }

    @Test
    void doesNotReofferExpiredClearedRiderIfNoLongerEligibleInPostgresOrHeartbeat() {
        UUID orderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();

        Order order = readyOrder(orderId, restId, PaymentStatus.SUCCEEDED, null);
        DispatchJob job = new DispatchJob(orderId, 10.0, NOW);
        Rider busyRider = rider(riderId, 2, 2, true, NOW);

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));
        when(offerRepository.findByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING))
                .thenReturn(Optional.empty());
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(restaurant(restId)));
        when(redisRepository.findNearby(12.9716, 77.5946, 10.0, 50)).thenReturn(List.of(
                new RiderLocationRedisRepository.NearbyGeoMatch(riderId, 12.97, 77.59, 5.93, NOW, true)
        ));
        when(offerRepository.findRiderIdsByOrderIdAndStatusIn(orderId, DispatchEngine.PERMANENT_EXCLUDED_STATUSES))
                .thenReturn(Set.of());
        when(offerRepository.findExcludedExpiredRiderIds(orderId, NOW.minusSeconds(120), 3L))
                .thenReturn(Set.of());
        when(riderRepository.findAllById(List.of(riderId))).thenReturn(List.of(busyRider));

        assertThat(engine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.WAITING_FOR_RIDER);
        verify(offerRepository, never()).saveAndFlush(any());
    }

    @Test
    void clampsMaxExpiredOffersPerRiderToAtLeastOneAndCooldownToNonNegative() {
        DispatchEngine legacyEngine = new DispatchEngine(
                orderRepository, restaurantRepository, riderRepository, redisRepository,
                offerRepository, jobRepository,
                true, 30L, 60L, 5.0, 5.0, 20.0, 50, 10L, 60L,
                -10L, 0,
                Clock.fixed(NOW, ZoneOffset.UTC));

        UUID orderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();

        Order order = readyOrder(orderId, restId, PaymentStatus.SUCCEEDED, null);
        DispatchJob job = new DispatchJob(orderId, 10.0, NOW);

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));
        when(offerRepository.findByOrderIdAndStatus(orderId, DispatchOfferStatus.PENDING))
                .thenReturn(Optional.empty());
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(restaurant(restId)));
        when(redisRepository.findNearby(12.9716, 77.5946, 10.0, 50)).thenReturn(List.of(
                new RiderLocationRedisRepository.NearbyGeoMatch(riderId, 12.97, 77.59, 5.93, NOW, true)
        ));
        when(offerRepository.findRiderIdsByOrderIdAndStatusIn(orderId, DispatchEngine.PERMANENT_EXCLUDED_STATUSES))
                .thenReturn(Set.of());
        when(offerRepository.findExcludedExpiredRiderIds(orderId, NOW, 1L))
                .thenReturn(Set.of(riderId));

        assertThat(legacyEngine.attemptDispatch(orderId)).isEqualTo(DispatchEngine.DispatchOutcome.WAITING_FOR_RIDER);
        verify(offerRepository).findExcludedExpiredRiderIds(orderId, NOW, 1L);
        verify(offerRepository, never()).saveAndFlush(any());
    }
}

