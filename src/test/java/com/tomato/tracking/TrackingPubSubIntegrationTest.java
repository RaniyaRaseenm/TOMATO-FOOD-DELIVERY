package com.tomato.tracking;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.User;
import com.tomato.auth.UserRepository;
import com.tomato.auth.UserRole;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test proving M5 end-to-end delivery over REAL Redis Pub/Sub
 * ({@code tomato.tracking.pubsub-enabled=true}) and real PostgreSQL.
 */
@SpringBootTest(properties = {
        "tomato.seed.enabled=false",
        "tomato.dispatch.stream-enabled=false",
        "tomato.dispatch.recovery-interval-ms=600000",
        "tomato.dispatch.stream-poll-interval-ms=600000",
        "tomato.rider.offline-check-interval-ms=600000",
        "tomato.tracking.pubsub-enabled=true"
})
class TrackingPubSubIntegrationTest {

    @Autowired private UserRepository userRepository;
    @Autowired private RestaurantRepository restaurantRepository;
    @Autowired private RiderRepository riderRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderService orderService;
    @Autowired private RiderService riderService;
    @Autowired private RiderLocationRedisRepository redisRepository;
    @Autowired private SseEmitterRegistry emitterRegistry;
    @Autowired private RedisMessageListenerContainer listenerContainer;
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
                prefix + "." + UUID.randomUUID() + "@m5pubsub.local", "hash", prefix, role));
        userIds.add(u.getId());
        return u;
    }

    private TomatoUserDetails principal(User u) {
        return new TomatoUserDetails(u.getId(), u.getEmail(), u.getFullName(), u.getRole());
    }

    private static void awaitCondition(BooleanSupplier condition, long timeoutMs, String failureMessage)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).as(failureMessage).isTrue();
    }

    @Test
    void deliversLiveLocationOfflineAndDeliveredEventsViaRealRedisPubSub() throws Exception {
        assertThat(listenerContainer.isRunning()).isTrue();
        // Give Lettuce psubscribe handshake a brief moment to settle
        Thread.sleep(200);

        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User riderUser = createUser("rider", UserRole.RIDER);

        Restaurant rest = restaurantRepository.save(new Restaurant(
                owner.getId(), "PubSub Kitchen", "MG Rd", 12.9716, 77.5946, true));
        restaurantIds.add(rest.getId());

        Rider rider = riderRepository.save(new Rider(riderUser.getId(), 2));
        riderIds.add(rider.getId());

        Order order = new Order(cust.getId(), rest.getId(), "Indiranagar", 12.9784, 77.6408, new BigDecimal("300.00"));
        ReflectionTestUtils.setField(order, "status", OrderStatus.PICKED_UP);
        ReflectionTestUtils.setField(order, "assignedRiderId", rider.getId());
        order = orderRepository.save(order);
        orderIds.add(order.getId());
        UUID orderId = order.getId();

        // Register a recording SseEmitter directly into the real registry
        List<String> receivedEvents = new CopyOnWriteArrayList<>();
        AtomicBoolean completed = new AtomicBoolean(false);
        SseEmitter recorder = new SseEmitter(60_000L) {
            @Override
            public void send(SseEventBuilder builder) {
                Set<ResponseBodyEmitter.DataWithMediaType> parts = builder.build();
                StringBuilder sb = new StringBuilder();
                for (ResponseBodyEmitter.DataWithMediaType part : parts) {
                    sb.append(part.getData());
                }
                receivedEvents.add(sb.toString());
            }

            @Override
            public void complete() {
                completed.set(true);
            }
        };

        // Insert into the real registry and ensure it tracks this order
        SseEmitter placeholder = emitterRegistry.register(orderId);
        // Replace placeholder with recorder by using reflection on internal entry list
        @SuppressWarnings("unchecked")
        var map = (java.util.Map<UUID, java.util.concurrent.CopyOnWriteArrayList<?>>)
                ReflectionTestUtils.getField(emitterRegistry, "emittersByOrder");
        assertThat(map).containsKey(orderId);
        emitterRegistry.removeEmitter(orderId, placeholder);

        // Use a real helper call: openStream isn't needed if we inject recorder via Entry constructor
        Class<?> entryClass = Class.forName("com.tomato.tracking.SseEmitterRegistry$EmitterEntry");
        var ctor = entryClass.getDeclaredConstructor(SseEmitter.class, AtomicBoolean.class);
        ctor.setAccessible(true);
        Object recorderEntry = ctor.newInstance(recorder, new AtomicBoolean(false));
        @SuppressWarnings("unchecked")
        var bucket = (java.util.concurrent.CopyOnWriteArrayList<Object>)
                map.computeIfAbsent(orderId, ignored -> new CopyOnWriteArrayList<>());
        bucket.add(recorderEntry);

        // 1. Live GPS ping -> must travel over Redis Pub/Sub -> TrackingPubSubBridge.onMessage -> recorder
        riderService.updateLocation(12.9716, 77.5946, principal(riderUser));
        awaitCondition(
                () -> receivedEvents.stream().anyMatch(e -> e.contains("event:location-updated")),
                5000,
                "Expected location-updated event via Redis Pub/Sub, got: " + receivedEvents);
        awaitCondition(
                () -> receivedEvents.stream().anyMatch(e -> e.contains("event:eta-updated")),
                5000,
                "Expected eta-updated event via Redis Pub/Sub, got: " + receivedEvents);

        // 2. Rider goes offline -> tracking-unavailable arrives via Redis Pub/Sub
        riderService.updateAvailability(false, principal(riderUser));
        awaitCondition(
                () -> receivedEvents.stream().anyMatch(e -> e.contains("event:tracking-unavailable")),
                5000,
                "Expected tracking-unavailable event via Redis Pub/Sub, got: " + receivedEvents);

        // 3. Order delivered -> order-status-updated (DELIVERED) arrives via Redis Pub/Sub and closes emitter
        orderService.markDelivered(orderId, principal(riderUser));
        awaitCondition(
                () -> completed.get() && emitterRegistry.getActiveEmitterCount(orderId) == 0,
                5000,
                "Expected emitter to complete and unregister on DELIVERED via Redis Pub/Sub");
        assertThat(receivedEvents).anyMatch(e -> e.contains("DELIVERED"));
    }
}

