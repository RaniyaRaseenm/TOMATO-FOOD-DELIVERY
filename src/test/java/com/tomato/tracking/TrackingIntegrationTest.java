package com.tomato.tracking;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.User;
import com.tomato.auth.UserRepository;
import com.tomato.auth.UserRole;
import com.tomato.dispatch.DispatchJob;
import com.tomato.dispatch.DispatchJobRepository;
import com.tomato.dispatch.DispatchOffer;
import com.tomato.dispatch.DispatchOfferRepository;
import com.tomato.dispatch.DispatchOfferService;
import com.tomato.dispatch.DispatchOfferStatus;
import com.tomato.dispatch.dto.DispatchOfferResponse;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderService;
import com.tomato.order.OrderStatus;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderLocationRedisRepository;
import com.tomato.rider.RiderRepository;
import com.tomato.rider.RiderService;
import com.tomato.tracking.dto.TrackingSnapshotResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for M5 against real PostgreSQL ({@code localhost:5432}) and Redis ({@code localhost:6379}).
 */
@SpringBootTest(properties = {
        "tomato.seed.enabled=false",
        "tomato.dispatch.stream-enabled=false",
        "tomato.dispatch.recovery-interval-ms=600000",
        "tomato.dispatch.stream-poll-interval-ms=600000",
        "tomato.rider.offline-check-interval-ms=600000",
        "tomato.tracking.pubsub-enabled=false"
})
class TrackingIntegrationTest {

    @Autowired private UserRepository userRepository;
    @Autowired private RestaurantRepository restaurantRepository;
    @Autowired private RiderRepository riderRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderService orderService;
    @Autowired private RiderService riderService;
    @Autowired private RiderLocationRedisRepository redisRepository;
    @Autowired private TrackingService trackingService;
    @Autowired private SseEmitterRegistry emitterRegistry;
    @Autowired private DispatchOfferService dispatchOfferService;
    @Autowired private DispatchOfferRepository dispatchOfferRepository;
    @Autowired private DispatchJobRepository dispatchJobRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final List<UUID> orderIds = new ArrayList<>();
    private final List<UUID> restaurantIds = new ArrayList<>();
    private final List<UUID> riderIds = new ArrayList<>();
    private final List<UUID> userIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID riderId : riderIds) {
            try {
                redisRepository.removeRider(riderId);
            } catch (RuntimeException ignored) {
            }
        }
        for (UUID orderId : orderIds) {
            jdbcTemplate.update("DELETE FROM dispatch_offers WHERE order_id = ?", orderId);
            jdbcTemplate.update("DELETE FROM dispatch_jobs WHERE order_id = ?", orderId);
            jdbcTemplate.update("DELETE FROM order_status_history WHERE order_id = ?", orderId);
            jdbcTemplate.update("DELETE FROM orders WHERE id = ?", orderId);
        }
        for (UUID restId : restaurantIds) {
            jdbcTemplate.update("DELETE FROM restaurants WHERE id = ?", restId);
        }
        for (UUID riderId : riderIds) {
            jdbcTemplate.update("DELETE FROM riders WHERE id = ?", riderId);
        }
        for (UUID userId : userIds) {
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
        }
        orderIds.clear();
        restaurantIds.clear();
        riderIds.clear();
        userIds.clear();
    }

    private User createUser(String prefix, UserRole role) {
        User u = userRepository.save(new User(
                prefix + "." + UUID.randomUUID() + "@m5test.local", "hash", prefix, role));
        userIds.add(u.getId());
        return u;
    }

    private TomatoUserDetails principal(User u) {
        return new TomatoUserDetails(u.getId(), u.getEmail(), u.getFullName(), u.getRole());
    }

    @Test
    void tracksLiveLocationUpdatesOfflineTransitionAndTerminalCloseAcrossRealStores() {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User riderUser = createUser("rider", UserRole.RIDER);

        Restaurant rest = restaurantRepository.save(new Restaurant(
                owner.getId(), "M5 Kitchen", "MG Rd", 12.9716, 77.5946, true));
        restaurantIds.add(rest.getId());

        Rider rider = riderRepository.save(new Rider(riderUser.getId(), 2));
        riderIds.add(rider.getId());

        Order order = new Order(cust.getId(), rest.getId(), "Indiranagar", 12.9784, 77.6408, new BigDecimal("250.00"));
        ReflectionTestUtils.setField(order, "status", OrderStatus.PICKED_UP);
        ReflectionTestUtils.setField(order, "assignedRiderId", rider.getId());
        order = orderRepository.save(order);
        orderIds.add(order.getId());

        // Rider sends GPS ping -> live snapshot reflects real Redis coordinates & computed ETA
        riderService.updateLocation(12.9716, 77.5946, principal(riderUser));
        TrackingSnapshotResponse snap1 = trackingService.getTrackingSnapshot(order.getId(), principal(cust));
        assertThat(snap1.trackingAvailable()).isTrue();
        assertThat(snap1.riderLocation().latitude()).isBetween(12.970, 12.973);
        assertThat(snap1.estimatedArrivalMinutes()).isEqualTo(16);

        // Rider moves closer -> ETA decreases
        riderService.updateLocation(12.9760, 77.6250, principal(riderUser));
        TrackingSnapshotResponse snap2 = trackingService.getTrackingSnapshot(order.getId(), principal(cust));
        assertThat(snap2.estimatedArrivalMinutes()).isLessThan(snap1.estimatedArrivalMinutes());

        // Open SSE stream for customer (reconnect reads fresh snapshot)
        SseEmitter emitter = trackingService.subscribe(order.getId(), principal(cust));
        assertThat(emitter).isNotNull();
        assertThat(emitterRegistry.getActiveEmitterCount(order.getId())).isEqualTo(1);

        // Rider goes offline -> snapshot honestly flags tracking unavailable & ETA null
        riderService.updateAvailability(false, principal(riderUser));
        TrackingSnapshotResponse offlineSnap = trackingService.getTrackingSnapshot(order.getId(), principal(cust));
        assertThat(offlineSnap.trackingAvailable()).isFalse();
        assertThat(offlineSnap.estimatedArrivalMinutes()).isNull();
        assertThat(offlineSnap.riderOnline()).isFalse();

        // Delivering the order closes the active SSE emitter cleanly
        orderService.markDelivered(order.getId(), principal(riderUser));
        TrackingSnapshotResponse deliveredSnap = trackingService.getTrackingSnapshot(order.getId(), principal(cust));
        assertThat(deliveredSnap.orderStatus()).isEqualTo(OrderStatus.DELIVERED);
        assertThat(deliveredSnap.estimatedArrivalMinutes()).isZero();
        assertThat(emitterRegistry.getActiveEmitterCount(order.getId())).isZero();
    }

    @Test
    void acceptOfferImmediatelyPublishesOrderStatusUpdatedSseWithRiderAssignedTrue() throws Exception {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User riderUser = createUser("rider", UserRole.RIDER);

        Restaurant rest = restaurantRepository.save(new Restaurant(
                owner.getId(), "M5 Accept SSE Kitchen", "MG Rd", 12.9716, 77.5946, true));
        restaurantIds.add(rest.getId());

        Rider rider = riderRepository.save(new Rider(riderUser.getId(), 2));
        riderIds.add(rider.getId());

        // Rider online with distinct live GPS coordinates so we can verify the snapshot resolves this rider
        riderService.updateLocation(12.9725, 77.5960, principal(riderUser));

        Order order = new Order(cust.getId(), rest.getId(), "Indiranagar", 12.9784, 77.6408, new BigDecimal("250.00"));
        ReflectionTestUtils.setField(order, "status", OrderStatus.READY);
        order = orderRepository.save(order);
        jdbcTemplate.update("UPDATE orders SET payment_status = 'SUCCEEDED' WHERE id = ?", order.getId());
        orderIds.add(order.getId());
        UUID orderId = order.getId();

        Instant now = Instant.now();
        dispatchJobRepository.save(new DispatchJob(orderId, 5.0, now));
        DispatchOffer offer = dispatchOfferRepository.save(
                new DispatchOffer(orderId, rider.getId(), 0.2, now, now.plusSeconds(30)));

        // Register a recording SSE emitter on the real registry before offer acceptance
        List<TrackingSnapshotResponse> statusSnapshots = new CopyOnWriteArrayList<>();
        SseEmitter recorder = new SseEmitter(60_000L) {
            @Override
            public void send(SseEventBuilder builder) {
                Set<ResponseBodyEmitter.DataWithMediaType> parts = builder.build();
                boolean isOrderStatusUpdated = false;
                TrackingSnapshotResponse snapshot = null;
                for (ResponseBodyEmitter.DataWithMediaType part : parts) {
                    Object data = part.getData();
                    if (data instanceof String text && text.contains("event:order-status-updated")) {
                        isOrderStatusUpdated = true;
                    } else if (data instanceof TrackingSnapshotResponse s) {
                        snapshot = s;
                    }
                }
                if (isOrderStatusUpdated && snapshot != null) {
                    statusSnapshots.add(snapshot);
                }
            }
        };

        SseEmitter placeholder = emitterRegistry.register(orderId);
        @SuppressWarnings("unchecked")
        var map = (java.util.Map<UUID, CopyOnWriteArrayList<?>>)
                ReflectionTestUtils.getField(emitterRegistry, "emittersByOrder");
        assertThat(map).containsKey(orderId);
        emitterRegistry.removeEmitter(orderId, placeholder);

        Class<?> entryClass = Class.forName("com.tomato.tracking.SseEmitterRegistry$EmitterEntry");
        var ctor = entryClass.getDeclaredConstructor(SseEmitter.class, AtomicBoolean.class);
        ctor.setAccessible(true);
        @SuppressWarnings("unchecked")
        var bucket = (CopyOnWriteArrayList<Object>)
                map.computeIfAbsent(orderId, ignored -> new CopyOnWriteArrayList<>());
        bucket.add(ctor.newInstance(recorder, new AtomicBoolean(false)));

        try {
            DispatchOfferResponse accepted = dispatchOfferService.acceptOffer(offer.getId(), principal(riderUser));
            assertThat(accepted.status()).isEqualTo(DispatchOfferStatus.ACCEPTED);
            assertThat(accepted.riderId()).isEqualTo(rider.getId());

            // Verify authoritative DB state holds the accepted rider
            Order reloaded = orderRepository.findById(orderId).orElseThrow();
            assertThat(reloaded.getAssignedRiderId()).isEqualTo(rider.getId());

            // Verify the immediate AFTER_COMMIT order-status-updated SSE snapshot reports riderAssigned=true
            assertThat(statusSnapshots).hasSize(1);
            TrackingSnapshotResponse snapshot = statusSnapshots.get(0);
            assertThat(snapshot.orderId()).isEqualTo(orderId);
            assertThat(snapshot.orderStatus()).isEqualTo(OrderStatus.READY);
            assertThat(snapshot.riderAssigned()).isTrue();
            assertThat(snapshot.trackingAvailable()).isTrue();
            assertThat(snapshot.estimatedArrivalMinutes()).isNotNull().isPositive();
            assertThat(snapshot.message()).doesNotContain("waiting for rider assignment");
            assertThat(snapshot.riderLocation()).isNotNull();
            assertThat(snapshot.riderLocation().latitude()).isBetween(12.971, 12.974);
            assertThat(snapshot.riderLocation().longitude()).isBetween(77.595, 77.597);
        } finally {
            emitterRegistry.removeEmitter(orderId, recorder);
        }
    }
}

