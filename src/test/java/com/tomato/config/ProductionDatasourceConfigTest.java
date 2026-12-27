package com.tomato.config;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.StandardEnvironment;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProductionDatasourceConfigTest {

    @Test
    void prodProfileConfiguresBoundedHikariAndPgJdbcTimeoutsAndPreservesPort8080() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        StandardEnvironment env = new StandardEnvironment();

        List<PropertySource<?>> prodSources = loader.load(
                "application-prod", new ClassPathResource("application-prod.yml"));
        List<PropertySource<?>> baseSources = loader.load(
                "application", new ClassPathResource("application.yml"));

        prodSources.forEach(env.getPropertySources()::addFirst);
        baseSources.forEach(env.getPropertySources()::addLast);

        Binder binder = new Binder(ConfigurationPropertySources.get(env));
        try (HikariDataSource dataSource = binder.bind("spring.datasource.hikari", HikariDataSource.class).get()) {
            assertThat(env.getProperty("server.port")).isEqualTo("8080");
            assertThat(dataSource.getMinimumIdle()).isZero();
            assertThat(dataSource.getMaximumPoolSize()).isEqualTo(5);
            assertThat(dataSource.getConnectionTimeout()).isEqualTo(30_000L);
            assertThat(dataSource.getValidationTimeout()).isEqualTo(5_000L);
            assertThat(dataSource.getInitializationFailTimeout()).isEqualTo(45_000L);
            assertThat(dataSource.getIdleTimeout()).isEqualTo(120_000L);
            assertThat(dataSource.getMaxLifetime()).isEqualTo(300_000L);
            assertThat(dataSource.getKeepaliveTime()).isZero();

            assertThat(dataSource.getDataSourceProperties().getProperty("connectTimeout")).isEqualTo("15");
            assertThat(dataSource.getDataSourceProperties().getProperty("loginTimeout")).isEqualTo("20");
            assertThat(dataSource.getDataSourceProperties().getProperty("socketTimeout")).isEqualTo("30");
            assertThat(dataSource.getDataSourceProperties().getProperty("tcpKeepAlive")).isEqualTo("true");
        }
    }
}
