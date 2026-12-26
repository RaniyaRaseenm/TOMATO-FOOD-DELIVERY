package com.tomato.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Best-effort Redis Streams coordinator for M4 automatic dispatch.
 *
 * <p>PostgreSQL ({@code dispatch_jobs} and {@code dispatch_offers}) is the durable source of truth;
 * Redis Streams accelerates asynchronous handoff and {@code dispatch:excluded:{orderId}} mirrors
 * already-tried riders. Every Redis failure is logged and contained so outages never lose work.
 */
@Service
public class DispatchStreamService {

    public static final String DISPATCH_STREAM_KEY = "dispatch:stream";
    public static final String CONSUMER_GROUP = "dispatch-workers";
    public static final String EXCLUDED_KEY_PREFIX = "dispatch:excluded:";

    private static final Logger log = LoggerFactory.getLogger(DispatchStreamService.class);
    private static final Duration EXCLUDED_KEY_TTL = Duration.ofHours(24);

    private final StringRedisTemplate redisTemplate;
    private final boolean streamEnabled;
    private final String streamKey;
    private final String consumerGroup;
    private final String excludedKeyPrefix;
    private final String consumerName;

    @Autowired
    public DispatchStreamService(
            StringRedisTemplate redisTemplate,
            @Value("${tomato.dispatch.stream-enabled:true}") boolean streamEnabled) {
        this(redisTemplate, streamEnabled, DISPATCH_STREAM_KEY, CONSUMER_GROUP, EXCLUDED_KEY_PREFIX);
    }

    DispatchStreamService(
            StringRedisTemplate redisTemplate,
            boolean streamEnabled,
            String streamKey,
            String consumerGroup,
            String excludedKeyPrefix) {
        this.redisTemplate = redisTemplate;
        this.streamEnabled = streamEnabled;
        this.streamKey = streamKey;
        this.consumerGroup = consumerGroup;
        this.excludedKeyPrefix = excludedKeyPrefix;
        this.consumerName = "worker-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * Ensures the consumer group exists (creates the stream if absent). Safe to call repeatedly.
     */
    public void ensureConsumerGroup() {
        if (!streamEnabled) {
            return;
        }
        try {
            redisTemplate.opsForStream().createGroup(streamKey, ReadOffset.from("0-0"), consumerGroup);
            log.info("Created Redis stream consumer group '{}' on '{}'", consumerGroup, streamKey);
        } catch (RuntimeException ex) {
            if (!hasCauseContaining(ex, "BUSYGROUP")) {
                log.warn("Unable to initialize Redis dispatch stream group: {}", rootMessage(ex));
            }
        }
    }

    /**
     * Publishes an async dispatch trigger message to {@code dispatch:stream}.
     */
    public void publishDispatchRequest(UUID orderId, String reason) {
        if (!streamEnabled) {
            return;
        }
        try {
            Map<String, String> payload = Map.of(
                    "orderId", orderId.toString(),
                    "reason", reason == null ? "READY" : reason,
                    "requestedAt", Long.toString(Instant.now().toEpochMilli())
            );
            redisTemplate.opsForStream().add(StreamRecords.newRecord()
                    .in(streamKey)
                    .ofMap(payload));
        } catch (RuntimeException ex) {
            log.warn("Failed to publish order {} to Redis stream '{}'; PostgreSQL recovery job will handle it: {}",
                    orderId, streamKey, ex.getMessage());
        }
    }

    /**
     * Reads up to {@code batchSize} unread messages from the consumer group.
     */
    public List<StreamDispatchMessage> readPendingMessages(int batchSize) {
        if (!streamEnabled) {
            return List.of();
        }
        try {
            List<MapRecord<String, Object, Object>> records = redisTemplate.opsForStream().read(
                    Consumer.from(consumerGroup, consumerName),
                    StreamReadOptions.empty().count(batchSize),
                    StreamOffset.create(streamKey, ReadOffset.lastConsumed())
            );
            if (records == null || records.isEmpty()) {
                return List.of();
            }
            List<StreamDispatchMessage> messages = new ArrayList<>();
            for (MapRecord<String, Object, Object> record : records) {
                Object rawOrderId = record.getValue().get("orderId");
                if (rawOrderId == null) {
                    acknowledge(record.getId());
                    continue;
                }
                try {
                    messages.add(new StreamDispatchMessage(
                            record.getId(),
                            UUID.fromString(rawOrderId.toString())));
                } catch (IllegalArgumentException ex) {
                    log.warn("Discarding malformed dispatch stream message {}: {}", record.getId(), rawOrderId);
                    acknowledge(record.getId());
                }
            }
            return messages;
        } catch (RuntimeException ex) {
            if (hasCauseContaining(ex, "NOGROUP")) {
                ensureConsumerGroup();
            } else {
                log.warn("Failed to read from Redis dispatch stream '{}': {}", streamKey, rootMessage(ex));
            }
            return List.of();
        }
    }

    public void acknowledge(RecordId recordId) {
        if (!streamEnabled || recordId == null) {
            return;
        }
        try {
            redisTemplate.opsForStream().acknowledge(streamKey, consumerGroup, recordId);
        } catch (RuntimeException ex) {
            log.warn("Failed to acknowledge Redis stream message {}: {}", recordId, ex.getMessage());
        }
    }

    /**
     * Best-effort mirror of excluded riders in Redis ({@code dispatch:excluded:{orderId}}).
     * PostgreSQL {@code dispatch_offers} remains the authoritative exclusion source.
     */
    public void recordExcludedRider(UUID orderId, UUID riderId) {
        String key = excludedKeyPrefix + orderId;
        try {
            redisTemplate.opsForSet().add(key, riderId.toString());
            redisTemplate.expire(key, EXCLUDED_KEY_TTL);
        } catch (RuntimeException ex) {
            log.warn("Failed to mirror excluded rider {} for order {} in Redis: {}",
                    riderId, orderId, ex.getMessage());
        }
    }

    private boolean hasCauseContaining(Throwable ex, String token) {
        Throwable current = ex;
        while (current != null) {
            String msg = current.getMessage();
            if (msg != null && msg.contains(token)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String rootMessage(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? "" : current.getMessage();
    }

    public record StreamDispatchMessage(RecordId recordId, UUID orderId) {
    }
}

