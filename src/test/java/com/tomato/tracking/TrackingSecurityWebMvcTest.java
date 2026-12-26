package com.tomato.tracking;

import com.tomato.auth.JwtAuthenticationFilter;
import com.tomato.auth.JwtService;
import com.tomato.auth.RestAccessDeniedHandler;
import com.tomato.auth.RestAuthenticationEntryPoint;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.User;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.config.SecurityConfig;
import com.tomato.config.TomatoProperties;
import com.tomato.order.OrderStatus;
import com.tomato.tracking.dto.RiderLocationDto;
import com.tomato.tracking.dto.TrackingSnapshotResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WebMvc security tests for {@link TrackingController}.
 */
@WebMvcTest(controllers = TrackingController.class)
@Import({
        TrackingSecurityWebMvcTest.JwtTestConfig.class,
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class
})
class TrackingSecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private TrackingService trackingService;

    private String tokenFor(UUID userId, String email, UserRole role) {
        User user = new User(email, "hash", "Test User", role);
        ReflectionTestUtils.setField(user, "id", userId);
        return jwtService.generateToken(user);
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        UUID orderId = UUID.randomUUID();
        mockMvc.perform(get("/api/orders/{id}/track", orderId)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/orders/{id}/track/snapshot", orderId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesRoleMatrixAndOwnership() throws Exception {
        UUID orderId = UUID.randomUUID();
        String restaurantToken = tokenFor(UUID.randomUUID(), "rest@tomato.local", UserRole.RESTAURANT);
        String riderToken = tokenFor(UUID.randomUUID(), "rider@tomato.local", UserRole.RIDER);
        String otherCustomerToken = tokenFor(UUID.randomUUID(), "c2@tomato.local", UserRole.CUSTOMER);

        mockMvc.perform(get("/api/orders/{id}/track", orderId)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/orders/{id}/track/snapshot", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isForbidden());

        when(trackingService.subscribe(eq(orderId), any(TomatoUserDetails.class)))
                .thenThrow(new ForbiddenException("You do not have permission to track this order"));
        when(trackingService.getTrackingSnapshot(eq(orderId), any(TomatoUserDetails.class)))
                .thenThrow(new ForbiddenException("You do not have permission to track this order"));

        mockMvc.perform(get("/api/orders/{id}/track", orderId)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherCustomerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/orders/{id}/track/snapshot", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherCustomerToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void startsSseStreamOnTrackAndReturnsJsonOnSnapshot() throws Exception {
        UUID orderId = UUID.randomUUID();
        String customerToken = tokenFor(UUID.randomUUID(), "c@tomato.local", UserRole.CUSTOMER);
        String adminToken = tokenFor(UUID.randomUUID(), "admin@tomato.local", UserRole.ADMIN);

        TrackingSnapshotResponse snapshot = new TrackingSnapshotResponse(
                orderId, OrderStatus.PICKED_UP, true,
                new RiderLocationDto(12.9716, 77.5946), Instant.now(),
                true, 16, Instant.now().plusSeconds(960), true, Instant.now(),
                "Rider is on the way (ETA is an estimate)");

        when(trackingService.getTrackingSnapshot(eq(orderId), any(TomatoUserDetails.class)))
                .thenReturn(snapshot);
        when(trackingService.subscribe(eq(orderId), any(TomatoUserDetails.class)))
                .thenReturn(new SseEmitter(60_000L));

        mockMvc.perform(get("/api/orders/{id}/track", orderId)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(request().asyncStarted());

        mockMvc.perform(get("/api/orders/{id}/track/snapshot", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.orderStatus").value("PICKED_UP"))
                .andExpect(jsonPath("$.riderAssigned").value(true))
                .andExpect(jsonPath("$.riderLocation.latitude").value(12.9716))
                .andExpect(jsonPath("$.estimatedArrivalMinutes").value(16))
                .andExpect(jsonPath("$.trackingAvailable").value(true));

        mockMvc.perform(get("/api/orders/{id}/track", orderId)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(request().asyncStarted());
    }

    @TestConfiguration
    static class JwtTestConfig {
        static final String TEST_SECRET = "tomato-tracking-webmvc-security-test-secret-32bytes!";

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

