package com.tomato.tracking;

import com.tomato.order.OrderStatus;
import com.tomato.tracking.dto.TrackingEventPayload;
import com.tomato.tracking.dto.TrackingSnapshotResponse;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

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

/**
 * Unit tests for {@link SseEmitterRegistry} covering registration, per-order cap,
 * initial terminal close, concurrent registration/eviction, terminal cleanup races,
 * and multiple subscribers per order.
 */
class SseEmitterRegistryTest {

    private TrackingEventPayload payload(UUID orderId, OrderStatus status, String type) {
        TrackingSnapshotResponse snapshot = new TrackingSnapshotResponse(
                orderId, status, false, null, null, null, null, null, false, Instant.now(), "msg");
        return new TrackingEventPayload(orderId + "-1", type, orderId, snapshot, Instant.now());
    }

    @Test
    void registersMultipleEmittersAndEvictsOldestWhenCapReached() {
        SseEmitterRegistry registry = new SseEmitterRegistry(60_000, 2);
        UUID orderId = UUID.randomUUID();
        UUID otherOrderId = UUID.randomUUID();

        SseEmitter e1 = registry.register(orderId);
        SseEmitter e2 = registry.register(orderId);
        assertThat(registry.getActiveEmitterCount(orderId)).isEqualTo(2);

        SseEmitter e3 = registry.register(orderId);
        assertThat(registry.getActiveEmitterCount(orderId)).isEqualTo(2);

        registry.register(otherOrderId);
        assertThat(registry.getTotalActiveEmitterCount()).isEqualTo(3);

        registry.removeEmitter(orderId, e1);
        registry.removeEmitter(orderId, e2);
        registry.removeEmitter(orderId, e3);
        assertThat(registry.getActiveEmitterCount(orderId)).isZero();
    }

    @Test
    void sendInitialClosesEmitterImmediatelyForTerminalOrder() {
        SseEmitterRegistry registry = new SseEmitterRegistry(60_000, 10);
        UUID orderId = UUID.randomUUID();
        SseEmitter emitter = registry.register(orderId);

        assertThat(registry.getActiveEmitterCount(orderId)).isEqualTo(1);
        registry.sendInitial(orderId, emitter, payload(orderId, OrderStatus.DELIVERED, SseEmitterRegistry.EVENT_SNAPSHOT));
        assertThat(registry.getActiveEmitterCount(orderId)).isZero();
    }

    @Test
    void openStreamDoesNotRegisterTerminalOrderInActiveMap() {
        SseEmitterRegistry registry = new SseEmitterRegistry(60_000, 10);
        UUID orderId = UUID.randomUUID();

        SseEmitter emitter = registry.openStream(
                orderId, payload(orderId, OrderStatus.DELIVERED, SseEmitterRegistry.EVENT_SNAPSHOT));
        assertThat(emitter).isNotNull();
        assertThat(registry.getActiveEmitterCount(orderId)).isZero();
    }

    @Test
    void deliverRemovesEmittersOnTerminalOrderStatus() {
        SseEmitterRegistry registry = new SseEmitterRegistry(60_000, 10);
        UUID orderId = UUID.randomUUID();
        registry.register(orderId);
        registry.register(orderId);

        assertThat(registry.getActiveEmitterCount(orderId)).isEqualTo(2);
        registry.deliver(payload(orderId, OrderStatus.CANCELLED, SseEmitterRegistry.EVENT_ORDER_STATUS_UPDATED));
        assertThat(registry.getActiveEmitterCount(orderId)).isZero();
    }

    @Test
    void concurrentRegistrationEnforcesPerOrderCapWithoutExceptions() throws Exception {
        int maxPerOrder = 5;
        int threads = 20;
        SseEmitterRegistry registry = new SseEmitterRegistry(60_000, maxPerOrder);
        UUID orderId = UUID.randomUUID();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> errors = new CopyOnWriteArrayList<>();
        List<SseEmitter> registered = new CopyOnWriteArrayList<>();

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    registered.add(registry.register(orderId));
                } catch (Throwable t) {
                    errors.add(t);
                }
            });
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

        assertThat(errors).isEmpty();
        assertThat(registry.getActiveEmitterCount(orderId)).isLessThanOrEqualTo(maxPerOrder);

        for (SseEmitter emitter : registered) {
            registry.removeEmitter(orderId, emitter);
        }
        assertThat(registry.getActiveEmitterCount(orderId)).isZero();
    }

    @Test
    void concurrentRegistrationAndTerminalCleanupLeaveNoExceptionsAndConsistentState() throws Exception {
        SseEmitterRegistry registry = new SseEmitterRegistry(60_000, 50);
        UUID orderId = UUID.randomUUID();

        for (int round = 0; round < 10; round++) {
            ExecutorService pool = Executors.newFixedThreadPool(8);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();

            for (int i = 0; i < 6; i++) {
                futures.add(pool.submit(() -> {
                    awaitQuietly(start);
                    registry.register(orderId);
                }));
            }
            futures.add(pool.submit(() -> {
                awaitQuietly(start);
                registry.deliver(payload(orderId, OrderStatus.DELIVERED, SseEmitterRegistry.EVENT_ORDER_STATUS_UPDATED));
            }));
            futures.add(pool.submit(() -> {
                awaitQuietly(start);
                registry.deliver(payload(orderId, OrderStatus.PICKED_UP, SseEmitterRegistry.EVENT_LOCATION_UPDATED));
            }));

            start.countDown();
            for (Future<?> f : futures) {
                f.get(5, TimeUnit.SECONDS);
            }
            pool.shutdown();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

            // Final terminal sweep clears any emitter registered after the racing terminal event
            registry.deliver(payload(orderId, OrderStatus.DELIVERED, SseEmitterRegistry.EVENT_ORDER_STATUS_UPDATED));
            assertThat(registry.getActiveEmitterCount(orderId)).isZero();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

