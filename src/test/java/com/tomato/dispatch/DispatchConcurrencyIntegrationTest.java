package com.tomato.dispatch;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.User;
import com.tomato.auth.UserRepository;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ConflictException;
import com.tomato.dispatch.dto.DispatchOfferResponse;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderService;
import com.tomato.order.OrderStatus;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderAvailabilityStatus;
import com.tomato.rider.RiderLocationRedisRepository;
import com.tomato.rider.RiderRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Full Spring Boot integration & concurrency tests for M4 hitting real PostgreSQL
 * ({@code localhost:5432}) and real Redis ({@code localhost:6379}).
 *
 * <p>Background polling timers are disabled during this test so sweeps run deterministically.
 * Every test cleans up ONLY the exact UUID rows/keys it created.
 */
@SpringBootTest(properties = {
        "tomato.seed.enabled=false",
        "tomato.dispatch.stream-enabled=false",
        "tomato.dispatch.recovery-interval-ms=600000",
        "tomato.dispatch.stream-poll-interval-ms=600000",
        "tomato.rider.offline-check-interval-ms=600000",
        "tomato.order.require-payment-before-accept=true"
})
class DispatchConcurrencyIntegrationTest {

    @Autowired private UserRepository userRepository;
    @Autowired private RestaurantRepository restaurantRepository;
    @Autowired private RiderRepository riderRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderService orderService;
    @Autowired private DispatchOfferRepository offerRepository;
    @Autowired private DispatchJobRepository jobRepository;
    @Autowired private DispatchEngine dispatchEngine;
    @Autowired private DispatchOfferService offerService;
    @Autowired private DispatchRecoveryJob recoveryJob;
    @Autowired private RiderLocationRedisRepository redisRepository;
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
                prefix + "." + UUID.randomUUID() + "@m4test.local",
                "bcrypt-hash", prefix, role));
        userIds.add(u.getId());
        return u;
    }

    private TomatoUserDetails principal(User u) {
        return new TomatoUserDetails(u.getId(), u.getEmail(), u.getFullName(), u.getRole());
    }

    private Restaurant createRestaurant(UUID ownerId) {
        Restaurant r = restaurantRepository.save(new Restaurant(
                ownerId, "M4 Test Kitchen", "MG Rd", 12.9716, 77.5946, true));
        restaurantIds.add(r.getId());
        return r;
    }

    private Rider createRiderAt(User user, double lat, double lng, int activeOrders, int maxCapacity) {
        Rider r = new Rider(user.getId(), maxCapacity);
        ReflectionTestUtils.setField(r, "activeOrderCount", activeOrders);
        r.recordLocationPing(lat, lng, Instant.now());
        r = riderRepository.save(r);
        riderIds.add(r.getId());
        redisRepository.saveLocation(r.getId(), lat, lng, Instant.now());
        return r;
    }

    private Order createReadyOrder(UUID customerId, UUID restaurantId, boolean paid) {
        Order o = new Order(customerId, restaurantId, "Customer Addr", 12.99, 77.61, new BigDecimal("350.00"));
        ReflectionTestUtils.setField(o, "status", OrderStatus.READY);
        o = orderRepository.save(o);
        if (paid) {
            jdbcTemplate.update("UPDATE orders SET payment_status = 'SUCCEEDED' WHERE id = ?", o.getId());
        }
        orderIds.add(o.getId());
        return orderRepository.findById(o.getId()).orElseThrow();
    }

    @Test
    void pdfScenarioSkipsBusyRiderCOffersARejectsAndFallsBackToBThenExpiresAndWaits() {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User uA = createUser("riderA", UserRole.RIDER);
        User uB = createUser("riderB", UserRole.RIDER);
        User uC = createUser("riderC", UserRole.RIDER);

        Restaurant rest = createRestaurant(owner.getId());
        // Rider C closest (0.06 km) but BUSY; A (0.5 km) AVAIL; B (3.5 km) AVAIL
        createRiderAt(uC, 12.9720, 77.5950, 2, 2);
        Rider riderA = createRiderAt(uA, 12.9750, 77.5980, 0, 2);
        Rider riderB = createRiderAt(uB, 12.9784, 77.6250, 0, 2);

        Order order = createReadyOrder(cust.getId(), rest.getId(), true);

        // First dispatch skips BUSY C and picks A
        assertThat(dispatchEngine.attemptDispatch(order.getId()))
                .isEqualTo(DispatchEngine.DispatchOutcome.OFFER_CREATED);
        DispatchOffer offerA = offerRepository.findByOrderIdAndStatus(order.getId(), DispatchOfferStatus.PENDING)
                .orElseThrow();
        assertThat(offerA.getRiderId()).isEqualTo(riderA.getId());

        // Rider A rejects -> job resets PENDING -> next dispatch excludes A and offers B
        DispatchOfferResponse rejected = offerService.rejectOffer(offerA.getId(), principal(uA));
        assertThat(rejected.status()).isEqualTo(DispatchOfferStatus.REJECTED);

        assertThat(dispatchEngine.attemptDispatch(order.getId()))
                .isEqualTo(DispatchEngine.DispatchOutcome.OFFER_CREATED);
        DispatchOffer offerB = offerRepository.findByOrderIdAndStatus(order.getId(), DispatchOfferStatus.PENDING)
                .orElseThrow();
        assertThat(offerB.getRiderId()).isEqualTo(riderB.getId());

        // Backdate offer B expiry past NOW -> cannot accept -> recovery expires B and moves job to WAITING_FOR_RIDER
        jdbcTemplate.update("UPDATE dispatch_offers SET expires_at = NOW() - INTERVAL '5 seconds' WHERE id = ?",
                offerB.getId());
        assertThatThrownBy(() -> offerService.acceptOffer(offerB.getId(), principal(uB)))
                .isInstanceOf(ConflictException.class);

        assertThat(recoveryJob.expireOverdueOffers()).isGreaterThanOrEqualTo(1);
        assertThat(offerRepository.findById(offerB.getId()).orElseThrow().getStatus())
                .isEqualTo(DispatchOfferStatus.EXPIRED);

        recoveryJob.dispatchDueJobs();
        DispatchJob job = jobRepository.findByOrderId(order.getId()).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(DispatchJobStatus.WAITING_FOR_RIDER);
        assertThat(job.getCurrentRadiusKm()).isGreaterThan(5.0);
    }

    @Test
    void concurrentDuplicateDispatchTriggersCreateOnlyOnePendingOffer() throws Exception {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User uA = createUser("riderA", UserRole.RIDER);
        Restaurant rest = createRestaurant(owner.getId());
        createRiderAt(uA, 12.9750, 77.5980, 0, 2);
        Order order = createReadyOrder(cust.getId(), rest.getId(), true);

        int threads = 5;
        CountDownLatch startGun = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger created = new AtomicInteger();
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    startGun.await();
                    if (dispatchEngine.attemptDispatch(order.getId()) == DispatchEngine.DispatchOutcome.OFFER_CREATED) {
                        created.incrementAndGet();
                    }
                    return null;
                }));
            }
            startGun.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(created.get()).isEqualTo(1);
        assertThat(offerRepository.findByOrderIdOrderByOfferedAtAsc(order.getId())).hasSize(1);
    }

    @Test
    void concurrentDuplicateAcceptsYieldExactlyOneWinner() throws Exception {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User uA = createUser("riderA", UserRole.RIDER);
        Restaurant rest = createRestaurant(owner.getId());
        Rider riderA = createRiderAt(uA, 12.9750, 77.5980, 0, 2);
        Order order = createReadyOrder(cust.getId(), rest.getId(), true);

        dispatchEngine.attemptDispatch(order.getId());
        DispatchOffer offer = offerRepository.findByOrderIdAndStatus(order.getId(), DispatchOfferStatus.PENDING)
                .orElseThrow();

        int threads = 5;
        CountDownLatch startGun = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger winners = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    startGun.await();
                    try {
                        offerService.acceptOffer(offer.getId(), principal(uA));
                        winners.incrementAndGet();
                    } catch (ConflictException ex) {
                        conflicts.incrementAndGet();
                    }
                    return null;
                }));
            }
            startGun.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(winners.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(threads - 1);
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getAssignedRiderId())
                .isEqualTo(riderA.getId());
        assertThat(riderRepository.findById(riderA.getId()).orElseThrow().getActiveOrderCount())
                .isEqualTo(1);
    }

    @Test
    void singleRiderWithOneSlotLeftCannotExceedMaxCapacityWhenAcceptingTwoOrdersSimultaneously() throws Exception {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User uA = createUser("riderA", UserRole.RIDER);
        Restaurant rest = createRestaurant(owner.getId());

        // Only 1 capacity slot remaining (active=1, max=2)
        Rider riderA = createRiderAt(uA, 12.9750, 77.5980, 1, 2);
        Order order1 = createReadyOrder(cust.getId(), rest.getId(), true);
        Order order2 = createReadyOrder(cust.getId(), rest.getId(), true);

        Instant now = Instant.now();
        DispatchOffer offer1 = offerRepository.save(
                new DispatchOffer(order1.getId(), riderA.getId(), 0.5, now, now.plusSeconds(30)));
        DispatchOffer offer2 = offerRepository.save(
                new DispatchOffer(order2.getId(), riderA.getId(), 0.6, now, now.plusSeconds(30)));

        CountDownLatch startGun = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        AtomicInteger winners = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        try {
            Future<?> f1 = pool.submit(() -> {
                startGun.await();
                try {
                    offerService.acceptOffer(offer1.getId(), principal(uA));
                    winners.incrementAndGet();
                } catch (ConflictException ex) {
                    conflicts.incrementAndGet();
                }
                return null;
            });
            Future<?> f2 = pool.submit(() -> {
                startGun.await();
                try {
                    offerService.acceptOffer(offer2.getId(), principal(uA));
                    winners.incrementAndGet();
                } catch (ConflictException ex) {
                    conflicts.incrementAndGet();
                }
                return null;
            });
            startGun.countDown();
            f1.get(15, TimeUnit.SECONDS);
            f2.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(winners.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);

        Rider refreshedRider = riderRepository.findById(riderA.getId()).orElseThrow();
        assertThat(refreshedRider.getActiveOrderCount()).isEqualTo(2);
        assertThat(refreshedRider.getAvailabilityStatus()).isEqualTo(RiderAvailabilityStatus.BUSY);

        // Delivering the winning order releases 1 slot (2 -> 1, BUSY -> AVAILABLE)
        Order winningOrder = orderRepository.findById(order1.getId()).orElseThrow().getAssignedRiderId() != null
                ? order1 : order2;
        orderService.markPickedUp(winningOrder.getId(), principal(uA));
        orderService.markDelivered(winningOrder.getId(), principal(uA));

        Rider afterDelivery = riderRepository.findById(riderA.getId()).orElseThrow();
        assertThat(afterDelivery.getActiveOrderCount()).isEqualTo(1);
        assertThat(afterDelivery.getAvailabilityStatus()).isEqualTo(RiderAvailabilityStatus.AVAILABLE);
    }

    @Test
    void concurrentAcceptAndRejectEndsInExactlyOneConsistentOutcome() throws Exception {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User uA = createUser("riderA", UserRole.RIDER);
        Restaurant rest = createRestaurant(owner.getId());
        Rider riderA = createRiderAt(uA, 12.9750, 77.5980, 0, 2);
        Order order = createReadyOrder(cust.getId(), rest.getId(), true);

        dispatchEngine.attemptDispatch(order.getId());
        DispatchOffer offer = offerRepository.findByOrderIdAndStatus(order.getId(), DispatchOfferStatus.PENDING)
                .orElseThrow();

        CountDownLatch startGun = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        try {
            Future<?> acceptF = pool.submit(() -> {
                startGun.await();
                try {
                    offerService.acceptOffer(offer.getId(), principal(uA));
                    successes.incrementAndGet();
                } catch (ConflictException ex) {
                    conflicts.incrementAndGet();
                }
                return null;
            });
            Future<?> rejectF = pool.submit(() -> {
                startGun.await();
                try {
                    offerService.rejectOffer(offer.getId(), principal(uA));
                    successes.incrementAndGet();
                } catch (ConflictException ex) {
                    conflicts.incrementAndGet();
                }
                return null;
            });
            startGun.countDown();
            acceptF.get(15, TimeUnit.SECONDS);
            rejectF.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(successes.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);

        DispatchOffer finalOffer = offerRepository.findById(offer.getId()).orElseThrow();
        Order finalOrder = orderRepository.findById(order.getId()).orElseThrow();
        Rider finalRider = riderRepository.findById(riderA.getId()).orElseThrow();
        if (finalOffer.getStatus() == DispatchOfferStatus.ACCEPTED) {
            assertThat(finalOrder.getAssignedRiderId()).isEqualTo(riderA.getId());
            assertThat(finalRider.getActiveOrderCount()).isEqualTo(1);
        } else {
            assertThat(finalOffer.getStatus()).isEqualTo(DispatchOfferStatus.REJECTED);
            assertThat(finalOrder.getAssignedRiderId()).isNull();
            assertThat(finalRider.getActiveOrderCount()).isZero();
        }
    }

    @Test
    void unpaidOrderIsNotDispatchedAndCancelCleansUpPendingOffer() {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User uA = createUser("riderA", UserRole.RIDER);
        Restaurant rest = createRestaurant(owner.getId());
        createRiderAt(uA, 12.9750, 77.5980, 0, 2);

        Order unpaid = createReadyOrder(cust.getId(), rest.getId(), false);
        assertThat(dispatchEngine.attemptDispatch(unpaid.getId()))
                .isEqualTo(DispatchEngine.DispatchOutcome.PAYMENT_NOT_SUCCEEDED);
        assertThat(offerRepository.findByOrderIdOrderByOfferedAtAsc(unpaid.getId())).isEmpty();

        Order paid = createReadyOrder(cust.getId(), rest.getId(), true);
        assertThat(dispatchEngine.attemptDispatch(paid.getId()))
                .isEqualTo(DispatchEngine.DispatchOutcome.OFFER_CREATED);
        orderService.cancelOrder(paid.getId(), "Out of stock", principal(owner));

        List<DispatchOffer> offers = offerRepository.findByOrderIdOrderByOfferedAtAsc(paid.getId());
        assertThat(offers).hasSize(1);
        assertThat(offers.get(0).getStatus()).isEqualTo(DispatchOfferStatus.CANCELLED);
        assertThat(jobRepository.findByOrderId(paid.getId()).orElseThrow().getStatus())
                .isEqualTo(DispatchJobStatus.CANCELLED);
    }

    @Test
    void expiredOfferEnforcesCooldownPreservesAuditHistoryAndReoffersAfterCooldown() {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User uA = createUser("riderA", UserRole.RIDER);
        Restaurant rest = createRestaurant(owner.getId());
        Rider riderA = createRiderAt(uA, 12.9750, 77.5980, 0, 2);
        Order order = createReadyOrder(cust.getId(), rest.getId(), true);

        // Insert 1 EXPIRED offer just inside the 120s cooldown window (118s ago)
        jdbcTemplate.update("""
                INSERT INTO dispatch_offers (order_id, rider_id, distance_km, status, offered_at, expires_at, responded_at, version)
                VALUES (?, ?, 0.5, 'EXPIRED', NOW() - INTERVAL '148 seconds', NOW() - INTERVAL '118 seconds', NOW() - INTERVAL '118 seconds', 0)
                """, order.getId(), riderA.getId());

        assertThat(dispatchEngine.attemptDispatch(order.getId()))
                .isEqualTo(DispatchEngine.DispatchOutcome.WAITING_FOR_RIDER);
        assertThat(offerRepository.findByOrderIdOrderByOfferedAtAsc(order.getId())).hasSize(1);

        // Move responded_at past the exact 120s cooldown boundary (121s ago)
        jdbcTemplate.update("""
                UPDATE dispatch_offers
                   SET offered_at = NOW() - INTERVAL '151 seconds',
                       expires_at = NOW() - INTERVAL '121 seconds',
                       responded_at = NOW() - INTERVAL '121 seconds'
                 WHERE order_id = ?
                """, order.getId());

        assertThat(dispatchEngine.attemptDispatch(order.getId()))
                .isEqualTo(DispatchEngine.DispatchOutcome.OFFER_CREATED);

        List<DispatchOffer> history = offerRepository.findByOrderIdOrderByOfferedAtAsc(order.getId());
        assertThat(history).hasSize(2);
        assertThat(history.get(0).getStatus()).isEqualTo(DispatchOfferStatus.EXPIRED);
        assertThat(history.get(1).getStatus()).isEqualTo(DispatchOfferStatus.PENDING);
        assertThat(history.get(1).getRiderId()).isEqualTo(riderA.getId());
    }

    @Test
    void expiredOfferWithNullRespondedAtUsesExpiresAtFallbackAndRejectRemainsPermanent() {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User uRejected = createUser("riderRej", UserRole.RIDER);
        User uExpired = createUser("riderExp", UserRole.RIDER);
        Restaurant rest = createRestaurant(owner.getId());
        Rider riderRejected = createRiderAt(uRejected, 12.9720, 77.5950, 0, 2); // closer
        Rider riderExpired = createRiderAt(uExpired, 12.9750, 77.5980, 0, 2);   // farther
        Order order = createReadyOrder(cust.getId(), rest.getId(), true);

        // Closer rider has old REJECTED offer (10 min ago) -> still permanently excluded
        jdbcTemplate.update("""
                INSERT INTO dispatch_offers (order_id, rider_id, distance_km, status, offered_at, expires_at, responded_at, version)
                VALUES (?, ?, 0.2, 'REJECTED', NOW() - INTERVAL '600 seconds', NOW() - INTERVAL '570 seconds', NOW() - INTERVAL '595 seconds', 0)
                """, order.getId(), riderRejected.getId());

        // Farther rider has EXPIRED offer with NULL responded_at and expires_at 125s ago -> eligible via COALESCE
        jdbcTemplate.update("""
                INSERT INTO dispatch_offers (order_id, rider_id, distance_km, status, offered_at, expires_at, responded_at, version)
                VALUES (?, ?, 0.5, 'EXPIRED', NOW() - INTERVAL '155 seconds', NOW() - INTERVAL '125 seconds', NULL, 0)
                """, order.getId(), riderExpired.getId());

        assertThat(dispatchEngine.attemptDispatch(order.getId()))
                .isEqualTo(DispatchEngine.DispatchOutcome.OFFER_CREATED);

        DispatchOffer pending = offerRepository.findByOrderIdAndStatus(order.getId(), DispatchOfferStatus.PENDING)
                .orElseThrow();
        assertThat(pending.getRiderId()).isEqualTo(riderExpired.getId());
    }

    @Test
    void maxExpiredOffersPerRiderStopsSpammingEvenAfterCooldown() {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User uA = createUser("riderA", UserRole.RIDER);
        Restaurant rest = createRestaurant(owner.getId());
        Rider riderA = createRiderAt(uA, 12.9750, 77.5980, 0, 2);
        Order order = createReadyOrder(cust.getId(), rest.getId(), true);

        // Insert 3 EXPIRED offers all well past the 120s cooldown
        for (int i = 0; i < 3; i++) {
            int minutesAgo = 15 - (i * 4);
            jdbcTemplate.update("""
                    INSERT INTO dispatch_offers (order_id, rider_id, distance_km, status, offered_at, expires_at, responded_at, version)
                    VALUES (?, ?, 0.5, 'EXPIRED', NOW() - (? || ' minutes')::interval - INTERVAL '30 seconds',
                            NOW() - (? || ' minutes')::interval, NOW() - (? || ' minutes')::interval, 0)
                    """, order.getId(), riderA.getId(), minutesAgo, minutesAgo, minutesAgo);
        }

        assertThat(dispatchEngine.attemptDispatch(order.getId()))
                .isEqualTo(DispatchEngine.DispatchOutcome.WAITING_FOR_RIDER);
        assertThat(offerRepository.findByOrderIdOrderByOfferedAtAsc(order.getId())).hasSize(3);
    }

    @Test
    void concurrentRedispatchAfterCooldownCreatesOnlyOneNewPendingOfferAndKeepsExpiredHistory() throws Exception {
        User cust = createUser("cust", UserRole.CUSTOMER);
        User owner = createUser("owner", UserRole.RESTAURANT);
        User uA = createUser("riderA", UserRole.RIDER);
        Restaurant rest = createRestaurant(owner.getId());
        Rider riderA = createRiderAt(uA, 12.9750, 77.5980, 0, 2);
        Order order = createReadyOrder(cust.getId(), rest.getId(), true);

        jdbcTemplate.update("""
                INSERT INTO dispatch_offers (order_id, rider_id, distance_km, status, offered_at, expires_at, responded_at, version)
                VALUES (?, ?, 0.5, 'EXPIRED', NOW() - INTERVAL '180 seconds', NOW() - INTERVAL '150 seconds', NOW() - INTERVAL '150 seconds', 0)
                """, order.getId(), riderA.getId());

        int threads = 5;
        CountDownLatch startGun = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger created = new AtomicInteger();
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    startGun.await();
                    if (dispatchEngine.attemptDispatch(order.getId()) == DispatchEngine.DispatchOutcome.OFFER_CREATED) {
                        created.incrementAndGet();
                    }
                    return null;
                }));
            }
            startGun.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(created.get()).isEqualTo(1);
        List<DispatchOffer> history = offerRepository.findByOrderIdOrderByOfferedAtAsc(order.getId());
        assertThat(history).hasSize(2);
        assertThat(history.get(0).getStatus()).isEqualTo(DispatchOfferStatus.EXPIRED);
        assertThat(history.get(1).getStatus()).isEqualTo(DispatchOfferStatus.PENDING);
        assertThat(history.get(1).getRiderId()).isEqualTo(riderA.getId());
    }
}
