package com.tomato.restaurant;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.restaurant.dto.MenuItemRequest;
import com.tomato.restaurant.dto.MenuItemResponse;
import com.tomato.restaurant.dto.RestaurantRequest;
import com.tomato.restaurant.dto.RestaurantResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link RestaurantService}, focusing on ownership authorization (IDOR defense).
 */
@ExtendWith(MockitoExtension.class)
class RestaurantServiceTest {

    @Mock
    private RestaurantRepository restaurantRepository;

    @Mock
    private MenuItemRepository menuItemRepository;

    private RestaurantService restaurantService;

    private UUID ownerAId;
    private UUID ownerBId;
    private TomatoUserDetails ownerA;
    private TomatoUserDetails ownerB;
    private TomatoUserDetails admin;

    @BeforeEach
    void setUp() {
        restaurantService = new RestaurantService(restaurantRepository, menuItemRepository);
        ownerAId = UUID.randomUUID();
        ownerBId = UUID.randomUUID();
        ownerA = new TomatoUserDetails(ownerAId, "ownera@tomato.local", "Owner A", UserRole.RESTAURANT);
        ownerB = new TomatoUserDetails(ownerBId, "ownerb@tomato.local", "Owner B", UserRole.RESTAURANT);
        admin = new TomatoUserDetails(UUID.randomUUID(), "admin@tomato.local", "Admin", UserRole.ADMIN);
    }

    private Restaurant restaurantOwnedBy(UUID restaurantId, UUID ownerId) {
        Restaurant r = new Restaurant(ownerId, "ABC Restaurant", "12 MG Road", 12.9716, 77.5946, true);
        ReflectionTestUtils.setField(r, "id", restaurantId);
        return r;
    }

    @Test
    void createRestaurantAssignsOwnerFromAuthenticatedCaller() {
        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(inv -> {
            Restaurant r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
            return r;
        });

        RestaurantResponse created = restaurantService.createRestaurant(
                new RestaurantRequest("  New Bistro  ", "  Main St  ", 12.97, 77.59, null), ownerA);

        assertThat(created.ownerUserId()).isEqualTo(ownerAId);
        assertThat(created.name()).isEqualTo("New Bistro");
        assertThat(created.address()).isEqualTo("Main St");
        assertThat(created.open()).isTrue();
    }

    @Test
    void ownerCanUpdateOwnRestaurant() {
        UUID restId = UUID.randomUUID();
        Restaurant existing = restaurantOwnedBy(restId, ownerAId);
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(existing));
        when(restaurantRepository.save(existing)).thenReturn(existing);

        RestaurantResponse updated = restaurantService.updateRestaurant(
                restId, new RestaurantRequest("ABC Renamed", "New Addr", 12.98, 77.60, false), ownerA);

        assertThat(updated.name()).isEqualTo("ABC Renamed");
        assertThat(updated.open()).isFalse();
    }

    @Test
    void differentOwnerCannotUpdateAnotherOwnersRestaurant() {
        UUID restId = UUID.randomUUID();
        Restaurant existing = restaurantOwnedBy(restId, ownerAId);
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> restaurantService.updateRestaurant(
                restId, new RestaurantRequest("Hijacked", null, 12.98, 77.60, false), ownerB))
                .isInstanceOf(ForbiddenException.class);

        verify(restaurantRepository, never()).save(any(Restaurant.class));
    }

    @Test
    void adminCanUpdateAnyRestaurant() {
        UUID restId = UUID.randomUUID();
        Restaurant existing = restaurantOwnedBy(restId, ownerAId);
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(existing));
        when(restaurantRepository.save(existing)).thenReturn(existing);

        RestaurantResponse updated = restaurantService.updateRestaurant(
                restId, new RestaurantRequest("Admin Updated", null, 12.97, 77.59, true), admin);

        assertThat(updated.name()).isEqualTo("Admin Updated");
    }

    @Test
    void ownerCanAddMenuItemAndDifferentOwnerIsBlocked() {
        UUID restId = UUID.randomUUID();
        Restaurant existing = restaurantOwnedBy(restId, ownerAId);
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(existing));
        when(menuItemRepository.save(any(MenuItem.class))).thenAnswer(inv -> {
            MenuItem item = inv.getArgument(0);
            ReflectionTestUtils.setField(item, "id", UUID.randomUUID());
            return item;
        });

        MenuItemResponse created = restaurantService.addMenuItem(
                restId, new MenuItemRequest("Margherita Pizza", "Classic", new BigDecimal("299.00"), null), ownerA);
        assertThat(created.restaurantId()).isEqualTo(restId);
        assertThat(created.available()).isTrue();

        assertThatThrownBy(() -> restaurantService.addMenuItem(
                restId, new MenuItemRequest("Fake Item", "Sneaky", new BigDecimal("1.00"), true), ownerB))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void updateMenuItemEnforcesOwnershipAndRestaurantScoping() {
        UUID restId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        Restaurant existing = restaurantOwnedBy(restId, ownerAId);
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> restaurantService.updateMenuItem(
                restId, itemId, new MenuItemRequest("X", null, new BigDecimal("10.00"), true), ownerB))
                .isInstanceOf(ForbiddenException.class);

        when(menuItemRepository.findByIdAndRestaurantId(itemId, restId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> restaurantService.updateMenuItem(
                restId, itemId, new MenuItemRequest("X", null, new BigDecimal("10.00"), true), ownerA))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Menu item not found");

        MenuItem realItem = new MenuItem(restId, "Old Name", "Old", new BigDecimal("100.00"), true);
        ReflectionTestUtils.setField(realItem, "id", itemId);
        when(menuItemRepository.findByIdAndRestaurantId(itemId, restId)).thenReturn(Optional.of(realItem));
        when(menuItemRepository.save(realItem)).thenReturn(realItem);

        MenuItemResponse updated = restaurantService.updateMenuItem(
                restId, itemId, new MenuItemRequest("New Name", null, new BigDecimal("150.00"), false), admin);
        assertThat(updated.name()).isEqualTo("New Name");
        assertThat(updated.price()).isEqualByComparingTo("150.00");
        assertThat(updated.available()).isFalse();
        assertThat(updated.description()).isEqualTo("Old");
    }

    @Test
    void listMenuItemsThrowsNotFoundWhenRestaurantMissing() {
        UUID restId = UUID.randomUUID();
        when(restaurantRepository.findById(restId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> restaurantService.listMenuItems(restId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void listMyRestaurantsQueriesByCallerId() {
        UUID restId = UUID.randomUUID();
        when(restaurantRepository.findByOwnerUserIdOrderByNameAsc(ownerAId))
                .thenReturn(List.of(restaurantOwnedBy(restId, ownerAId)));

        List<RestaurantResponse> results = restaurantService.listMyRestaurants(ownerA);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).id()).isEqualTo(restId);
    }
}

