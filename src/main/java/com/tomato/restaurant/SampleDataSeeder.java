package com.tomato.restaurant;

import com.tomato.auth.User;
import com.tomato.auth.UserRepository;
import com.tomato.auth.UserRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Idempotent sample catalog seeder for local development and demos.
 *
 * <p>Creates two sample {@code RESTAURANT} owner accounts (never {@code ADMIN}), two restaurants
 * including <em>ABC Restaurant</em> (from the PDF example scenario), and starter menu items.
 * Controlled by {@code tomato.seed.enabled} / {@code TOMATO_SEED_ENABLED}.
 */
@Component
@ConditionalOnProperty(name = "tomato.seed.enabled", havingValue = "true")
public class SampleDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SampleDataSeeder.class);

    private final UserRepository userRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final PasswordEncoder passwordEncoder;
    private final String demoOwnerPassword;

    public SampleDataSeeder(
            UserRepository userRepository,
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository,
            PasswordEncoder passwordEncoder,
            @Value("${tomato.seed.demo-owner-password:}") String demoOwnerPassword) {
        this.userRepository = userRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.passwordEncoder = passwordEncoder;
        this.demoOwnerPassword = demoOwnerPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (demoOwnerPassword == null || demoOwnerPassword.length() < 8) {
            log.warn("Skipping sample restaurant seed because SEED_DEMO_OWNER_PASSWORD is not configured (min 8 chars).");
            return;
        }

        seedRestaurantWithMenu(
                "abc.owner@tomato.local",
                "ABC Restaurant Owner",
                "ABC Restaurant",
                "12 MG Road, Bengaluru",
                12.9716,
                77.5946,
                List.of(
                        new SeedMenuItem("Margherita Pizza", "Classic tomato sauce, mozzarella, and fresh basil", new BigDecimal("299.00")),
                        new SeedMenuItem("Paneer Butter Masala", "Creamy spiced tomato curry with soft paneer cubes", new BigDecimal("260.00")),
                        new SeedMenuItem("Garlic Naan", "Tandoor-baked flatbread brushed with garlic butter", new BigDecimal("60.00")),
                        new SeedMenuItem("Veg Biryani", "Fragrant basmati rice layered with vegetables and saffron", new BigDecimal("240.00"))
                )
        );

        seedRestaurantWithMenu(
                "spice.owner@tomato.local",
                "Spice Route Owner",
                "Spice Route Kitchen",
                "45 Indiranagar 100ft Rd, Bengaluru",
                12.9784,
                77.6408,
                List.of(
                        new SeedMenuItem("Chicken Biryani", "Slow-cooked spiced chicken with basmati rice", new BigDecimal("320.00")),
                        new SeedMenuItem("Masala Dosa", "Crispy rice crepe filled with spiced potato masala", new BigDecimal("140.00")),
                        new SeedMenuItem("Mango Lassi", "Chilled yogurt smoothie blended with ripe mango", new BigDecimal("90.00"))
                )
        );
    }

    private void seedRestaurantWithMenu(
            String ownerEmail,
            String ownerFullName,
            String restaurantName,
            String address,
            double latitude,
            double longitude,
            List<SeedMenuItem> items) {
        String normalizedEmail = ownerEmail.trim().toLowerCase(Locale.ROOT);
        User owner = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseGet(() -> {
                    User created = userRepository.save(new User(
                            normalizedEmail,
                            passwordEncoder.encode(demoOwnerPassword),
                            ownerFullName,
                            UserRole.RESTAURANT
                    ));
                    log.info("Seeded sample RESTAURANT owner '{}'.", normalizedEmail);
                    return created;
                });

        Restaurant restaurant = restaurantRepository.findByOwnerUserIdOrderByNameAsc(owner.getId()).stream()
                .filter(existing -> existing.getName().equalsIgnoreCase(restaurantName))
                .findFirst()
                .orElseGet(() -> {
                    Restaurant created = restaurantRepository.save(new Restaurant(
                            owner.getId(), restaurantName, address, latitude, longitude, true));
                    log.info("Seeded sample restaurant '{}'.", restaurantName);
                    return created;
                });

        Set<String> existingItemNames = menuItemRepository.findByRestaurantIdOrderByNameAsc(restaurant.getId()).stream()
                .map(item -> item.getName().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());

        int addedCount = 0;
        for (SeedMenuItem seedItem : items) {
            if (!existingItemNames.contains(seedItem.name().toLowerCase(Locale.ROOT))) {
                menuItemRepository.save(new MenuItem(
                        restaurant.getId(),
                        seedItem.name(),
                        seedItem.description(),
                        seedItem.price(),
                        true
                ));
                addedCount++;
            }
        }
        if (addedCount > 0) {
            log.info("Seeded {} menu item(s) for '{}'.", addedCount, restaurantName);
        }
    }

    private record SeedMenuItem(String name, String description, BigDecimal price) {
    }
}

