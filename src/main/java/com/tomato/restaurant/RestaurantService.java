package com.tomato.restaurant;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.restaurant.dto.MenuItemRequest;
import com.tomato.restaurant.dto.MenuItemResponse;
import com.tomato.restaurant.dto.RestaurantRequest;
import com.tomato.restaurant.dto.RestaurantResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Business logic for restaurant catalog management and ownership enforcement (M1 + Catalog).
 *
 * <p>Every mutating operation checks {@link SecurityUtils#assertOwnerOrAdmin} so Restaurant A
 * can never modify Restaurant B's details or menu items.
 */
@Service
public class RestaurantService {

    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;

    public RestaurantService(
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository) {
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
    }

    @Transactional(readOnly = true)
    public List<RestaurantResponse> listAllRestaurants() {
        return restaurantRepository.findAllByOrderByNameAsc().stream()
                .map(RestaurantResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<RestaurantResponse> listMyRestaurants(TomatoUserDetails caller) {
        return restaurantRepository.findByOwnerUserIdOrderByNameAsc(caller.getUserId()).stream()
                .map(RestaurantResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public RestaurantResponse getRestaurant(UUID restaurantId) {
        return RestaurantResponse.from(findRestaurantOrThrow(restaurantId));
    }

    @Transactional
    public RestaurantResponse createRestaurant(RestaurantRequest request, TomatoUserDetails caller) {
        boolean isOpen = request.open() == null || request.open();
        String address = normalizeOptionalText(request.address());

        Restaurant restaurant = new Restaurant(
                caller.getUserId(),
                request.name().trim(),
                address,
                request.latitude(),
                request.longitude(),
                isOpen
        );
        return RestaurantResponse.from(restaurantRepository.save(restaurant));
    }

    @Transactional
    public RestaurantResponse updateRestaurant(
            UUID restaurantId, RestaurantRequest request, TomatoUserDetails caller) {
        Restaurant restaurant = findRestaurantOrThrow(restaurantId);
        SecurityUtils.assertOwnerOrAdmin(
                restaurant.getOwnerUserId(),
                caller,
                "You do not have permission to update this restaurant"
        );

        boolean isOpen = request.open() == null ? restaurant.isOpen() : request.open();
        String address = request.address() == null ? restaurant.getAddress() : normalizeOptionalText(request.address());
        restaurant.updateDetails(
                request.name().trim(),
                address,
                request.latitude(),
                request.longitude(),
                isOpen
        );
        return RestaurantResponse.from(restaurantRepository.save(restaurant));
    }

    @Transactional(readOnly = true)
    public List<MenuItemResponse> listMenuItems(UUID restaurantId) {
        findRestaurantOrThrow(restaurantId);
        return menuItemRepository.findByRestaurantIdOrderByNameAsc(restaurantId).stream()
                .map(MenuItemResponse::from)
                .toList();
    }

    @Transactional
    public MenuItemResponse addMenuItem(
            UUID restaurantId, MenuItemRequest request, TomatoUserDetails caller) {
        Restaurant restaurant = findRestaurantOrThrow(restaurantId);
        SecurityUtils.assertOwnerOrAdmin(
                restaurant.getOwnerUserId(),
                caller,
                "You do not have permission to manage this restaurant's menu"
        );

        boolean available = request.available() == null || request.available();
        MenuItem item = new MenuItem(
                restaurant.getId(),
                request.name().trim(),
                normalizeOptionalText(request.description()),
                request.price(),
                available
        );
        return MenuItemResponse.from(menuItemRepository.save(item));
    }

    @Transactional
    public MenuItemResponse updateMenuItem(
            UUID restaurantId, UUID itemId, MenuItemRequest request, TomatoUserDetails caller) {
        Restaurant restaurant = findRestaurantOrThrow(restaurantId);
        SecurityUtils.assertOwnerOrAdmin(
                restaurant.getOwnerUserId(),
                caller,
                "You do not have permission to manage this restaurant's menu"
        );

        MenuItem item = menuItemRepository.findByIdAndRestaurantId(itemId, restaurant.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Menu item not found for this restaurant"));

        boolean available = request.available() == null ? item.isAvailable() : request.available();
        String description = request.description() == null
                ? item.getDescription()
                : normalizeOptionalText(request.description());
        item.updateDetails(
                request.name().trim(),
                description,
                request.price(),
                available
        );
        return MenuItemResponse.from(menuItemRepository.save(item));
    }

    private Restaurant findRestaurantOrThrow(UUID restaurantId) {
        return restaurantRepository.findById(restaurantId)
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant not found"));
    }

    private String normalizeOptionalText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}

