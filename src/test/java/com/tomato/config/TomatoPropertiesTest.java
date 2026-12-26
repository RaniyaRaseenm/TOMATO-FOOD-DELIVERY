package com.tomato.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies {@link TomatoProperties} binds approved default configuration values properly.
 */
class TomatoPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class)
            .withPropertyValues(
                    "tomato.jwt.secret=test-secret",
                    "tomato.jwt.expiration-ms=86400000",
                    "tomato.rider.max-capacity-default=2",
                    "tomato.rider.offline-threshold-seconds=60",
                    "tomato.dispatch.offer-timeout-seconds=30",
                    "tomato.payment.webhook-secret=test-webhook-secret",
                    "tomato.payment.webhook-max-age-seconds=300",
                    "tomato.ai.provider-type=none"
            );

    @Test
    void bindsAllCustomTomatoProperties() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            TomatoProperties props = context.getBean(TomatoProperties.class);
            assertThat(props.rider().maxCapacityDefault()).isEqualTo(2);
            assertThat(props.rider().offlineThresholdSeconds()).isEqualTo(60);
            assertThat(props.dispatch().offerTimeoutSeconds()).isEqualTo(30);
            assertThat(props.payment().webhookMaxAgeSeconds()).isEqualTo(300);
            assertThat(props.ai().providerType()).isEqualTo("none");
        });
    }

    @EnableConfigurationProperties(TomatoProperties.class)
    static class TestConfig {
    }
}

