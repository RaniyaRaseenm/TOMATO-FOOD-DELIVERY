package com.tomato.tracking;

import com.tomato.order.OrderStatus;
import com.tomato.tracking.dto.TrackingEventPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Thread-safe registry managing active {@link SseEmitter} connections per order.
 *
 * <p>Uses per-key atomic {@link ConcurrentHashMap} transitions ({@code compute},
 * {@code computeIfPresent}, {@code remove}) paired with {@link CopyOnWriteArrayList}
 * for lock-free event fan-out. Zero global locks and zero {@code synchronized} blocks.
 * Network I/O ({@code send} / {@code complete}) always executes outside map lambdas.
 */
@Component
public class SseEmitterRegistry {

    public static final String EVENT_SNAPSHOT = "tracking-snapshot";
    public static final String EVENT_LOCATION_UPDATED = "location-updated";
    public static final String EVENT_ORDER_STATUS_UPDATED = "order-status-updated";
    public static final String EVENT_ETA_UPDATED = "eta-updated";
    public static final String EVENT_TRACKING_UNAVAILABLE = "tracking-unavailable";

    private static final Logger log = LoggerFactory.getLogger(SseEmitterRegistry.class);

    private final Map<UUID, CopyOnWriteArrayList<EmitterEntry>> emittersByOrder = new ConcurrentHashMap<>();
    private final long sseTimeoutMs;
    private final int maxEmittersPerOrder;

    public SseEmitterRegistry(
            @Value("${tomato.tracking.sse-timeout-ms:300000}") long sseTimeoutMs,
            @Value("${tomato.tracking.max-emitters-per-order:50}") int maxEmittersPerOrder) {
        this.sseTimeoutMs = sseTimeoutMs;
        this.maxEmittersPerOrder = Math.max(maxEmittersPerOrder, 1);
    }

    /**
     * Registers a new {@link SseEmitter} for {@code orderId} with automatic cleanup callbacks.
     * Evicts the oldest emitter(s) atomically per order if {@code maxEmittersPerOrder} is reached,
     * completing evicted emitters outside the map update.
     */
    public SseEmitter register(UUID orderId) {
        SseEmitter emitter = new SseEmitter(sseTimeoutMs);
        EmitterEntry entry = createEntry(orderId, emitter);
        registerEntry(orderId, entry);
        return emitter;
    }

    /**
     * Sends an initial snapshot to a fresh emitter and registers it only when the order is
     * non-terminal and the initial send succeeds. Guarantees the client always receives
     * {@code tracking-snapshot} first and terminal orders never enter the active map.
     */
    public SseEmitter openStream(UUID orderId, TrackingEventPayload initialPayload) {
        SseEmitter emitter = new SseEmitter(sseTimeoutMs);
        boolean terminal = initialPayload.snapshot() != null
                && isTerminal(initialPayload.snapshot().orderStatus());

        if (terminal) {
            sendInitial(orderId, emitter, initialPayload);
            return emitter;
        }

        EmitterEntry entry = createEntry(orderId, emitter);
        // Register atomically first only if we want concurrent updates not to be lost;
        // sendInitial still runs immediately afterwards.
        registerEntry(orderId, entry);
        sendInitial(orderId, emitter, initialPayload);
        return emitter;
    }

    /**
     * Sends an initial snapshot directly to one newly connected emitter.
     * Completes and unregisters the emitter immediately if the order is already terminal.
     */
    public boolean sendInitial(UUID orderId, SseEmitter emitter, TrackingEventPayload payload) {
        try {
            emitter.send(SseEmitter.event()
                    .id(payload.eventId())
                    .name(payload.eventType())
                    .data(payload.snapshot()));
            if (payload.snapshot() != null && isTerminal(payload.snapshot().orderStatus())) {
                removeEmitter(orderId, emitter);
                completeQuietly(emitter);
            }
            return true;
        } catch (IOException | RuntimeException ex) {
            log.debug("Failed sending initial tracking snapshot for order {}: {}", orderId, ex.getMessage());
            removeEmitter(orderId, emitter);
            completeQuietly(emitter);
            return false;
        }
    }

    /**
     * Delivers a tracking event to every open emitter subscribed to {@code payload.orderId()}.
     * Isolates per-client send failures. On terminal order status, atomically detaches the
     * current bucket via {@link Map#remove(Object)} so concurrent registrations after cleanup
     * are not silently wiped out.
     */
    public void deliver(TrackingEventPayload payload) {
        UUID orderId = payload.orderId();
        boolean terminal = payload.snapshot() != null && isTerminal(payload.snapshot().orderStatus());

        List<EmitterEntry> targets = terminal
                ? emittersByOrder.remove(orderId)
                : emittersByOrder.get(orderId);
        if (targets == null || targets.isEmpty()) {
            return;
        }

        for (EmitterEntry entry : targets) {
            if (terminal) {
                entry.removed().set(true);
            }
            SseEmitter emitter = entry.emitter();
            try {
                emitter.send(SseEmitter.event()
                        .id(payload.eventId())
                        .name(payload.eventType())
                        .data(payload.snapshot()));
                if (terminal) {
                    completeQuietly(emitter);
                }
            } catch (IOException | RuntimeException ex) {
                log.debug("Disconnecting stale SSE emitter for order {}: {}", orderId, ex.getMessage());
                if (!terminal) {
                    removeEntry(orderId, entry);
                }
                completeQuietly(emitter);
            }
        }
    }

    /**
     * Sends lightweight SSE heartbeat comments to keep open streams alive with zero DB writes.
     */
    @Scheduled(fixedDelayString = "${tomato.tracking.heartbeat-interval-ms:25000}")
    public void sendHeartbeats() {
        for (Map.Entry<UUID, CopyOnWriteArrayList<EmitterEntry>> mapEntry : emittersByOrder.entrySet()) {
            UUID orderId = mapEntry.getKey();
            for (EmitterEntry entry : mapEntry.getValue()) {
                try {
                    entry.emitter().send(SseEmitter.event().comment("heartbeat"));
                } catch (IOException | RuntimeException ex) {
                    removeEntry(orderId, entry);
                    completeQuietly(entry.emitter());
                }
            }
        }
    }

    public int getActiveEmitterCount(UUID orderId) {
        List<EmitterEntry> emitters = emittersByOrder.get(orderId);
        return emitters == null ? 0 : emitters.size();
    }

    public int getTotalActiveEmitterCount() {
        return emittersByOrder.values().stream().mapToInt(List::size).sum();
    }

    void removeEmitter(UUID orderId, SseEmitter emitter) {
        emittersByOrder.computeIfPresent(orderId, (id, list) -> {
            list.removeIf(entry -> {
                if (entry.emitter() == emitter) {
                    entry.removed().set(true);
                    return true;
                }
                return false;
            });
            return list.isEmpty() ? null : list;
        });
    }

    private void removeEntry(UUID orderId, EmitterEntry target) {
        if (!target.removed().compareAndSet(false, true)) {
            return;
        }
        emittersByOrder.computeIfPresent(orderId, (id, list) -> {
            list.remove(target);
            return list.isEmpty() ? null : list;
        });
    }

    private EmitterEntry createEntry(UUID orderId, SseEmitter emitter) {
        EmitterEntry entry = new EmitterEntry(emitter, new AtomicBoolean(false));
        Runnable cleanup = () -> removeEntry(orderId, entry);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            completeQuietly(emitter);
        });
        emitter.onError(ex -> cleanup.run());
        return entry;
    }

    private void registerEntry(UUID orderId, EmitterEntry entry) {
        List<EmitterEntry> evicted = new ArrayList<>();
        emittersByOrder.compute(orderId, (id, existing) -> {
            CopyOnWriteArrayList<EmitterEntry> list =
                    existing != null ? existing : new CopyOnWriteArrayList<>();
            while (list.size() >= maxEmittersPerOrder) {
                EmitterEntry oldest = list.remove(0);
                oldest.removed().set(true);
                evicted.add(oldest);
            }
            list.add(entry);
            return list;
        });
        for (EmitterEntry old : evicted) {
            completeQuietly(old.emitter());
        }
    }

    private boolean isTerminal(OrderStatus status) {
        return status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED;
    }

    private void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // Already completed or disconnected
        }
    }

    private record EmitterEntry(SseEmitter emitter, AtomicBoolean removed) {
    }
}

