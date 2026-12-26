package com.tomato.auth;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Authenticated user principal stored inside Spring Security's {@code SecurityContext}.
 *
 * <p>Populated directly from verified JWT claims on every request so controllers and services
 * always trust the signed token's {@code userId} and {@code role} — never an untrusted ID
 * sent inside a request body.
 */
public class TomatoUserDetails implements UserDetails {

    private final UUID userId;
    private final String email;
    private final String fullName;
    private final UserRole role;
    private final List<GrantedAuthority> authorities;

    public TomatoUserDetails(UUID userId, String email, String fullName, UserRole role) {
        this.userId = userId;
        this.email = email;
        this.fullName = fullName;
        this.role = role;
        // Spring Security's hasRole("RIDER") checks for authority "ROLE_RIDER"
        this.authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    public UUID getUserId() {
        return userId;
    }

    public String getEmail() {
        return email;
    }

    public String getFullName() {
        return fullName;
    }

    public UserRole getRole() {
        return role;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        // Password hash is never kept inside the stateless JWT principal
        return "";
    }

    @Override
    public String getUsername() {
        return email;
    }
}

