package com.tomato;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Main entry point for the TOMATO Food Delivery backend.
 *
 * <p>Enabled features:
 * <ul>
 *   <li>{@link ConfigurationPropertiesScan} — automatically binds {@code tomato.*} properties
 *       from {@code application.yml} into strongly typed config classes.</li>
 *   <li>{@link EnableScheduling} — enables background scheduled jobs needed in later phases
 *       (60s offline rider detection in M3 and 30s offer timeout expiration in M4).</li>
 * </ul>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class TomatoApplication {

    public static void main(String[] args) {
        SpringApplication.run(TomatoApplication.class, args);
    }
}

