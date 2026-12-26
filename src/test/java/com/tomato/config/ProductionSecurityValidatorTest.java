package com.tomato.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link ProductionSecurityValidator}.
 */
class ProductionSecurityValidatorTest {

    private static final String STRONG_JWT = "strong-prod-jwt-secret-key-at-least-32-bytes-long-001";
    private static final String STRONG_WEBHOOK = "strong-prod-hmac-webhook-secret-at-least-32-bytes-002";

    @Test
    void rejectsMissingShortAndPlaceholderSecretsInProd() {
        assertThatThrownBy(() -> new ProductionSecurityValidator("", STRONG_WEBHOOK).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET");

        assertThatThrownBy(() -> new ProductionSecurityValidator(STRONG_JWT, "   ").afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PAYMENT_WEBHOOK_SECRET");

        assertThatThrownBy(() -> new ProductionSecurityValidator(
                "change-this-to-a-long-random-secret-key-at-least-32-bytes", STRONG_WEBHOOK).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("placeholder");

        assertThatThrownBy(() -> new ProductionSecurityValidator(
                STRONG_JWT, "change-this-to-a-shared-hmac-secret-in-production").afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("placeholder");

        assertThatThrownBy(() -> new ProductionSecurityValidator("too-short-secret", STRONG_WEBHOOK).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");

        assertThatThrownBy(() -> new ProductionSecurityValidator(STRONG_JWT, "short-hmac-key").afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void acceptsStrongDistinctSecretsInProd() {
        assertThatCode(() -> new ProductionSecurityValidator(STRONG_JWT, STRONG_WEBHOOK).afterPropertiesSet())
                .doesNotThrowAnyException();
    }
}

