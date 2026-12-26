package com.tomato.auth;

import com.tomato.auth.dto.AuthResponse;
import com.tomato.auth.dto.LoginRequest;
import com.tomato.auth.dto.RegisterRequest;
import com.tomato.auth.dto.UserSummaryResponse;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.common.exception.UnauthorizedException;
import com.tomato.config.TomatoProperties;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderAvailabilityStatus;
import com.tomato.rider.RiderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link AuthService}: registration, rider auto-provisioning, login, and errors.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private RiderRepository riderRepository;

    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder(4);
        TomatoProperties properties = new TomatoProperties(
                new TomatoProperties.Jwt("tomato-auth-service-test-secret-32bytes!", 3_600_000),
                new TomatoProperties.Rider(2, 60),
                new TomatoProperties.Dispatch(30),
                new TomatoProperties.Payment("webhook-secret", 300),
                new TomatoProperties.Ai("none", "", "", "")
        );
        jwtService = new JwtService(properties);
        authService = new AuthService(userRepository, riderRepository, passwordEncoder, jwtService, properties);
    }

    @Test
    void registerCustomerHashesPasswordAndDoesNotCreateRiderProfile() {
        when(userRepository.existsByEmailIgnoreCase("customer@tomato.local")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
            return u;
        });

        AuthResponse response = authService.register(new RegisterRequest(
                "  Customer One  ", "Customer@Tomato.Local", "StrongPass123", UserRole.CUSTOMER));

        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.user().email()).isEqualTo("customer@tomato.local");
        assertThat(response.user().fullName()).isEqualTo("Customer One");
        assertThat(response.user().role()).isEqualTo(UserRole.CUSTOMER);

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        assertThat(passwordEncoder.matches("StrongPass123", userCaptor.getValue().getPasswordHash())).isTrue();
        verify(riderRepository, never()).save(any(Rider.class));
    }

    @Test
    void registerRiderAutomaticallyCreatesRiderProfileWithDefaultCapacity() {
        UUID riderUserId = UUID.randomUUID();
        when(userRepository.existsByEmailIgnoreCase("rider@tomato.local")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", riderUserId);
            return u;
        });

        AuthResponse response = authService.register(new RegisterRequest(
                "Rider A", "rider@tomato.local", "RiderPass123", UserRole.RIDER));

        assertThat(response.user().role()).isEqualTo(UserRole.RIDER);
        ArgumentCaptor<Rider> riderCaptor = ArgumentCaptor.forClass(Rider.class);
        verify(riderRepository).save(riderCaptor.capture());
        Rider savedRider = riderCaptor.getValue();
        assertThat(savedRider.getUserId()).isEqualTo(riderUserId);
        assertThat(savedRider.getMaxCapacity()).isEqualTo(2);
        assertThat(savedRider.getActiveOrderCount()).isZero();
        assertThat(savedRider.isOnline()).isFalse();
        assertThat(savedRider.getAvailabilityStatus()).isEqualTo(RiderAvailabilityStatus.OFFLINE);
    }

    @Test
    void registerAsAdminIsForbidden() {
        assertThatThrownBy(() -> authService.register(new RegisterRequest(
                "Hacker", "admin@tomato.local", "StrongPass123", UserRole.ADMIN)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("ADMIN");

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void registerDuplicateEmailThrowsConflict() {
        when(userRepository.existsByEmailIgnoreCase("dup@tomato.local")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(new RegisterRequest(
                "Dup", "  DUP@tomato.local ", "StrongPass123", UserRole.CUSTOMER)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void loginWithValidCredentialsReturnsJwt() {
        User user = new User("user@tomato.local", passwordEncoder.encode("CorrectPass9"), "User", UserRole.RESTAURANT);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        when(userRepository.findByEmailIgnoreCase("user@tomato.local")).thenReturn(Optional.of(user));

        AuthResponse response = authService.login(new LoginRequest("USER@tomato.local", "CorrectPass9"));

        assertThat(response.user().email()).isEqualTo("user@tomato.local");
        assertThat(jwtService.parseAndValidate(response.accessToken()).getRole()).isEqualTo(UserRole.RESTAURANT);
    }

    @Test
    void loginWithWrongPasswordThrowsUnauthorizedWithGenericMessage() {
        User user = new User("user@tomato.local", passwordEncoder.encode("CorrectPass9"), "User", UserRole.CUSTOMER);
        when(userRepository.findByEmailIgnoreCase("user@tomato.local")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login(new LoginRequest("user@tomato.local", "WrongPass99")))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid email or password");
    }

    @Test
    void loginWithUnknownEmailThrowsSameUnauthorizedMessage() {
        when(userRepository.findByEmailIgnoreCase("ghost@tomato.local")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login(new LoginRequest("ghost@tomato.local", "AnyPass123")))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessage("Invalid email or password");
    }

    @Test
    void getCurrentUserThrowsNotFoundWhenMissing() {
        UUID missingId = UUID.randomUUID();
        when(userRepository.findById(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.getCurrentUser(missingId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void listAllUsersReturnsSummariesWithoutPasswords() {
        User u1 = new User("a@tomato.local", "hash1", "A", UserRole.CUSTOMER);
        User u2 = new User("b@tomato.local", "hash2", "B", UserRole.RIDER);
        when(userRepository.findAllByOrderByCreatedAtAsc()).thenReturn(List.of(u1, u2));

        List<UserSummaryResponse> users = authService.listAllUsers();

        assertThat(users).hasSize(2);
        assertThat(users).extracting(UserSummaryResponse::email)
                .containsExactly("a@tomato.local", "b@tomato.local");
    }
}

