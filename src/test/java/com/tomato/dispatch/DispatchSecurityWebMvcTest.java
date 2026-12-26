package com.tomato.dispatch;

import com.tomato.auth.JwtAuthenticationFilter;
import com.tomato.auth.JwtService;
import com.tomato.auth.RestAccessDeniedHandler;
import com.tomato.auth.RestAuthenticationEntryPoint;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.User;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.config.SecurityConfig;
import com.tomato.config.TomatoProperties;
import com.tomato.dispatch.dto.DispatchOfferResponse;
import com.tomato.dispatch.dto.OrderDispatchSummaryResponse;
import com.tomato.order.OrderStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WebMvc security tests for {@link DispatchController} covering all roles and error statuses.
 */
@WebMvcTest(controllers = DispatchController.class)
@Import({
        DispatchSecurityWebMvcTest.JwtTestConfig.class,
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class
})
class DispatchSecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private DispatchOfferService offerService;

    private String tokenFor(UUID userId, String email, UserRole role) {
        User user = new User(email, "hash", "Test User", role);
        ReflectionTestUtils.setField(user, "id", userId);
        return jwtService.generateToken(user);
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        UUID id = UUID.randomUUID();
        mockMvc.perform(get("/api/riders/offers")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/offers/{id}", id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/offers/{id}/accept", id)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/offers/{id}/reject", id)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/orders/{id}/dispatch-offers", id)).andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesRoleMatrixAcrossDispatchEndpoints() throws Exception {
        UUID id = UUID.randomUUID();
        String customerToken = tokenFor(UUID.randomUUID(), "cust@tomato.local", UserRole.CUSTOMER);
        String restaurantToken = tokenFor(UUID.randomUUID(), "rest@tomato.local", UserRole.RESTAURANT);
        String riderToken = tokenFor(UUID.randomUUID(), "rider@tomato.local", UserRole.RIDER);
        String adminToken = tokenFor(UUID.randomUUID(), "admin@tomato.local", UserRole.ADMIN);

        // CUSTOMER forbidden everywhere
        mockMvc.perform(get("/api/riders/offers").header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/offers/{id}/accept", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/offers/{id}/reject", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/orders/{id}/dispatch-offers", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());

        // RESTAURANT cannot perform rider actions
        mockMvc.perform(get("/api/riders/offers").header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/offers/{id}/accept", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/offers/{id}/reject", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken))
                .andExpect(status().isForbidden());

        // RIDER cannot view order dispatch audit summary
        mockMvc.perform(get("/api/orders/{id}/dispatch-offers", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isForbidden());

        // ADMIN cannot accept/reject rider offers
        mockMvc.perform(post("/api/offers/{id}/accept", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/offers/{id}/reject", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void riderAndAdminHappyPathsAndConflictAndForbiddenResponses() throws Exception {
        UUID offerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        String riderToken = tokenFor(UUID.randomUUID(), "rider@tomato.local", UserRole.RIDER);
        String adminToken = tokenFor(UUID.randomUUID(), "admin@tomato.local", UserRole.ADMIN);

        DispatchOfferResponse accepted = new DispatchOfferResponse(
                offerId, orderId, riderId, restId, "ABC Restaurant", 1.0,
                DispatchOfferStatus.ACCEPTED, Instant.now(), Instant.now().plusSeconds(30), Instant.now());

        when(offerService.acceptOffer(eq(offerId), any(TomatoUserDetails.class))).thenReturn(accepted);
        when(offerService.getOrderDispatchSummary(eq(orderId), any(TomatoUserDetails.class)))
                .thenReturn(new OrderDispatchSummaryResponse(orderId, OrderStatus.READY, riderId, null, List.of(accepted)));

        mockMvc.perform(post("/api/offers/{id}/accept", offerId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mockMvc.perform(get("/api/orders/{id}/dispatch-offers", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignedRiderId").value(riderId.toString()));

        when(offerService.rejectOffer(eq(offerId), any(TomatoUserDetails.class)))
                .thenThrow(new ConflictException("Dispatch offer has already expired"));
        mockMvc.perform(post("/api/offers/{id}/reject", offerId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isConflict());

        when(offerService.getOffer(eq(offerId), any(TomatoUserDetails.class)))
                .thenThrow(new ForbiddenException("You do not have permission to view another rider's offer"));
        mockMvc.perform(get("/api/offers/{id}", offerId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isForbidden());
    }

    @TestConfiguration
    static class JwtTestConfig {
        static final String TEST_SECRET = "tomato-dispatch-webmvc-security-test-secret-32bytes!";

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

