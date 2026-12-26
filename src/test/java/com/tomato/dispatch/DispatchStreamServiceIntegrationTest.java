package com.tomato.dispatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessagesSummary;
import org.springframework.data.redis.connection.stream.StreamInfo;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Isolated Redis 7 integration tests for {@link DispatchStreamService}.
 *
 * <p>Safety guarantees:
 * <ul>
 *   <li>Requires an explicit isolated Redis port via {@code -Dtest.stream.redis.port=<port>}
 *       or {@code TEST_STREAM_REDIS_PORT}; skips safely when unset.</li>
 *   <li>Refuses to run against the shared application Redis port ({@code 6379}).</li>
 *   <li>Uses unique UUID-based stream key, consumer group, and excluded-rider prefix per test.</li>
 *   <li>Never invokes {@code FLUSHDB} or {@code FLUSHALL}; deletes only keys created by the test.</li>
 * </ul>
 */
class DispatchStreamServiceIntegrationTest {

    private static final int FORBIDDEN_SHARED_REDIS_PORT = 6379;

    private static String redisHost;
    private static int redisPort;

    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redisTemplate;
    private String streamKey;
    private String consumerGroup;
    private String excludedKeyPrefix;
    private DispatchStreamService streamService;
    private final Set<String> createdKeys = new LinkedHashSet<>();

    @BeforeAll
    static void resolveIsolatedRedisEndpoint() {
        redisHost = System.getProperty("test.stream.redis.host", "127.0.0.1");
        String rawPort = System.getProperty("test.stream.redis.port");
        if (rawPort == null || rawPort.isBlank()) {
            rawPort = System.getenv("TEST_STREAM_REDIS_PORT");
        }

        Assumptions.assumeTrue(
                rawPort != null && !rawPort.isBlank(),
                "Skipping isolated Redis Streams test: set -Dtest.stream.redis.port=<port> (not 6379)");

        redisPort = Integer.parseInt(rawPort.trim());
        if (redisPort == FORBIDDEN_SHARED_REDIS_PORT) {
            throw new IllegalStateException(
                    "Refusing to run DispatchStreamServiceIntegrationTest against shared Redis port 6379");
        }
        if (redisPort <= 0 || redisPort > 65535) {
            throw new IllegalStateException("Invalid isolated Redis port: " + redisPort);
        }
    }

    @BeforeEach
    void setUp() {
        connectionFactory = new LettuceConnectionFactory(redisHost, redisPort);
        connectionFactory.afterPropertiesSet();

        redisTemplate = new StringRedisTemplate(connectionFactory);
        redisTemplate.afterPropertiesSet();

        Properties serverInfo = redisTemplate.execute(
                (RedisCallback<Properties>) connection -> connection.serverCommands().info("server"));
        assertThat(serverInfo).isNotNull();
        assertThat(serverInfo.getProperty("redis_version", "")).startsWith("7.");

        String testToken = UUID.randomUUID().toString();
        streamKey = "dispatch:stream:test:" + testToken;
        consumerGroup = "dispatch-workers-test-" + testToken.substring(0, 8);
        excludedKeyPrefix = "dispatch:excluded:test:" + testToken + ":";
        createdKeys.add(streamKey);

        streamService = new DispatchStreamService(
                redisTemplate, true, streamKey, consumerGroup, excludedKeyPrefix);
    }

    @AfterEach
    void tearDown() {
        for (String key : createdKeys) {
            try {
                redisTemplate.delete(key);
            } catch (RuntimeException ignored) {
                // Best-effort cleanup of test-owned keys only
            }
        }
        createdKeys.clear();
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @Test
    void createsConsumerGroupViaXGroupCreate() {
        streamService.ensureConsumerGroup();

        StreamInfo.XInfoGroups groups = redisTemplate.opsForStream().groups(streamKey);
        assertThat(groups).isNotNull();
        assertThat(groups.groupCount()).isEqualTo(1);
        assertThat(groups.get(0).groupName()).isEqualTo(consumerGroup);
    }

    @Test
    void handlesRepeatedEnsureConsumerGroupBusyGroupSafely() {
        streamService.ensureConsumerGroup();

        assertThatCode(() -> {
            streamService.ensureConsumerGroup();
            streamService.ensureConsumerGroup();
        }).doesNotThrowAnyException();

        StreamInfo.XInfoGroups groups = redisTemplate.opsForStream().groups(streamKey);
        assertThat(groups).isNotNull();
        assertThat(groups.groupCount()).isEqualTo(1);
        assertThat(groups.get(0).groupName()).isEqualTo(consumerGroup);
    }

    @Test
    void publishesDispatchRequestUsingXAddWithExpectedFieldsAndDefaultReason() {
        UUID orderId1 = UUID.randomUUID();
        UUID orderId2 = UUID.randomUUID();

        streamService.publishDispatchRequest(orderId1, "ORDER_READY");
        streamService.publishDispatchRequest(orderId2, null);

        Long size = redisTemplate.opsForStream().size(streamKey);
        assertThat(size).isEqualTo(2L);

        List<MapRecord<String, Object, Object>> entries =
                redisTemplate.opsForStream().range(streamKey, org.springframework.data.domain.Range.unbounded());
        assertThat(entries).hasSize(2);

        Map<Object, Object> first = entries.get(0).getValue();
        assertThat(first.get("orderId")).isEqualTo(orderId1.toString());
        assertThat(first.get("reason")).isEqualTo("ORDER_READY");
        assertThat(Long.parseLong(first.get("requestedAt").toString())).isPositive();

        Map<Object, Object> second = entries.get(1).getValue();
        assertThat(second.get("orderId")).isEqualTo(orderId2.toString());
        assertThat(second.get("reason")).isEqualTo("READY");
        assertThat(Long.parseLong(second.get("requestedAt").toString())).isPositive();
    }

    @Test
    void readsNewMessagesUsingXReadGroupAndDoesNotRedeliverToSameGroup() {
        streamService.ensureConsumerGroup();
        UUID orderId1 = UUID.randomUUID();
        UUID orderId2 = UUID.randomUUID();

        streamService.publishDispatchRequest(orderId1, "ORDER_READY");
        streamService.publishDispatchRequest(orderId2, "OFFER_REJECTED");

        List<DispatchStreamService.StreamDispatchMessage> firstRead = streamService.readPendingMessages(10);
        assertThat(firstRead).hasSize(2);
        assertThat(firstRead.get(0).orderId()).isEqualTo(orderId1);
        assertThat(firstRead.get(0).recordId()).isNotNull();
        assertThat(firstRead.get(1).orderId()).isEqualTo(orderId2);
        assertThat(firstRead.get(1).recordId()).isNotNull();

        List<DispatchStreamService.StreamDispatchMessage> secondRead = streamService.readPendingMessages(10);
        assertThat(secondRead).isEmpty();
    }

    @Test
    void acknowledgesProcessedMessagesUsingXAckAndClearsPendingEntriesList() {
        streamService.ensureConsumerGroup();
        UUID orderId = UUID.randomUUID();
        streamService.publishDispatchRequest(orderId, "ORDER_READY");

        List<DispatchStreamService.StreamDispatchMessage> messages = streamService.readPendingMessages(10);
        assertThat(messages).hasSize(1);

        PendingMessagesSummary beforeAck = redisTemplate.opsForStream().pending(streamKey, consumerGroup);
        assertThat(beforeAck).isNotNull();
        assertThat(beforeAck.getTotalPendingMessages()).isEqualTo(1L);

        streamService.acknowledge(messages.get(0).recordId());

        PendingMessagesSummary afterAck = redisTemplate.opsForStream().pending(streamKey, consumerGroup);
        assertThat(afterAck).isNotNull();
        assertThat(afterAck.getTotalPendingMessages()).isZero();
    }

    @Test
    void handlesMalformedStreamRecordsSafelyAndAcknowledgesThemWithoutDroppingValidOnes() {
        streamService.ensureConsumerGroup();
        UUID validOrderId = UUID.randomUUID();

        // Record without orderId field
        redisTemplate.opsForStream().add(StreamRecords.newRecord()
                .in(streamKey)
                .ofMap(Map.of("reason", "MISSING_ORDER_ID")));
        // Record with non-UUID orderId
        redisTemplate.opsForStream().add(StreamRecords.newRecord()
                .in(streamKey)
                .ofMap(Map.of("orderId", "not-a-valid-uuid", "reason", "MALFORMED")));
        // Valid record
        streamService.publishDispatchRequest(validOrderId, "ORDER_READY");

        List<DispatchStreamService.StreamDispatchMessage> messages = streamService.readPendingMessages(10);
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0).orderId()).isEqualTo(validOrderId);

        // Both malformed records must already be acknowledged; only the valid message remains pending
        PendingMessagesSummary pending = redisTemplate.opsForStream().pending(streamKey, consumerGroup);
        assertThat(pending).isNotNull();
        assertThat(pending.getTotalPendingMessages()).isEqualTo(1L);

        streamService.acknowledge(messages.get(0).recordId());
        PendingMessagesSummary afterValidAck = redisTemplate.opsForStream().pending(streamKey, consumerGroup);
        assertThat(afterValidAck).isNotNull();
        assertThat(afterValidAck.getTotalPendingMessages()).isZero();
    }

    @Test
    void recordsAndRetrievesExcludedRiderIdsWithTtl() {
        UUID orderId = UUID.randomUUID();
        UUID riderA = UUID.randomUUID();
        UUID riderB = UUID.randomUUID();
        String excludedKey = excludedKeyPrefix + orderId;
        createdKeys.add(excludedKey);

        streamService.recordExcludedRider(orderId, riderA);
        streamService.recordExcludedRider(orderId, riderB);
        streamService.recordExcludedRider(orderId, riderA); // duplicate idempotent add

        Set<String> stored = redisTemplate.opsForSet().members(excludedKey);
        assertThat(stored).containsExactlyInAnyOrder(riderA.toString(), riderB.toString());

        Long ttlSeconds = redisTemplate.getExpire(excludedKey);
        assertThat(ttlSeconds).isNotNull().isPositive().isLessThanOrEqualTo(86_400L);
    }

    @Test
    void doesNotAcknowledgeMessagesBeforeExplicitAcknowledgeCall() {
        streamService.ensureConsumerGroup();
        UUID orderId1 = UUID.randomUUID();
        UUID orderId2 = UUID.randomUUID();

        streamService.publishDispatchRequest(orderId1, "ORDER_READY");
        streamService.publishDispatchRequest(orderId2, "OFFER_EXPIRED");

        List<DispatchStreamService.StreamDispatchMessage> messages = streamService.readPendingMessages(10);
        assertThat(messages).hasSize(2);

        PendingMessagesSummary pendingBeforeAnyAck = redisTemplate.opsForStream().pending(streamKey, consumerGroup);
        assertThat(pendingBeforeAnyAck).isNotNull();
        assertThat(pendingBeforeAnyAck.getTotalPendingMessages()).isEqualTo(2L);

        streamService.acknowledge(messages.get(0).recordId());

        PendingMessagesSummary pendingAfterOneAck = redisTemplate.opsForStream().pending(streamKey, consumerGroup);
        assertThat(pendingAfterOneAck).isNotNull();
        assertThat(pendingAfterOneAck.getTotalPendingMessages()).isEqualTo(1L);

        streamService.acknowledge(messages.get(1).recordId());

        PendingMessagesSummary pendingAfterAllAck = redisTemplate.opsForStream().pending(streamKey, consumerGroup);
        assertThat(pendingAfterAllAck).isNotNull();
        assertThat(pendingAfterAllAck.getTotalPendingMessages()).isZero();
    }

    @Test
    void recoversMissingConsumerGroupOnReadAndRespectsStreamDisabledFlag() {
        // Reading before group creation hits NOGROUP and recreates the group safely
        List<DispatchStreamService.StreamDispatchMessage> initial = streamService.readPendingMessages(10);
        assertThat(initial).isEmpty();
        assertThat(redisTemplate.opsForStream().groups(streamKey).groupCount()).isEqualTo(1);

        // Disabled service performs no Redis writes or reads
        String disabledStream = "dispatch:stream:test:disabled:" + UUID.randomUUID();
        createdKeys.add(disabledStream);
        DispatchStreamService disabled = new DispatchStreamService(
                redisTemplate, false, disabledStream, consumerGroup, excludedKeyPrefix);
        disabled.ensureConsumerGroup();
        disabled.publishDispatchRequest(UUID.randomUUID(), "ORDER_READY");
        assertThat(disabled.readPendingMessages(10)).isEmpty();
        assertThat(redisTemplate.hasKey(disabledStream)).isFalse();
    }
}

