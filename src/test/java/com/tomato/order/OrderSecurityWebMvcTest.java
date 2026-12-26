package com.tomato.order;

import com.tomato.auth.JwtAuthenticationFilter;
import com.tomato.auth.JwtService;
import com.tomato.auth.RestAccessDeniedHandler;
import com.tomato.auth.RestAuthenticationEntryPoint;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.User;
import com.tomato.auth.UserRole;
import com.tomato.config.SecurityConfig;
import com.tomato.config.TomatoProperties;
import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderResponse;
import com.tomato.order.dto.OrderStatusHistoryResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WebMvc security tests for {@link OrderController} exercising JWT authentication,
 * RBAC enforcement, validation, optimistic lock conflicts, and idempotency headers.
 */
@WebMvcTest(controllers = OrderController.class)
@Import({
        OrderSecurityWebMvcTest.JwtTestConfig.class,
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class
})
class OrderSecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private OrderService orderService;

    private String tokenFor(UUID userId, String email, UserRole role) {
        User user = new User(email, "hash", "Test User", role);
        ReflectionTestUtils.setField(user, "id", userId);
        return jwtService.generateToken(user);
    }

    private OrderResponse sampleResponse(UUID orderId, UUID customerId, UUID restaurantId, OrderStatus status) {
        return new OrderResponse(
                orderId, customerId, restaurantId, null,
                status, PaymentStatus.PENDING, "12 MG Rd", 12.97, 77.59,
                new BigDecimal("299.00"), null, null, null, null, 0L,
                Instant.now(), Instant.now(), List.of(), List.of()
        );
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/orders/my"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/orders/{id}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void customerCreatesOrderAndReplaySetsIdempotencyHeader() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String token = tokenFor(customerId, "cust@tomato.local", UserRole.CUSTOMER);

        OrderResponse response = sampleResponse(orderId, customerId, restId, OrderStatus.PLACED);
        when(orderService.createOrder(any(CreateOrderRequest.class), eq("key-123"), any(TomatoUserDetails.class)))
                .thenReturn(new OrderService.OrderCreationResult(response, false))
                .thenReturn(new OrderService.OrderCreationResult(response, true));

        String body = """
                {
                  "restaurantId": "%s",
                  "items": [{ "menuItemId": "%s", "quantity": 1 }],
                  "deliveryAddress": "12 MG Rd",
                  "deliveryLat": 12.97,
                  "deliveryLng": 77.59
                }
                """.formatted(restId, itemId);

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", "key-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotency-Replayed"))
                .andExpect(jsonPath("$.id").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("PLACED"));

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", "key-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(orderId.toString()));
    }

    @Test
    void validationRejectsEmptyItemsAndMissingCoordinatesWith400() throws Exception {
        String token = tokenFor(UUID.randomUUID(), "cust@tomato.local", UserRole.CUSTOMER);

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "restaurantId": "%s", "items": [] }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.items").exists())
                .andExpect(jsonPath("$.fieldErrors.deliveryLat").exists())
                .andExpect(jsonPath("$.fieldErrors.deliveryLng").exists());

        mockMvc.perform(get("/api/orders/not-a-uuid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void enforcesRoleMatrixAcrossOrderEndpoints() throws Exception {
        UUID orderId = UUID.randomUUID();
        String customerToken = tokenFor(UUID.randomUUID(), "cust@tomato.local", UserRole.CUSTOMER);
        String restaurantToken = tokenFor(UUID.randomUUID(), "rest@tomato.local", UserRole.RESTAURANT);
        String riderToken = tokenFor(UUID.randomUUID(), "rider@tomato.local", UserRole.RIDER);

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "restaurantId": "%s",
                                  "items": [{ "menuItemId": "%s", "quantity": 1 }],
                                  "deliveryLat": 12.97,
                                  "deliveryLng": 77.59
                                }
                                """.formatted(UUID.randomUUID(), UUID.randomUUID())))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/orders/{id}/accept", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/orders/{id}/ready", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/orders/{id}/pickup", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/orders/{id}/deliver", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/orders/{id}/accept", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/orders/{id}/cancel", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void optimisticLockFailureMapsTo409AndHistoryEndpointReturns200() throws Exception {
        UUID orderId = UUID.randomUUID();
        String adminToken = tokenFor(UUID.randomUUID(), "admin@tomato.local", UserRole.ADMIN);

        when(orderService.markReady(eq(orderId), any(TomatoUserDetails.class)))
                .thenThrow(new ObjectOptimisticLockingFailureException(Order.class, orderId));

        mockMvc.perform(patch("/api/orders/{id}/ready", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        when(orderService.getOrderHistory(eq(orderId), any(TomatoUserDetails.class)))
                .thenReturn(List.of(new OrderStatusHistoryResponse(
                        UUID.randomUUID(), null, OrderStatus.PLACED, UUID.randomUUID(),
                        "CUSTOMER", "Order placed", Instant.now())));

        mockMvc.perform(get("/api/orders/{id}/history", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].toStatus").value("PLACED"));
    }

    @TestConfiguration
    static class JwtTestConfig {
        static final String TEST_SECRET = "tomato-order-webmvc-security-test-secret-32bytes!";

        @Bean
        TomatoProperties tomatoProperties() {
            return new TomatoProperties(
                    new TomatoProperties.Jwt(TEST_SECRET, 3_600_000),
                    new TomatoProperties.Rider(2, 60),
                    new TomatoProperties.Dispatch(30),
                    new TomatoProperties.Payment("webhook-secret", 300),
                    new TomatoProperties.Ai("none", "", "", "")
            );
        }
    }
}

