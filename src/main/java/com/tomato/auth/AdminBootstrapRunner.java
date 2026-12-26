package com.tomato.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Optional, idempotent admin account bootstrapper controlled strictly through environment variables.
 *
 * <p>Because self-registration as {@code ADMIN} is blocked for security, operators can enable
 * this once with {@code ADMIN_BOOTSTRAP_ENABLED=true} and a password from env vars.
 * No admin password is ever hardcoded in source control.
 */
@Component
@ConditionalOnProperty(name = "tomato.bootstrap.admin.enabled", havingValue = "true")
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final String adminEmail;
    private final String adminPassword;
    private final String adminFullName;

    public AdminBootstrapRunner(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            @Value("${tomato.bootstrap.admin.email}") String adminEmail,
            @Value("${tomato.bootstrap.admin.password}") String adminPassword,
            @Value("${tomato.bootstrap.admin.full-name:Tomato Admin}") String adminFullName) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.adminEmail = adminEmail.trim().toLowerCase(Locale.ROOT);
        this.adminPassword = adminPassword;
        this.adminFullName = adminFullName;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (adminPassword == null || adminPassword.length() < 8) {
            throw new IllegalStateException(
                    "ADMIN_BOOTSTRAP_PASSWORD must be at least 8 characters when ADMIN_BOOTSTRAP_ENABLED=true");
        }
        if (userRepository.existsByEmailIgnoreCase(adminEmail)) {
            log.info("Bootstrap admin '{}' already exists; skipping.", adminEmail);
            return;
        }
        userRepository.save(new User(
                adminEmail,
                passwordEncoder.encode(adminPassword),
                adminFullName,
                UserRole.ADMIN
        ));
        log.info("Created bootstrap ADMIN account '{}'.", adminEmail);
    }
}

