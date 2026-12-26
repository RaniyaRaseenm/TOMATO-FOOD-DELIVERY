package com.tomato.restaurant;

import com.tomato.auth.User;
import com.tomato.auth.UserRepository;
import com.tomato.auth.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link SampleDataSeeder} ensuring idempotency and safe password checks.
 */
@ExtendWith(MockitoExtension.class)
class SampleDataSeederTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private RestaurantRepository restaurantRepository;

    @Mock
    private MenuItemRepository menuItemRepository;

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    @Test
    void skipsSeedingWhenDemoPasswordIsBlankOrTooShort() {
        SampleDataSeeder seeder = new SampleDataSeeder(
                userRepository, restaurantRepository, menuItemRepository, passwordEncoder, "short");

        seeder.run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any(User.class));
        verify(restaurantRepository, never()).save(any(Restaurant.class));
        verify(menuItemRepository, never()).save(any(MenuItem.class));
    }

    @Test
    void seedsTwoRestaurantsAndSevenMenuItemsWhenEmpty() {
        when(userRepository.findByEmailIgnoreCase(any())).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
            return u;
        });
        when(restaurantRepository.findByOwnerUserIdOrderByNameAsc(any())).thenReturn(List.of());
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(inv -> {
            Restaurant r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
            return r;
        });
        when(menuItemRepository.findByRestaurantIdOrderByNameAsc(any())).thenReturn(List.of());

        SampleDataSeeder seeder = new SampleDataSeeder(
                userRepository, restaurantRepository, menuItemRepository, passwordEncoder, "DemoPass123!");
        seeder.run(new DefaultApplicationArguments());

        verify(userRepository, times(2)).save(any(User.class));
        verify(restaurantRepository, times(2)).save(any(Restaurant.class));
        verify(menuItemRepository, times(7)).save(any(MenuItem.class));
    }

    @Test
    void isIdempotentWhenRecordsAlreadyExist() {
        UUID abcOwnerId = UUID.randomUUID();
        UUID abcRestId = UUID.randomUUID();
        User abcOwner = new User("abc.owner@tomato.local", "hash", "ABC Owner", UserRole.RESTAURANT);
        ReflectionTestUtils.setField(abcOwner, "id", abcOwnerId);
        Restaurant abcRest = new Restaurant(abcOwnerId, "ABC Restaurant", "12 MG Road", 12.9716, 77.5946, true);
        ReflectionTestUtils.setField(abcRest, "id", abcRestId);

        UUID spiceOwnerId = UUID.randomUUID();
        UUID spiceRestId = UUID.randomUUID();
        User spiceOwner = new User("spice.owner@tomato.local", "hash", "Spice Owner", UserRole.RESTAURANT);
        ReflectionTestUtils.setField(spiceOwner, "id", spiceOwnerId);
        Restaurant spiceRest = new Restaurant(spiceOwnerId, "Spice Route Kitchen", "45 Indiranagar", 12.9784, 77.6408, true);
        ReflectionTestUtils.setField(spiceRest, "id", spiceRestId);

        when(userRepository.findByEmailIgnoreCase("abc.owner@tomato.local")).thenReturn(Optional.of(abcOwner));
        when(userRepository.findByEmailIgnoreCase("spice.owner@tomato.local")).thenReturn(Optional.of(spiceOwner));
        when(restaurantRepository.findByOwnerUserIdOrderByNameAsc(abcOwnerId)).thenReturn(List.of(abcRest));
        when(restaurantRepository.findByOwnerUserIdOrderByNameAsc(spiceOwnerId)).thenReturn(List.of(spiceRest));
        when(menuItemRepository.findByRestaurantIdOrderByNameAsc(abcRestId)).thenReturn(List.of(
                new MenuItem(abcRestId, "Margherita Pizza", "", new BigDecimal("299.00"), true),
                new MenuItem(abcRestId, "Paneer Butter Masala", "", new BigDecimal("260.00"), true),
                new MenuItem(abcRestId, "Garlic Naan", "", new BigDecimal("60.00"), true),
                new MenuItem(abcRestId, "Veg Biryani", "", new BigDecimal("240.00"), true)
        ));
        when(menuItemRepository.findByRestaurantIdOrderByNameAsc(spiceRestId)).thenReturn(List.of(
                new MenuItem(spiceRestId, "Chicken Biryani", "", new BigDecimal("320.00"), true),
                new MenuItem(spiceRestId, "Masala Dosa", "", new BigDecimal("140.00"), true),
                new MenuItem(spiceRestId, "Mango Lassi", "", new BigDecimal("90.00"), true)
        ));

        SampleDataSeeder seeder = new SampleDataSeeder(
                userRepository, restaurantRepository, menuItemRepository, passwordEncoder, "DemoPass123!");
        seeder.run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any(User.class));
        verify(restaurantRepository, never()).save(any(Restaurant.class));
        verify(menuItemRepository, never()).save(any(MenuItem.class));
    }
}

