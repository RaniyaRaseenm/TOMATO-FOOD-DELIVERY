package com.tomato.tracking;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * Registers the Redis Pub/Sub listener container for {@code order:tracking:*} when Pub/Sub is enabled.
 */
@Configuration
@ConditionalOnProperty(name = "tomato.tracking.pubsub-enabled", havingValue = "true", matchIfMissing = true)
public class TrackingPubSubConfig {

    @Bean
    public RedisMessageListenerContainer trackingRedisMessageListenerContainer(
            RedisConnectionFactory connectionFactory,
            TrackingPubSubBridge pubSubBridge) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(pubSubBridge, new PatternTopic(TrackingPubSubBridge.CHANNEL_PATTERN));
        return container;
    }
}

