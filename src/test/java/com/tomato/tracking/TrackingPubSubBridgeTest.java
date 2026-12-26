package com.tomato.tracking;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomato.order.OrderStatus;
import com.tomato.tracking.dto.RiderLocationDto;
import com.tomato.tracking.dto.TrackingEventPayload;
import com.tomato.tracking.dto.TrackingSnapshotResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Unit tests for {@link TrackingPubSubBridge} covering Redis channel publishing,
 * JSON round-trip deserialization, malformed message safety, disabled mode, and outage fallback.
 */
@ExtendWith(MockitoExtension.class)
class TrackingPubSubBridgeTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private SseEmitterRegistry emitterRegistry;

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    }

    private TrackingEventPayload samplePayload(UUID orderId) {
        TrackingSnapshotResponse snapshot = new TrackingSnapshotResponse(
                orderId,
                OrderStatus.PICKED_UP,
                true,
                new RiderLocationDto(12.9716, 77.5946),
                Instant.parse("2026-12-24T10:00:00Z"),
                true,
                14,
                Instant.parse("2026-12-24T10:14:00Z"),
                true,
                Instant.parse("2026-12-24T10:00:00Z"),
                "Rider is on the way");
        return new TrackingEventPayload(
                orderId + "-1",
                SseEmitterRegistry.EVENT_LOCATION_UPDATED,
                orderId,
                snapshot,
                Instant.parse("2026-12-24T10:00:01Z"));
    }

    @Test
    void publishesSerializedPayloadToOrderChannelAndDeliversOnMessageRoundTrip() {
        TrackingPubSubBridge bridge = new TrackingPubSubBridge(redisTemplate, objectMapper, emitterRegistry, true);
        UUID orderId = UUID.randomUUID();
        TrackingEventPayload payload = samplePayload(orderId);

        bridge.publish(payload);

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(redisTemplate).convertAndSend(eq("order:tracking:" + orderId), jsonCaptor.capture());
        // No duplicate local delivery when Redis publish succeeds
        verify(emitterRegistry, never()).deliver(any());

        byte[] body = jsonCaptor.getValue().getBytes(StandardCharsets.UTF_8);
        byte[] channel = ("order:tracking:" + orderId).getBytes(StandardCharsets.UTF_8);
        bridge.onMessage(new DefaultMessage(channel, body), "order:tracking:*".getBytes(StandardCharsets.UTF_8));

        ArgumentCaptor<TrackingEventPayload> deliveredCaptor = ArgumentCaptor.forClass(TrackingEventPayload.class);
        verify(emitterRegistry).deliver(deliveredCaptor.capture());
        TrackingEventPayload delivered = deliveredCaptor.getValue();
        assertThat(delivered.orderId()).isEqualTo(orderId);
        assertThat(delivered.eventType()).isEqualTo(SseEmitterRegistry.EVENT_LOCATION_UPDATED);
        assertThat(delivered.snapshot().riderLocation().latitude()).isEqualTo(12.9716);
        assertThat(delivered.snapshot().estimatedArrivalMinutes()).isEqualTo(14);
        assertThat(delivered.snapshot().orderStatus()).isEqualTo(OrderStatus.PICKED_UP);
    }

    @Test
    void fallsBackLocallyWhenPubSubDisabledOrRedisUnavailable() {
        UUID orderId = UUID.randomUUID();
        TrackingEventPayload payload = samplePayload(orderId);

        TrackingPubSubBridge disabledBridge = new TrackingPubSubBridge(redisTemplate, objectMapper, emitterRegistry, false);
        disabledBridge.publish(payload);
        verify(redisTemplate, never()).convertAndSend(anyString(), anyString());
        verify(emitterRegistry).deliver(payload);

        TrackingPubSubBridge enabledBridge = new TrackingPubSubBridge(redisTemplate, objectMapper, emitterRegistry, true);
        doThrow(new RuntimeException("Redis connection lost"))
                .when(redisTemplate).convertAndSend(eq("order:tracking:" + orderId), anyString());

        enabledBridge.publish(payload);
        verify(emitterRegistry, org.mockito.Mockito.times(2)).deliver(payload);
    }

    @Test
    void ignoresNullAndMalformedMessagesSafely() {
        TrackingPubSubBridge bridge = new TrackingPubSubBridge(redisTemplate, objectMapper, emitterRegistry, true);
        bridge.onMessage(null, null);
        bridge.onMessage(
                new DefaultMessage("order:tracking:x".getBytes(StandardCharsets.UTF_8),
                        "{not-valid-json".getBytes(StandardCharsets.UTF_8)),
                null);
        verify(emitterRegistry, never()).deliver(any());
    }
}

