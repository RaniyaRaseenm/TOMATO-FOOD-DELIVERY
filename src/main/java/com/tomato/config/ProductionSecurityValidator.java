package com.tomato.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * Fail-fast secret guard active only under the {@code prod} Spring profile.
 *
 * <p>Ensures production deployments cannot silently start with missing, short, or known
 * development placeholder secrets for JWT signing or payment webhook HMAC verification.
 * Never logs or echoes secret values in error messages.
 */
@Component
@Profile("prod")
public class ProductionSecurityValidator implements InitializingBean {

    private static final int MIN_SECRET_BYTES = 32;

    private static final Set<String> KNOWN_PLACEHOLDERS = Set.of(
            "change-this-to-a-long-random-secret-key-at-least-32-bytes",
            "change-this-to-a-shared-hmac-secret-in-production",
            "change_me_local_only"
    );

    private final String jwtSecret;
    private final String webhookSecret;

    public ProductionSecurityValidator(
            @Value("${tomato.jwt.secret:}") String jwtSecret,
            @Value("${tomato.payment.webhook-secret:}") String webhookSecret) {
        this.jwtSecret = jwtSecret;
        this.webhookSecret = webhookSecret;
    }

    @Override
    public void afterPropertiesSet() {
        validateSecret("JWT_SECRET (tomato.jwt.secret)", jwtSecret);
        validateSecret("PAYMENT_WEBHOOK_SECRET (tomato.payment.webhook-secret)", webhookSecret);
    }

    private static void validateSecret(String name, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " must be set when running with the 'prod' profile");
        }
        String trimmed = value.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (KNOWN_PLACEHOLDERS.contains(lower) || lower.startsWith("change-this")) {
            throw new IllegalStateException(
                    name + " must not use a known development placeholder under the 'prod' profile");
        }
        if (trimmed.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    name + " must be at least " + MIN_SECRET_BYTES + " bytes under the 'prod' profile");
        }
    }
}

