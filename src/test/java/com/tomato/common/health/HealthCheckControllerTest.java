package com.tomato.common.health;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link HealthCheckController} using Mockito so we can test
 * both UP and DOWN dependency states quickly without turning services on and off.
 */
class HealthCheckControllerTest {

    @Test
    void returnsOkWhenPostgresAndRedisAreUp() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        RedisConnectionFactory redisFactory = mock(RedisConnectionFactory.class);
        RedisConnection redisConnection = mock(RedisConnection.class);

        when(jdbcTemplate.queryForObject("SELECT 1", Integer.class)).thenReturn(1);
        when(redisFactory.getConnection()).thenReturn(redisConnection);
        when(redisConnection.ping()).thenReturn("PONG");

        HealthCheckController controller = new HealthCheckController(jdbcTemplate, redisFactory);
        ResponseEntity<HealthResponse> response = controller.checkHealth();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo("UP");
        assertThat(response.getBody().dependencies())
                .containsEntry("postgresql", "UP")
                .containsEntry("redis", "UP");
    }

    @Test
    void returnsServiceUnavailableWhenPostgresIsDown() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        RedisConnectionFactory redisFactory = mock(RedisConnectionFactory.class);
        RedisConnection redisConnection = mock(RedisConnection.class);

        when(jdbcTemplate.queryForObject("SELECT 1", Integer.class))
                .thenThrow(new RuntimeException("Connection refused"));
        when(redisFactory.getConnection()).thenReturn(redisConnection);
        when(redisConnection.ping()).thenReturn("PONG");

        HealthCheckController controller = new HealthCheckController(jdbcTemplate, redisFactory);
        ResponseEntity<HealthResponse> response = controller.checkHealth();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo("DOWN");
        assertThat(response.getBody().dependencies())
                .containsEntry("postgresql", "DOWN")
                .containsEntry("redis", "UP");
    }

    @Test
    void returnsServiceUnavailableWhenRedisIsDown() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        RedisConnectionFactory redisFactory = mock(RedisConnectionFactory.class);

        when(jdbcTemplate.queryForObject("SELECT 1", Integer.class)).thenReturn(1);
        when(redisFactory.getConnection()).thenThrow(new RuntimeException("Redis unreachable"));

        HealthCheckController controller = new HealthCheckController(jdbcTemplate, redisFactory);
        ResponseEntity<HealthResponse> response = controller.checkHealth();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo("DOWN");
        assertThat(response.getBody().dependencies())
                .containsEntry("postgresql", "UP")
                .containsEntry("redis", "DOWN");
    }
}

