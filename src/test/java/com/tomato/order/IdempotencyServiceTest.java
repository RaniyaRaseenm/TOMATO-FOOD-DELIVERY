package com.tomato.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomato.common.exception.BadRequestException;
import com.tomato.common.exception.ConflictException;
import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderItemRequest;
import com.tomato.order.dto.OrderResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Unit tests for {@link IdempotencyService}: key validation, canonical SHA-256 hashing,
 * replay deserialization, and payload mismatch conflict detection.
 */
class IdempotencyServiceTest {

    private IdempotencyService idempotencyService;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        idempotencyService = new IdempotencyService(mock(JdbcTemplate.class), objectMapper, 24);
    }

    @Test
    void validatesAndNormalizesIdempotencyKey() {
        assertThat(idempotencyService.normalizeAndValidateKey(null)).isNull();
        assertThat(idempotencyService.normalizeAndValidateKey("  abc-123  ")).isEqualTo("abc-123");

        assertThatThrownBy(() -> idempotencyService.normalizeAndValidateKey("   "))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> idempotencyService.normalizeAndValidateKey("x".repeat(256)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void computesSameHashRegardlessOfItemOrderingOrFormatting() {
        UUID restId = UUID.randomUUID();
        UUID itemA = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID itemB = UUID.fromString("00000000-0000-0000-0000-000000000002");

        CreateOrderRequest req1 = new CreateOrderRequest(
                restId,
                List.of(new OrderItemRequest(itemB, 2), new OrderItemRequest(itemA, 1)),
                "  12 MG Road ",
                12.9700,
                77.5900
        );
        CreateOrderRequest req2 = new CreateOrderRequest(
                restId,
                List.of(new OrderItemRequest(itemA, 1), new OrderItemRequest(itemB, 2)),
                "12 MG Road",
                12.97,
                77.59
        );

        String hash1 = idempotencyService.computeCreateOrderHash(req1, Map.of(itemB, 2, itemA, 1));
        String hash2 = idempotencyService.computeCreateOrderHash(req2, Map.of(itemA, 1, itemB, 2));

        assertThat(hash1).hasSize(64).isEqualTo(hash2);
    }

    @Test
    void producesDifferentHashWhenPayloadDiffers() {
        UUID restId = UUID.randomUUID();
        UUID itemA = UUID.randomUUID();
        CreateOrderRequest req = new CreateOrderRequest(
                restId, List.of(new OrderItemRequest(itemA, 1)), "12 MG Road", 12.97, 77.59);

        String h1 = idempotencyService.computeCreateOrderHash(req, Map.of(itemA, 1));
        String h2 = idempotencyService.computeCreateOrderHash(req, Map.of(itemA, 2));

        assertThat(h1).isNotEqualTo(h2);
    }

    @Test
    void verifyHashDeserializesMatchingPayloadAndRejectsMismatch() throws Exception {
        OrderResponse original = new OrderResponse(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null,
                OrderStatus.PLACED, PaymentStatus.PENDING, "Addr", 12.97, 77.59,
                new BigDecimal("299.00"), null, null, null, null, 0L,
                Instant.now(), Instant.now(), List.of(), List.of()
        );
        String json = objectMapper.writeValueAsString(original);

        IdempotencyService.StoredResponse stored = new IdempotencyService.StoredResponse("hash-abc", 201, json);
        OrderResponse deserialized = idempotencyService.verifyHashAndDeserialize(stored, "hash-abc");
        assertThat(deserialized.id()).isEqualTo(original.id());
        assertThat(deserialized.totalAmount()).isEqualByComparingTo("299.00");

        assertThatThrownBy(() -> idempotencyService.verifyHashAndDeserialize(stored, "hash-different"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("different request payload");

        IdempotencyService.StoredResponse pending = new IdempotencyService.StoredResponse("hash-abc", 0, null);
        assertThatThrownBy(() -> idempotencyService.verifyHashAndDeserialize(pending, "hash-abc"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("still being processed");
    }
}

