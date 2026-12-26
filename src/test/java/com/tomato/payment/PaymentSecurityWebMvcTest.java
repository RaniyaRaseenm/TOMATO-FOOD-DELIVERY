package com.tomato.payment;

import com.tomato.auth.JwtAuthenticationFilter;
import com.tomato.auth.JwtService;
import com.tomato.auth.RestAccessDeniedHandler;
import com.tomato.auth.RestAuthenticationEntryPoint;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.User;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.UnauthorizedException;
import com.tomato.config.SecurityConfig;
import com.tomato.config.TomatoProperties;
import com.tomato.order.PaymentStatus;
import com.tomato.payment.dto.PaymentResponse;
import com.tomato.payment.dto.PaymentWebhookResponse;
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
 * WebMvc security tests for {@link PaymentController}.
 */
@WebMvcTest(controllers = PaymentController.class)
@Import({
        PaymentSecurityWebMvcTest.JwtTestConfig.class,
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class
})
class PaymentSecurityWebMvcTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;

    @MockitoBean private PaymentWebhookService webhookService;
    @MockitoBean private PaymentService paymentService;

    private String tokenFor(UUID userId, String email, UserRole role) {
        User user = new User(email, "hash", "Test User", role);
        ReflectionTestUtils.setField(user, "id", userId);
        return jwtService.generateToken(user);
    }

    @Test
    void webhookEndpointAcceptsValidSignedRequestWithoutJwtAndRejectsForgedWith401() throws Exception {
        UUID orderId = UUID.randomUUID();
        when(webhookService.processWebhook(eq("evt_1"), eq("1700000000"), eq("sig_ok"), any(byte[].class)))
                .thenReturn(new PaymentWebhookResponse(
                        "evt_1", orderId, "pay_1", PaymentStatus.SUCCEEDED, false, "Payment succeeded"));

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(PaymentController.HEADER_EVENT_ID, "evt_1")
                        .header(PaymentController.HEADER_TIMESTAMP, "1700000000")
                        .header(PaymentController.HEADER_SIGNATURE, "sig_ok")
                        .content("{\"eventId\":\"evt_1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.duplicate").value(false));

        when(webhookService.processWebhook(eq("evt_bad"), any(), any(), any()))
                .thenThrow(new UnauthorizedException("Invalid webhook signature"));

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(PaymentController.HEADER_EVENT_ID, "evt_bad")
                        .header(PaymentController.HEADER_TIMESTAMP, "1700000000")
                        .header(PaymentController.HEADER_SIGNATURE, "bad")
                        .content("{\"eventId\":\"evt_bad\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void paymentReadEndpointEnforcesJwtRolesAndOwnership() throws Exception {
        UUID orderId = UUID.randomUUID();
        String riderToken = tokenFor(UUID.randomUUID(), "rider@t.local", UserRole.RIDER);
        String otherCustToken = tokenFor(UUID.randomUUID(), "c2@t.local", UserRole.CUSTOMER);
        String ownerCustToken = tokenFor(UUID.randomUUID(), "c1@t.local", UserRole.CUSTOMER);

        mockMvc.perform(get("/api/orders/{id}/payment", orderId))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/orders/{id}/payment", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isForbidden());

        when(paymentService.getOrderPayment(eq(orderId), any(TomatoUserDetails.class)))
                .thenThrow(new ForbiddenException("Forbidden"));
        mockMvc.perform(get("/api/orders/{id}/payment", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherCustToken))
                .andExpect(status().isForbidden());

        when(paymentService.getOrderPayment(eq(orderId), any(TomatoUserDetails.class)))
                .thenReturn(new PaymentResponse(orderId, PaymentStatus.SUCCEEDED, List.of()));
        mockMvc.perform(get("/api/orders/{id}/payment", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerCustToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.orderPaymentStatus").value("SUCCEEDED"));
    }

    @TestConfiguration
    static class JwtTestConfig {
        static final String TEST_SECRET = "tomato-payment-webmvc-security-test-secret-32bytes!";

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

