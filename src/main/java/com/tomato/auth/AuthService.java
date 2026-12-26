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
import com.tomato.rider.RiderRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Business logic for user registration, login, JWT issuance, and current-user lookup (M1).
 */
@Service
public class AuthService {

    private static final String TOKEN_TYPE_BEARER = "Bearer";

    private final UserRepository userRepository;
    private final RiderRepository riderRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TomatoProperties properties;

    public AuthService(
            UserRepository userRepository,
            RiderRepository riderRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            TomatoProperties properties) {
        this.userRepository = userRepository;
        this.riderRepository = riderRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.properties = properties;
    }

    /**
     * Registers a new {@code CUSTOMER}, {@code RESTAURANT}, or {@code RIDER} account.
     * Self-registration as {@code ADMIN} is explicitly forbidden.
     */
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        if (request.role() == UserRole.ADMIN) {
            throw new ForbiddenException("Self-registration as ADMIN is not allowed");
        }

        String normalizedEmail = normalizeEmail(request.email());
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ConflictException("An account with this email already exists");
        }

        String passwordHash = passwordEncoder.encode(request.password());
        User user = userRepository.save(new User(
                normalizedEmail,
                passwordHash,
                request.fullName().trim(),
                request.role()
        ));

        // Automatically create a Rider profile row so M3/M4 work seamlessly
        if (user.getRole() == UserRole.RIDER) {
            int defaultCapacity = properties.rider().maxCapacityDefault();
            riderRepository.save(new Rider(user.getId(), defaultCapacity));
        }

        String token = jwtService.generateToken(user);
        return new AuthResponse(token, TOKEN_TYPE_BEARER, jwtService.getExpirationMs(), UserSummaryResponse.from(user));
    }

    /**
     * Authenticates email + password against the stored BCrypt hash and issues a JWT.
     */
    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = normalizeEmail(request.email());
        User user = userRepository.findByEmailIgnoreCase(normalizedEmail)
                // Use the exact same message for missing user & wrong password to prevent account enumeration
                .orElseThrow(() -> new UnauthorizedException("Invalid email or password"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("Invalid email or password");
        }

        String token = jwtService.generateToken(user);
        return new AuthResponse(token, TOKEN_TYPE_BEARER, jwtService.getExpirationMs(), UserSummaryResponse.from(user));
    }

    /**
     * Returns the current user's profile from PostgreSQL.
     */
    @Transactional(readOnly = true)
    public UserSummaryResponse getCurrentUser(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        return UserSummaryResponse.from(user);
    }

    /**
     * Admin-only listing of all registered accounts (password hashes are never exposed).
     */
    @Transactional(readOnly = true)
    public List<UserSummaryResponse> listAllUsers() {
        return userRepository.findAllByOrderByCreatedAtAsc().stream()
                .map(UserSummaryResponse::from)
                .toList();
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}

