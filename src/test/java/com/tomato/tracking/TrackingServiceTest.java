package com.tomato.tracking;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.common.exception.ServiceUnavailableException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderLocationRedisRepository;
import com.tomato.rider.RiderRepository;
import com.tomato.tracking.dto.TrackingSnapshotResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link TrackingService} covering ownership checks, unassigned orders,
 * live Redis GEO tracking, offline rider honesty, Redis outages, and terminal orders.
 */
@ExtendWith(MockitoExtension.class)
class TrackingServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T05:00:00Z");

    @Mock private OrderRepository orderRepository;
    @Mock private RestaurantRepository restaurantRepository;
    @Mock private RiderRepository riderRepository;
    @Mock private RiderLocationRedisRepository redisRepository;

    private SseEmitterRegistry emitterRegistry;
    private TrackingService trackingService;

    private UUID customerId, otherCustomerId, riderId, restaurantId, orderId;
    private TomatoUserDetails customer, otherCustomer, restaurantUser, riderUser, admin;

    @BeforeEach
    void setUp() {
        emitterRegistry = new SseEmitterRegistry(60_000, 10);
        trackingService = new TrackingService(
                orderRepository, restaurantRepository, riderRepository, redisRepository,
                new EtaCalculator(25.0, 1.3, 3), emitterRegistry,
                Clock.fixed(NOW, ZoneOffset.UTC));

        customerId = UUID.randomUUID();
        otherCustomerId = UUID.randomUUID();
        riderId = UUID.randomUUID();
        restaurantId = UUID.randomUUID();
        orderId = UUID.randomUUID();

        customer = new TomatoUserDetails(customerId, "c@tomato.local", "Cust", UserRole.CUSTOMER);
        otherCustomer = new TomatoUserDetails(otherCustomerId, "c2@tomato.local", "Other", UserRole.CUSTOMER);
        restaurantUser = new TomatoUserDetails(UUID.randomUUID(), "rest@tomato.local", "Rest", UserRole.RESTAURANT);
        riderUser = new TomatoUserDetails(UUID.randomUUID(), "r@tomato.local", "Rider", UserRole.RIDER);
        admin = new TomatoUserDetails(UUID.randomUUID(), "a@tomato.local", "Admin", UserRole.ADMIN);
    }

    private Order order(OrderStatus status, UUID assignedRiderId) {
        Order o = new Order(customerId, restaurantId, "Addr", 12.9784, 77.6408, new BigDecimal("200.00"));
        ReflectionTestUtils.setField(o, "id", orderId);
        ReflectionTestUtils.setField(o, "status", status);
        ReflectionTestUtils.setField(o, "assignedRiderId", assignedRiderId);
        ReflectionTestUtils.setField(o, "updatedAt", NOW);
        return o;
    }

    private Rider rider(boolean online, Double lat, Double lng) {
        Rider r = new Rider(UUID.randomUUID(), 2);
        ReflectionTestUtils.setField(r, "id", riderId);
        if (online && lat != null && lng != null) {
            r.recordLocationPing(lat, lng, NOW.minusSeconds(3));
        } else {
            ReflectionTestUtils.setField(r, "lastLat", lat);
            ReflectionTestUtils.setField(r, "lastLng", lng);
            ReflectionTestUtils.setField(r, "lastPingAt", NOW.minusSeconds(90));
            r.markOffline();
        }
        return r;
    }

    @Test
    void enforcesOwnershipAndAllowsAdmin() {
        Order o = order(OrderStatus.PLACED, null);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(o));

        assertThatThrownBy(() -> trackingService.getTrackingSnapshot(orderId, otherCustomer))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> trackingService.getTrackingSnapshot(orderId, restaurantUser))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> trackingService.getTrackingSnapshot(orderId, riderUser))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> trackingService.subscribe(orderId, otherCustomer))
                .isInstanceOf(ForbiddenException.class);

        assertThat(trackingService.getTrackingSnapshot(orderId, customer).orderId()).isEqualTo(orderId);
        assertThat(trackingService.getTrackingSnapshot(orderId, admin).orderId()).isEqualTo(orderId);

        when(orderRepository.findById(orderId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> trackingService.getTrackingSnapshot(orderId, admin))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void returnsHonestSnapshotForUnassignedAndLivePickedUpAndOfflineRider() {
        // Unassigned READY order -> no fabricated location or ETA
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order(OrderStatus.READY, null)));
        TrackingSnapshotResponse unassigned = trackingService.getTrackingSnapshot(orderId, customer);
        assertThat(unassigned.riderAssigned()).isFalse();
        assertThat(unassigned.riderLocation()).isNull();
        assertThat(unassigned.estimatedArrivalMinutes()).isNull();
        assertThat(unassigned.trackingAvailable()).isFalse();

        // Live PICKED_UP order using Redis GEO coords
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order(OrderStatus.PICKED_UP, riderId)));
        when(riderRepository.findById(riderId)).thenReturn(Optional.of(rider(true, 12.9716, 77.5946)));
        when(redisRepository.getLocation(riderId)).thenReturn(Optional.of(
                new RiderLocationRedisRepository.RiderGeoLocation(riderId, 12.9716, 77.5946, NOW.minusSeconds(2), true)));

        TrackingSnapshotResponse live = trackingService.getTrackingSnapshot(orderId, customer);
        assertThat(live.riderAssigned()).isTrue();
        assertThat(live.trackingAvailable()).isTrue();
        assertThat(live.riderOnline()).isTrue();
        assertThat(live.riderLocation().latitude()).isEqualTo(12.9716);
        assertThat(live.estimatedArrivalMinutes()).isEqualTo(16);

        // Offline rider -> shows last known coords, trackingAvailable=false, ETA=null
        when(riderRepository.findById(riderId)).thenReturn(Optional.of(rider(false, 12.9716, 77.5946)));
        when(redisRepository.getLocation(riderId)).thenReturn(Optional.empty());

        TrackingSnapshotResponse offline = trackingService.getTrackingSnapshot(orderId, customer);
        assertThat(offline.trackingAvailable()).isFalse();
        assertThat(offline.riderOnline()).isFalse();
        assertThat(offline.riderLocation().latitude()).isEqualTo(12.9716);
        assertThat(offline.estimatedArrivalMinutes()).isNull();
        assertThat(offline.message()).contains("offline");
    }

    @Test
    void handlesRedisOutageDeliveredCancelledAndSubscribeCleanup() {
        // Redis down falls back to PostgreSQL snapshot
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order(OrderStatus.PICKED_UP, riderId)));
        when(riderRepository.findById(riderId)).thenReturn(Optional.of(rider(true, 12.9716, 77.5946)));
        when(redisRepository.getLocation(riderId)).thenThrow(new ServiceUnavailableException("redis down"));

        TrackingSnapshotResponse fallback = trackingService.getTrackingSnapshot(orderId, customer);
        assertThat(fallback.riderLocation().latitude()).isEqualTo(12.9716);
        assertThat(fallback.trackingAvailable()).isTrue();
        assertThat(fallback.message()).contains("temporarily unavailable");

        // READY loads restaurant for ETA
        Restaurant rest = new Restaurant(UUID.randomUUID(), "ABC", "MG Rd", 12.9716, 77.5946, true);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order(OrderStatus.READY, riderId)));
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(rest));
        org.mockito.Mockito.doReturn(Optional.of(
                new RiderLocationRedisRepository.RiderGeoLocation(riderId, 12.9716, 77.5946, NOW, true)))
                .when(redisRepository).getLocation(riderId);
        assertThat(trackingService.getTrackingSnapshot(orderId, customer).estimatedArrivalMinutes()).isEqualTo(19);

        // Subscribe to DELIVERED completes immediately and leaves zero active emitters
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order(OrderStatus.DELIVERED, riderId)));
        SseEmitter deliveredEmitter = trackingService.subscribe(orderId, customer);
        assertThat(deliveredEmitter).isNotNull();
        assertThat(emitterRegistry.getActiveEmitterCount(orderId)).isZero();

        // CANCELLED snapshot has null ETA and trackingAvailable=false
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order(OrderStatus.CANCELLED, null)));
        TrackingSnapshotResponse cancelled = trackingService.getTrackingSnapshot(orderId, customer);
        assertThat(cancelled.estimatedArrivalMinutes()).isNull();
        assertThat(cancelled.trackingAvailable()).isFalse();
    }
}

