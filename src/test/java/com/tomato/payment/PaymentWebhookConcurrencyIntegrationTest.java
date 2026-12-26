package com.tomato.payment;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.User;
import com.tomato.auth.UserRepository;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.UnauthorizedException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderService;
import com.tomato.order.OrderStatus;
import com.tomato.order.PaymentStatus;
import com.tomato.payment.dto.PaymentWebhookResponse;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real PostgreSQL integration & concurrency tests for M6 signed payment webhooks,
 * Flyway {@code V4} partial unique index, replay protection, and M2 payment gate unlocking.
 */
@SpringBootTest(properties = {
        "tomato.seed.enabled=false",
        "tomato.dispatch.stream-enabled=false",
        "tomato.dispatch.recovery-interval-ms=600000",
        "tomato.dispatch.stream-poll-interval-ms=600000",
        "tomato.rider.offline-check-interval-ms=600000",
        "tomato.tracking.pubsub-enabled=false",
        "tomato.order.require-payment-before-accept=true",
        "tomato.payment.webhook-secret=m6-integration-test-secret-32-bytes!",
        "tomato.payment.webhook-max-age-seconds=300"
})
class PaymentWebhookConcurrencyIntegrationTest {

    @Autowired private UserRepository userRepository;
    @Autowired private RestaurantRepository restaurantRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderService orderService;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private WebhookEventRepository webhookEventRepository;
    @Autowired private PaymentWebhookService webhookService;
    @Autowired private WebhookSignatureVerifier signatureVerifier;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final List<String> eventIds = new ArrayList<>();
    private final List<UUID> orderIds = new ArrayList<>();
    private final List<UUID> restaurantIds = new ArrayList<>();
    private final List<UUID> userIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (String eventId : eventIds) {
            jdbcTemplate.update("DELETE FROM webhook_events WHERE event_id = ?", eventId);
        }
        for (UUID orderId : orderIds) {
            jdbcTemplate.update("DELETE FROM payments WHERE order_id = ?", orderId);
            jdbcTemplate.update("DELETE FROM order_status_history WHERE order_id = ?", orderId);
            jdbcTemplate.update("DELETE FROM orders WHERE id = ?", orderId);
        }
        for (UUID restId : restaurantIds) {
            jdbcTemplate.update("DELETE FROM restaurants WHERE id = ?", restId);
        }
        for (UUID userId : userIds) {
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
        }
        eventIds.clear();
        orderIds.clear();
        restaurantIds.clear();
        userIds.clear();
    }

    private record Fixture(User customer, User owner, Restaurant restaurant, Order order) {}

    private Fixture createFixture(BigDecimal total) {
        User cust = userRepository.save(new User(
                "cust." + UUID.randomUUID() + "@m6test.local", "hash", "Cust", UserRole.CUSTOMER));
        User owner = userRepository.save(new User(
                "owner." + UUID.randomUUID() + "@m6test.local", "hash", "Owner", UserRole.RESTAURANT));
        userIds.add(cust.getId());
        userIds.add(owner.getId());

        Restaurant rest = restaurantRepository.save(new Restaurant(
                owner.getId(), "M6 Kitchen", "MG Rd", 12.9716, 77.5946, true));
        restaurantIds.add(rest.getId());

        Order order = orderRepository.save(new Order(
                cust.getId(), rest.getId(), "Indiranagar", 12.9784, 77.6408, total));
        orderIds.add(order.getId());

        return new Fixture(cust, owner, rest, order);
    }

    private TomatoUserDetails principal(User u) {
        return new TomatoUserDetails(u.getId(), u.getEmail(), u.getFullName(), u.getRole());
    }

    private byte[] body(String eventId, String eventType, String payId, UUID orderId, String amount, String status) {
        return """
                {"eventId":"%s","eventType":"%s","providerPaymentId":"%s","orderId":"%s","amount":%s,"currency":"INR","status":"%s"}
                """.formatted(eventId, eventType, payId, orderId, amount, status)
                .trim()
                .getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void v4PartialUniqueIndexExistsAndBlocksSecondSucceededPaymentInPostgres() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes WHERE indexname = 'ux_payments_one_succeeded_per_order'",
                Integer.class);
        assertThat(count).isEqualTo(1);

        Fixture f = createFixture(new BigDecimal("250.00"));
        paymentRepository.saveAndFlush(new Payment(
                f.order().getId(), "pay_v4_1_" + UUID.randomUUID(),
                new BigDecimal("250.00"), "INR", PaymentStatus.SUCCEEDED, Instant.now()));

        assertThatThrownBy(() -> paymentRepository.saveAndFlush(new Payment(
                f.order().getId(), "pay_v4_2_" + UUID.randomUUID(),
                new BigDecimal("250.00"), "INR", PaymentStatus.SUCCEEDED, Instant.now())))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void concurrentDuplicateEventIdAndDuplicatePaymentAndCompetingSuccessRecordExactlyOnce() throws Exception {
        // 1. 5 threads send exact SAME event_id simultaneously
        Fixture f1 = createFixture(new BigDecimal("500.00"));
        String sharedEventId = "evt_race_" + UUID.randomUUID();
        String sharedPayId = "pay_race_" + UUID.randomUUID();
        eventIds.add(sharedEventId);
        byte[] raw1 = body(sharedEventId, "payment.succeeded", sharedPayId, f1.order().getId(), "500.00", "SUCCEEDED");
        String ts1 = String.valueOf(Instant.now().getEpochSecond());
        String sig1 = signatureVerifier.sign(ts1, raw1);

        List<PaymentWebhookResponse> dupEventResults = runConcurrently(5, () ->
                webhookService.processWebhook(sharedEventId, ts1, sig1, raw1));
        assertThat(dupEventResults).hasSize(5);
        assertThat(dupEventResults.stream().filter(r -> !r.duplicate()).count()).isEqualTo(1);
        assertThat(dupEventResults.stream().filter(PaymentWebhookResponse::duplicate).count()).isEqualTo(4);
        assertThat(paymentRepository.findByOrderIdOrderByCreatedAtDesc(f1.order().getId())).hasSize(1);
        assertThat(webhookEventRepository.existsByEventId(sharedEventId)).isTrue();

        // 2. 5 threads send DIFFERENT event_ids with the SAME provider_payment_id simultaneously
        Fixture f2 = createFixture(new BigDecimal("350.00"));
        String samePayId = "pay_same_" + UUID.randomUUID();
        List<String> evtIds2 = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String eid = "evt_samepay_" + i + "_" + UUID.randomUUID();
            evtIds2.add(eid);
            eventIds.add(eid);
        }
        String ts2 = String.valueOf(Instant.now().getEpochSecond());
        List<PaymentWebhookResponse> dupPayResults = runIndexedConcurrently(5, i -> {
            String eid = evtIds2.get(i);
            byte[] raw = body(eid, "payment.succeeded", samePayId, f2.order().getId(), "350.00", "SUCCEEDED");
            return webhookService.processWebhook(eid, ts2, signatureVerifier.sign(ts2, raw), raw);
        });
        assertThat(dupPayResults.stream().filter(r -> !r.duplicate()).count()).isEqualTo(1);
        assertThat(paymentRepository.findByOrderIdOrderByCreatedAtDesc(f2.order().getId())).hasSize(1);

        // 3. 5 threads send DIFFERENT event_ids AND DIFFERENT provider_payment_ids all SUCCEEDED for same order
        Fixture f3 = createFixture(new BigDecimal("420.00"));
        List<String> evtIds3 = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String eid = "evt_comp_" + i + "_" + UUID.randomUUID();
            evtIds3.add(eid);
            eventIds.add(eid);
        }
        String ts3 = String.valueOf(Instant.now().getEpochSecond());
        List<PaymentWebhookResponse> competingResults = runIndexedConcurrently(5, i -> {
            String eid = evtIds3.get(i);
            String pid = "pay_comp_" + i + "_" + UUID.randomUUID();
            byte[] raw = body(eid, "payment.succeeded", pid, f3.order().getId(), "420.00", "SUCCEEDED");
            return webhookService.processWebhook(eid, ts3, signatureVerifier.sign(ts3, raw), raw);
        });
        assertThat(competingResults.stream().filter(r -> !r.duplicate()).count()).isEqualTo(1);
        assertThat(paymentRepository.findByOrderIdOrderByCreatedAtDesc(f3.order().getId()))
                .filteredOn(p -> p.getStatus() == PaymentStatus.SUCCEEDED)
                .hasSize(1);
        assertThat(orderRepository.findById(f3.order().getId()).orElseThrow().getPaymentStatus())
                .isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @Test
    void forgedEventDoesNotPoisonLegitimateEventAndWebhookUnlocksOrderAcceptance() {
        Fixture f = createFixture(new BigDecimal("658.00"));
        String evtId = "evt_gate_" + UUID.randomUUID();
        String payId = "pay_gate_" + UUID.randomUUID();
        eventIds.add(evtId);

        // Before payment succeeds -> restaurant accept blocked with 409
        assertThatThrownBy(() -> orderService.acceptOrder(f.order().getId(), principal(f.owner())))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("payment");

        // Forged webhook using the REAL eventId -> 401, does NOT poison webhook_events
        byte[] raw = body(evtId, "payment.succeeded", payId, f.order().getId(), "658.00", "SUCCEEDED");
        String ts = String.valueOf(Instant.now().getEpochSecond());
        assertThatThrownBy(() -> webhookService.processWebhook(evtId, ts, "a".repeat(64), raw))
                .isInstanceOf(UnauthorizedException.class);
        assertThat(webhookEventRepository.existsByEventId(evtId)).isFalse();

        // Legitimate signed webhook with exact same eventId succeeds
        PaymentWebhookResponse ok = webhookService.processWebhook(evtId, ts, signatureVerifier.sign(ts, raw), raw);
        assertThat(ok.duplicate()).isFalse();
        assertThat(ok.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);

        // Late FAILED event must NOT downgrade SUCCEEDED payment status
        String failEvtId = "evt_late_fail_" + UUID.randomUUID();
        eventIds.add(failEvtId);
        byte[] failRaw = body(failEvtId, "payment.failed", "pay_late_" + UUID.randomUUID(),
                f.order().getId(), "658.00", "FAILED");
        PaymentWebhookResponse lateFail = webhookService.processWebhook(
                failEvtId, ts, signatureVerifier.sign(ts, failRaw), failRaw);
        assertThat(lateFail.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(orderRepository.findById(f.order().getId()).orElseThrow().getPaymentStatus())
                .isEqualTo(PaymentStatus.SUCCEEDED);

        // Restaurant accept now succeeds!
        var accepted = orderService.acceptOrder(f.order().getId(), principal(f.owner()));
        assertThat(accepted.status()).isEqualTo(OrderStatus.ACCEPTED);
    }

    private <T> List<T> runConcurrently(int threads, java.util.concurrent.Callable<T> task) throws Exception {
        return runIndexedConcurrently(threads, ignored -> task.call());
    }

    @FunctionalInterface
    private interface IndexedCallable<T> {
        T call(int index) throws Exception;
    }

    private <T> List<T> runIndexedConcurrently(int threads, IndexedCallable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        List<T> results = new CopyOnWriteArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return task.call(idx);
            }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        for (Future<T> future : futures) {
            results.add(future.get(15, TimeUnit.SECONDS));
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        return results;
    }
}

