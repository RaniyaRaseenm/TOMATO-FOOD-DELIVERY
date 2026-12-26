package com.tomato.auth;

import com.tomato.auth.dto.AuthResponse;
import com.tomato.auth.dto.LoginRequest;
import com.tomato.auth.dto.RegisterRequest;
import com.tomato.auth.dto.UserSummaryResponse;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.config.SecurityConfig;
import com.tomato.config.TomatoProperties;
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
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end WebMvc security tests exercising real JWT signing/validation,
 * {@link JwtAuthenticationFilter}, {@link SecurityConfig}, and {@code @PreAuthorize} RBAC.
 */
@WebMvcTest(controllers = {AuthController.class, AdminController.class})
@Import({
        AuthSecurityWebMvcTest.JwtTestConfig.class,
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class
})
class AuthSecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private AuthService authService;

    private String tokenFor(UUID userId, String email, UserRole role) {
        User user = new User(email, "hash", "Test User", role);
        ReflectionTestUtils.setField(user, "id", userId);
        return jwtService.generateToken(user);
    }

    @Test
    void registerIsPublicAndReturns201() throws Exception {
        UUID userId = UUID.randomUUID();
        UserSummaryResponse summary = new UserSummaryResponse(
                userId, "cust@tomato.local", "Cust One", UserRole.CUSTOMER, Instant.now());
        when(authService.register(any(RegisterRequest.class)))
                .thenReturn(new AuthResponse("sample.jwt", "Bearer", 3_600_000, summary));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Cust One",
                                  "email": "cust@tomato.local",
                                  "password": "Password123",
                                  "role": "CUSTOMER"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.role").value("CUSTOMER"));
    }

    @Test
    void registerValidationRejectsShortPasswordWith400() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Cust",
                                  "email": "not-an-email",
                                  "password": "123",
                                  "role": "CUSTOMER"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.fieldErrors.email").exists())
                .andExpect(jsonPath("$.fieldErrors.password").exists());
    }

    @Test
    void registerAsAdminReturns403Json() throws Exception {
        when(authService.register(any(RegisterRequest.class)))
                .thenThrow(new ForbiddenException("Self-registration as ADMIN is not allowed"));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Bad Actor",
                                  "email": "hacker@tomato.local",
                                  "password": "Password123",
                                  "role": "ADMIN"
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("Self-registration as ADMIN is not allowed"));
    }

    @Test
    void loginIsPublicAndReturns200() throws Exception {
        UUID userId = UUID.randomUUID();
        UserSummaryResponse summary = new UserSummaryResponse(
                userId, "cust@tomato.local", "Cust One", UserRole.CUSTOMER, Instant.now());
        when(authService.login(any(LoginRequest.class)))
                .thenReturn(new AuthResponse("sample.jwt", "Bearer", 3_600_000, summary));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "cust@tomato.local",
                                  "password": "Password123"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("sample.jwt"));
    }

    @Test
    void meWithoutTokenReturns401Json() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"));
    }

    @Test
    void meWithTamperedTokenReturns401Json() throws Exception {
        String validToken = tokenFor(UUID.randomUUID(), "cust@tomato.local", UserRole.CUSTOMER);
        String tampered = validToken + "tampered";

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void meWithExpiredTokenReturns401Json() throws Exception {
        JwtService expiredJwtService = new JwtService(new TomatoProperties(
                new TomatoProperties.Jwt(JwtTestConfig.TEST_SECRET, -5_000),
                new TomatoProperties.Rider(2, 60),
                new TomatoProperties.Dispatch(30),
                new TomatoProperties.Payment("webhook-secret", 300),
                new TomatoProperties.Ai("none", "", "", "")
        ));
        User user = new User("expired@tomato.local", "hash", "Expired User", UserRole.CUSTOMER);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        String expiredToken = expiredJwtService.generateToken(user);

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void meWithValidJwtReturns200() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = tokenFor(userId, "cust@tomato.local", UserRole.CUSTOMER);
        when(authService.getCurrentUser(userId)).thenReturn(new UserSummaryResponse(
                userId, "cust@tomato.local", "Test User", UserRole.CUSTOMER, Instant.now()));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId.toString()))
                .andExpect(jsonPath("$.email").value("cust@tomato.local"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
    }

    @Test
    void adminUsersWithoutTokenReturns401() throws Exception {
        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void adminUsersBlocksNonAdminRolesWith403Json() throws Exception {
        for (UserRole role : List.of(UserRole.CUSTOMER, UserRole.RESTAURANT, UserRole.RIDER)) {
            String token = tokenFor(UUID.randomUUID(), role.name().toLowerCase() + "@tomato.local", role);
            mockMvc.perform(get("/api/admin/users")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.status").value(403))
                    .andExpect(jsonPath("$.error").value("Forbidden"));
        }
    }

    @Test
    void adminUsersAllowsAdminRole() throws Exception {
        UUID adminId = UUID.randomUUID();
        String token = tokenFor(adminId, "admin@tomato.local", UserRole.ADMIN);
        when(authService.listAllUsers()).thenReturn(List.of(
                new UserSummaryResponse(adminId, "admin@tomato.local", "Admin", UserRole.ADMIN, Instant.now())
        ));

        mockMvc.perform(get("/api/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].role").value("ADMIN"));
    }

    @TestConfiguration
    static class JwtTestConfig {
        static final String TEST_SECRET = "tomato-webmvc-security-test-secret-at-least-32-bytes";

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

