package com.tomato.support;

import com.tomato.auth.JwtAuthenticationFilter;
import com.tomato.auth.JwtService;
import com.tomato.auth.RestAccessDeniedHandler;
import com.tomato.auth.RestAuthenticationEntryPoint;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.User;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.config.SecurityConfig;
import com.tomato.config.TomatoProperties;
import com.tomato.dispatch.DispatchJobStatus;
import com.tomato.order.OrderStatus;
import com.tomato.order.PaymentStatus;
import com.tomato.support.dto.SupportAskRequest;
import com.tomato.support.dto.SupportAskResponse;
import com.tomato.support.dto.SupportFactsResponse;
import com.tomato.tracking.dto.RiderLocationDto;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WebMvc security and validation tests for {@link SupportController}.
 */
@WebMvcTest(controllers = SupportController.class)
@Import({
        SupportSecurityWebMvcTest.JwtTestConfig.class,
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class
})
class SupportSecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private SupportService supportService;

    private String tokenFor(UUID userId, String email, UserRole role) {
        User user = new User(email, "hash", "Test User", role);
        ReflectionTestUtils.setField(user, "id", userId);
        return jwtService.generateToken(user);
    }

    private SupportAskResponse sampleResponse(UUID orderId) {
        SupportFactsResponse facts = new SupportFactsResponse(
                orderId, "Spice Hub", OrderStatus.PICKED_UP, PaymentStatus.SUCCEEDED,
                new BigDecimal("299.00"), Instant.now(), true,
                new RiderLocationDto(12.9716, 77.5946), true, true, 12,
                Instant.now().plusSeconds(720), "Rider is on the way",
                DispatchJobStatus.ASSIGNED, 1, 0, 0, 0, null, null,
                List.of(), List.of(), Instant.now());
        return new SupportAskResponse(
                "Order is PICKED_UP with ETA 12 minute(s).",
                true,
                SupportAskResponse.MODE_FALLBACK,
                GroundedSupportResponder.INTENT_ETA,
                facts
        );
    }

    @Test
    void unauthenticatedRequestReturns401() throws Exception {
        mockMvc.perform(post("/api/support/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + UUID.randomUUID() + "\",\"question\":\"Where is my order?\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesRoleMatrixOwnershipAndNotFound() throws Exception {
        UUID orderId = UUID.randomUUID();
        String restaurantToken = tokenFor(UUID.randomUUID(), "rest@tomato.local", UserRole.RESTAURANT);
        String riderToken = tokenFor(UUID.randomUUID(), "rider@tomato.local", UserRole.RIDER);
        String otherCustomerToken = tokenFor(UUID.randomUUID(), "c2@tomato.local", UserRole.CUSTOMER);
        String body = "{\"orderId\":\"" + orderId + "\",\"question\":\"Where is my order?\"}";

        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        when(supportService.ask(any(SupportAskRequest.class), any(TomatoUserDetails.class)))
                .thenThrow(new ForbiddenException("You do not have permission to ask support about this order"));
        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherCustomerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        when(supportService.ask(any(SupportAskRequest.class), any(TomatoUserDetails.class)))
                .thenThrow(new ResourceNotFoundException("Order not found"));
        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherCustomerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
    }

    @Test
    void validatesRequestBodyAndAllowsCustomerAndAdmin() throws Exception {
        UUID orderId = UUID.randomUUID();
        String customerToken = tokenFor(UUID.randomUUID(), "c@tomato.local", UserRole.CUSTOMER);
        String adminToken = tokenFor(UUID.randomUUID(), "admin@tomato.local", UserRole.ADMIN);

        // Missing orderId
        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Where is my order?\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.orderId").exists());

        // Blank question
        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + orderId + "\",\"question\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.question").exists());

        // Overlong question (>500 chars)
        String tooLong = "a".repeat(501);
        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + orderId + "\",\"question\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.question").exists());

        // Malformed JSON
        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad-json"))
                .andExpect(status().isBadRequest());

        when(supportService.ask(any(SupportAskRequest.class), any(TomatoUserDetails.class)))
                .thenReturn(sampleResponse(orderId));

        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + orderId + "\",\"question\":\"When will my order arrive?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grounded").value(true))
                .andExpect(jsonPath("$.responseMode").value("grounded-fallback"))
                .andExpect(jsonPath("$.questionIntent").value("ETA"))
                .andExpect(jsonPath("$.facts.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.facts.estimatedArrivalMinutes").value(12));

        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + orderId + "\",\"question\":\"Where is my order?\"}"))
                .andExpect(status().isOk());
    }

    @TestConfiguration
    static class JwtTestConfig {
        static final String TEST_SECRET = "tomato-support-webmvc-security-test-secret-32bytes!";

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

