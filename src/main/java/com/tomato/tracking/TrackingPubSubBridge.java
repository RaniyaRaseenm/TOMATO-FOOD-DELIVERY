package com.tomato.tracking;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.tracking.dto.TrackingEventPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Publishes tracking events to Redis Pub/Sub ({@code order:tracking:<orderId>}) for multi-instance
 * fan-out and handles incoming messages by forwarding them to {@link SseEmitterRegistry}.
 *
 * <p>PostgreSQL and Redis GEO remain authoritative; if Redis Pub/Sub is unavailable, events fall
 * back cleanly to local connected emitters without duplicate delivery.
 */
@Service
public class TrackingPubSubBridge implements MessageListener {

    public static final String CHANNEL_PREFIX = "order:tracking:";
    public static final String CHANNEL_PATTERN = CHANNEL_PREFIX + "*";

    private static final Logger log = LoggerFactory.getLogger(TrackingPubSubBridge.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final SseEmitterRegistry emitterRegistry;
    private final boolean pubSubEnabled;

    public TrackingPubSubBridge(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            SseEmitterRegistry emitterRegistry,
            @Value("${tomato.tracking.pubsub-enabled:true}") boolean pubSubEnabled) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.emitterRegistry = emitterRegistry;
        this.pubSubEnabled = pubSubEnabled;
    }

    /**
     * Publishes one tracking event via Redis Pub/Sub (falling back locally if disabled or Redis fails).
     */
    public void publish(TrackingEventPayload payload) {
        if (!pubSubEnabled) {
            emitterRegistry.deliver(payload);
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(payload);
            redisTemplate.convertAndSend(channelFor(payload.orderId()), json);
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException ex) {
            log.warn("Redis Pub/Sub publish failed for order {}; delivering to local SSE clients: {}",
                    payload.orderId(), ex.getMessage());
            emitterRegistry.deliver(payload);
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null || message.getBody() == null) {
            return;
        }
        try {
            String json = new String(message.getBody(), StandardCharsets.UTF_8);
            TrackingEventPayload payload = objectMapper.readValue(json, TrackingEventPayload.class);
            if (payload != null && payload.orderId() != null) {
                emitterRegistry.deliver(payload);
            }
        } catch (Exception ex) {
            log.warn("Failed to deserialize tracking Pub/Sub message: {}", ex.getMessage());
        }
    }

    public static String channelFor(UUID orderId) {
        return CHANNEL_PREFIX + orderId;
    }
}

