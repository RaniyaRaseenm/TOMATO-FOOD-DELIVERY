package com.tomato.auth.dto;

import com.tomato.auth.User;
import com.tomato.auth.UserRole;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe public user representation — intentionally omits {@code passwordHash}.
 */
public record UserSummaryResponse(
        UUID id,
        String email,
        String fullName,
        UserRole role,
        Instant createdAt
) {
    public static UserSummaryResponse from(User user) {
        return new UserSummaryResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.getCreatedAt()
        );
    }
}

