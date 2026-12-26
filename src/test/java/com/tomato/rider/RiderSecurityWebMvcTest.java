package com.tomato.rider;

import com.tomato.auth.JwtAuthenticationFilter;
import com.tomato.auth.JwtService;
import com.tomato.auth.RestAccessDeniedHandler;
import com.tomato.auth.RestAuthenticationEntryPoint;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.User;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ServiceUnavailableException;
import com.tomato.config.SecurityConfig;
import com.tomato.config.TomatoProperties;
import com.tomato.rider.dto.NearbyRiderResponse;
import com.tomato.rider.dto.RiderProfileResponse;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WebMvc security and validation tests for {@link RiderController}.
 */
@WebMvcTest(controllers = RiderController.class)
@Import({
        RiderSecurityWebMvcTest.JwtTestConfig.class,
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class
})
class RiderSecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private RiderService riderService;

    private String tokenFor(UUID userId, String email, UserRole role) {
        User user = new User(email, "hash", "Test User", role);
        ReflectionTestUtils.setField(user, "id", userId);
        return jwtService.generateToken(user);
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        mockMvc.perform(post("/api/riders/location")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":12.97,\"longitude\":77.59}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(patch("/api/riders/availability")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"online\":true}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/riders/me"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/riders/nearby")
                        .param("latitude", "12.97")
                        .param("longitude", "77.59"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enforcesRoleMatrixAcrossRiderEndpoints() throws Exception {
        String customerToken = tokenFor(UUID.randomUUID(), "cust@tomato.local", UserRole.CUSTOMER);
        String restaurantToken = tokenFor(UUID.randomUUID(), "rest@tomato.local", UserRole.RESTAURANT);
        String riderToken = tokenFor(UUID.randomUUID(), "rider@tomato.local", UserRole.RIDER);
        String adminToken = tokenFor(UUID.randomUUID(), "admin@tomato.local", UserRole.ADMIN);

        // CUSTOMER forbidden on all rider endpoints
        mockMvc.perform(post("/api/riders/location")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":12.97,\"longitude\":77.59}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/riders/availability")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"online\":true}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/riders/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/riders/nearby")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .param("latitude", "12.97")
                        .param("longitude", "77.59"))
                .andExpect(status().isForbidden());

        // RESTAURANT forbidden on rider endpoints
        mockMvc.perform(post("/api/riders/location")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":12.97,\"longitude\":77.59}"))
                .andExpect(status().isForbidden());

        // RIDER cannot query /nearby (ADMIN only)
        mockMvc.perform(get("/api/riders/nearby")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .param("latitude", "12.97")
                        .param("longitude", "77.59"))
                .andExpect(status().isForbidden());

        // ADMIN cannot ping /location or call /me (RIDER self-service only)
        mockMvc.perform(post("/api/riders/location")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":12.97,\"longitude\":77.59}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/riders/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void riderUpdatesLocationAvailabilityAndViewsProfile() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        String riderToken = tokenFor(userId, "rider@tomato.local", UserRole.RIDER);
        Instant now = Instant.now();

        RiderProfileResponse onlineProfile = new RiderProfileResponse(
                riderId, userId, true, RiderAvailabilityStatus.AVAILABLE,
                0, 2, true, 12.9716, 77.5946, now, true);
        RiderProfileResponse offlineProfile = new RiderProfileResponse(
                riderId, userId, false, RiderAvailabilityStatus.OFFLINE,
                0, 2, false, 12.9716, 77.5946, now, false);

        when(riderService.updateLocation(eq(12.9716), eq(77.5946), any(TomatoUserDetails.class)))
                .thenReturn(onlineProfile);
        when(riderService.getMyProfile(any(TomatoUserDetails.class)))
                .thenReturn(onlineProfile);
        when(riderService.updateAvailability(eq(false), any(TomatoUserDetails.class)))
                .thenReturn(offlineProfile);

        mockMvc.perform(post("/api/riders/location")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":12.9716,\"longitude\":77.5946}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riderId").value(riderId.toString()))
                .andExpect(jsonPath("$.online").value(true))
                .andExpect(jsonPath("$.availabilityStatus").value("AVAILABLE"))
                .andExpect(jsonPath("$.heartbeatAlive").value(true));

        mockMvc.perform(get("/api/riders/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId.toString()));

        mockMvc.perform(patch("/api/riders/availability")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"online\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.online").value(false))
                .andExpect(jsonPath("$.availabilityStatus").value("OFFLINE"));
    }

    @Test
    void rejectsOutOfRangeAndNaNAndInfiniteCoordinatesWith400() throws Exception {
        String riderToken = tokenFor(UUID.randomUUID(), "rider@tomato.local", UserRole.RIDER);

        mockMvc.perform(post("/api/riders/location")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":95.0,\"longitude\":77.59}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.latitude").exists());

        mockMvc.perform(post("/api/riders/location")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":12.97,\"longitude\":-181.0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.longitude").exists());

        // Jackson rejects unquoted NaN / Infinity tokens as malformed JSON (400)
        mockMvc.perform(post("/api/riders/location")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":NaN,\"longitude\":77.59}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/riders/location")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":12.97,\"longitude\":\"Infinity\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void adminQueriesNearbyRidersAndServiceUnavailableMapsTo503() throws Exception {
        String adminToken = tokenFor(UUID.randomUUID(), "admin@tomato.local", UserRole.ADMIN);
        UUID riderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        when(riderService.findNearbyRiders(eq(12.9716), eq(77.5946), eq(5.0), eq(10), eq(true), any()))
                .thenReturn(List.of(new NearbyRiderResponse(
                        riderId, userId, 12.975, 77.600, 1.0, true,
                        RiderAvailabilityStatus.AVAILABLE, 0, 2, true, Instant.now(), true)));

        mockMvc.perform(get("/api/riders/nearby")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("latitude", "12.9716")
                        .param("longitude", "77.5946"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].riderId").value(riderId.toString()))
                .andExpect(jsonPath("$[0].distanceKm").value(1.0));

        // Ensure Redis failures propagate cleanly as 503 Service Unavailable
        when(riderService.findNearbyRiders(anyDouble(), anyDouble(), anyDouble(), anyInt(), anyBoolean(), any()))
                .thenThrow(new ServiceUnavailableException("Location service (Redis) is temporarily unavailable"));

        mockMvc.perform(get("/api/riders/nearby")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("latitude", "12.9716")
                        .param("longitude", "77.5946"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));
    }

    @TestConfiguration
    static class JwtTestConfig {
        static final String TEST_SECRET = "tomato-rider-webmvc-security-test-secret-32bytes!";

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

