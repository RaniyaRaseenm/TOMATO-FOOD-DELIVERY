package com.tomato.auth;

import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.UnauthorizedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

/**
 * Helper methods for reading the authenticated user and enforcing resource ownership checks
 * (protecting against IDOR — Insecure Direct Object Reference — attacks).
 */
public final class SecurityUtils {

    private SecurityUtils() {
    }

    /**
     * Returns the currently authenticated {@link TomatoUserDetails}, or throws 401.
     */
    public static TomatoUserDetails getCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof TomatoUserDetails user)) {
            throw new UnauthorizedException("Authentication is required");
        }
        return user;
    }

    public static boolean isAdmin(TomatoUserDetails user) {
        return user.getRole() == UserRole.ADMIN;
    }

    /**
     * Ensures the caller either owns the resource or holds the {@code ADMIN} role.
     * Throws {@link ForbiddenException} (HTTP 403) otherwise.
     */
    public static void assertOwnerOrAdmin(UUID ownerUserId, TomatoUserDetails caller, String message) {
        if (!isAdmin(caller) && !caller.getUserId().equals(ownerUserId)) {
            throw new ForbiddenException(message);
        }
    }
}

