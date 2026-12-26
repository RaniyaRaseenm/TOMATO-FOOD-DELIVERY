package com.tomato.restaurant;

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
import com.tomato.restaurant.dto.MenuItemRequest;
import com.tomato.restaurant.dto.MenuItemResponse;
import com.tomato.restaurant.dto.RestaurantRequest;
import com.tomato.restaurant.dto.RestaurantResponse;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WebMvc security tests for {@link RestaurantController} covering JWT auth, RBAC,
 * validation, invalid UUID handling, and ownership denial responses.
 */
@WebMvcTest(controllers = RestaurantController.class)
@Import({
        RestaurantSecurityWebMvcTest.JwtTestConfig.class,
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class
})
class RestaurantSecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private RestaurantService restaurantService;

    private String tokenFor(UUID userId, String email, UserRole role) {
        User user = new User(email, "hash", "Test User", role);
        ReflectionTestUtils.setField(user, "id", userId);
        return jwtService.generateToken(user);
    }

    @Test
    void listRestaurantsRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/restaurants"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void customerCanReadRestaurantsAndMenu() throws Exception {
        UUID restId = UUID.randomUUID();
        String token = tokenFor(UUID.randomUUID(), "cust@tomato.local", UserRole.CUSTOMER);
        when(restaurantService.listAllRestaurants()).thenReturn(List.of(
                new RestaurantResponse(restId, UUID.randomUUID(), "ABC Restaurant", "MG Rd",
                        12.9716, 77.5946, true, Instant.now(), Instant.now())
        ));
        when(restaurantService.listMenuItems(restId)).thenReturn(List.of(
                new MenuItemResponse(UUID.randomUUID(), restId, "Margherita Pizza", "Classic",
                        new BigDecimal("299.00"), true, Instant.now(), Instant.now())
        ));

        mockMvc.perform(get("/api/restaurants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("ABC Restaurant"));

        mockMvc.perform(get("/api/restaurants/{id}/menu", restId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Margherita Pizza"));
    }

    @Test
    void customerAndRiderCannotCreateRestaurantsOrMenuItems() throws Exception {
        UUID restId = UUID.randomUUID();
        String customerToken = tokenFor(UUID.randomUUID(), "cust@tomato.local", UserRole.CUSTOMER);
        String riderToken = tokenFor(UUID.randomUUID(), "rider@tomato.local", UserRole.RIDER);

        mockMvc.perform(post("/api/restaurants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "name": "Unauthorized Rest", "latitude": 12.97, "longitude": 77.59 }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));

        mockMvc.perform(get("/api/restaurants/my")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/restaurants/{id}/menu", restId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "name": "Burger", "price": 150.00 }
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    void restaurantOwnerCanCreateRestaurantAndMissingCoordinatesFail400() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        String token = tokenFor(ownerId, "owner@tomato.local", UserRole.RESTAURANT);
        when(restaurantService.createRestaurant(any(RestaurantRequest.class), any(TomatoUserDetails.class)))
                .thenReturn(new RestaurantResponse(restId, ownerId, "ABC Restaurant", "MG Rd",
                        12.9716, 77.5946, true, Instant.now(), Instant.now()));

        mockMvc.perform(post("/api/restaurants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "ABC Restaurant",
                                  "address": "MG Rd",
                                  "latitude": 12.9716,
                                  "longitude": 77.5946
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerUserId").value(ownerId.toString()));

        mockMvc.perform(post("/api/restaurants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "name": "No Coords" }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.latitude").exists())
                .andExpect(jsonPath("$.fieldErrors.longitude").exists());
    }

    @Test
    void nonOwnerUpdateReturns403AndInvalidUuidReturns400() throws Exception {
        UUID restId = UUID.randomUUID();
        String ownerBToken = tokenFor(UUID.randomUUID(), "ownerb@tomato.local", UserRole.RESTAURANT);
        when(restaurantService.updateRestaurant(eq(restId), any(RestaurantRequest.class), any(TomatoUserDetails.class)))
                .thenThrow(new ForbiddenException("You do not have permission to update this restaurant"));

        mockMvc.perform(put("/api/restaurants/{id}", restId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "name": "Hijacked", "latitude": 12.97, "longitude": 77.59 }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));

        mockMvc.perform(get("/api/restaurants/not-a-uuid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerBToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Invalid value for parameter 'id'"));
    }

    @Test
    void restaurantOwnerCanAccessMyRestaurantsAndAddMenuItem() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        String token = tokenFor(ownerId, "owner@tomato.local", UserRole.RESTAURANT);
        when(restaurantService.listMyRestaurants(any(TomatoUserDetails.class))).thenReturn(List.of(
                new RestaurantResponse(restId, ownerId, "ABC Restaurant", "MG Rd",
                        12.9716, 77.5946, true, Instant.now(), Instant.now())
        ));
        when(restaurantService.addMenuItem(eq(restId), any(MenuItemRequest.class), any(TomatoUserDetails.class)))
                .thenReturn(new MenuItemResponse(UUID.randomUUID(), restId, "Garlic Naan", null,
                        new BigDecimal("60.00"), true, Instant.now(), Instant.now()));

        mockMvc.perform(get("/api/restaurants/my")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(restId.toString()));

        mockMvc.perform(post("/api/restaurants/{id}/menu", restId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "name": "Garlic Naan", "price": 60.00 }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Garlic Naan"));
    }

    @TestConfiguration
    static class JwtTestConfig {
        static final String TEST_SECRET = "tomato-restaurant-webmvc-test-secret-32-bytes!!";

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

