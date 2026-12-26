package com.tomato.common.health;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Custom health-check endpoint ({@code GET /api/health}) that actively verifies
 * live connectivity to both PostgreSQL and Redis.
 *
 * <p>Returns HTTP 200 ({@code UP}) when both dependencies respond, or HTTP 503
 * ({@code DOWN}) if either dependency is unreachable.
 */
@RestController
@RequestMapping("/api/health")
public class HealthCheckController {

    private static final Logger log = LoggerFactory.getLogger(HealthCheckController.class);

    private final JdbcTemplate jdbcTemplate;
    private final RedisConnectionFactory redisConnectionFactory;

    public HealthCheckController(
            JdbcTemplate jdbcTemplate,
            RedisConnectionFactory redisConnectionFactory) {
        this.jdbcTemplate = jdbcTemplate;
        this.redisConnectionFactory = redisConnectionFactory;
    }

    @GetMapping
    public ResponseEntity<HealthResponse> checkHealth() {
        Map<String, String> dependencies = new LinkedHashMap<>();

        boolean postgresUp = checkPostgres();
        boolean redisUp = checkRedis();

        dependencies.put("postgresql", postgresUp ? "UP" : "DOWN");
        dependencies.put("redis", redisUp ? "UP" : "DOWN");

        boolean allUp = postgresUp && redisUp;
        HealthResponse response = new HealthResponse(
                "tomato-food-delivery",
                allUp ? "UP" : "DOWN",
                Instant.now(),
                dependencies
        );

        HttpStatus status = allUp ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE;
        return ResponseEntity.status(status).body(response);
    }

    private boolean checkPostgres() {
        try {
            Integer result = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            return Integer.valueOf(1).equals(result);
        } catch (Exception ex) {
            log.warn("PostgreSQL health check failed: {}", ex.getMessage());
            return false;
        }
    }

    private boolean checkRedis() {
        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            String pong = connection.ping();
            return "PONG".equalsIgnoreCase(pong);
        } catch (Exception ex) {
            log.warn("Redis health check failed: {}", ex.getMessage());
            return false;
        }
    }
}

