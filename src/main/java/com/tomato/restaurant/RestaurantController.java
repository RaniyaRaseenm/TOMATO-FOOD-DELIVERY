package com.tomato.restaurant;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.restaurant.dto.MenuItemRequest;
import com.tomato.restaurant.dto.MenuItemResponse;
import com.tomato.restaurant.dto.RestaurantRequest;
import com.tomato.restaurant.dto.RestaurantResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * REST endpoints for listing, creating, and updating restaurants and menu items.
 *
 * <p>Role checks ({@code @PreAuthorize}) block customers/riders from mutating catalog data;
 * ownership checks inside {@link RestaurantService} block one restaurant owner from editing
 * another owner's restaurant or menu (IDOR protection).
 */
@RestController
@RequestMapping("/api/restaurants")
public class RestaurantController {

    private final RestaurantService restaurantService;

    public RestaurantController(RestaurantService restaurantService) {
        this.restaurantService = restaurantService;
    }

    @GetMapping
    public List<RestaurantResponse> listRestaurants() {
        return restaurantService.listAllRestaurants();
    }

    @GetMapping("/my")
    @PreAuthorize("hasAnyRole('RESTAURANT', 'ADMIN')")
    public List<RestaurantResponse> listMyRestaurants() {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return restaurantService.listMyRestaurants(caller);
    }

    @GetMapping("/{id}")
    public RestaurantResponse getRestaurant(@PathVariable UUID id) {
        return restaurantService.getRestaurant(id);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('RESTAURANT', 'ADMIN')")
    public ResponseEntity<RestaurantResponse> createRestaurant(
            @Valid @RequestBody RestaurantRequest request) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        RestaurantResponse response = restaurantService.createRestaurant(request, caller);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('RESTAURANT', 'ADMIN')")
    public RestaurantResponse updateRestaurant(
            @PathVariable UUID id,
            @Valid @RequestBody RestaurantRequest request) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return restaurantService.updateRestaurant(id, request, caller);
    }

    @GetMapping("/{id}/menu")
    public List<MenuItemResponse> listMenu(@PathVariable UUID id) {
        return restaurantService.listMenuItems(id);
    }

    @PostMapping("/{id}/menu")
    @PreAuthorize("hasAnyRole('RESTAURANT', 'ADMIN')")
    public ResponseEntity<MenuItemResponse> addMenuItem(
            @PathVariable UUID id,
            @Valid @RequestBody MenuItemRequest request) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        MenuItemResponse response = restaurantService.addMenuItem(id, request, caller);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PutMapping("/{id}/menu/{itemId}")
    @PreAuthorize("hasAnyRole('RESTAURANT', 'ADMIN')")
    public MenuItemResponse updateMenuItem(
            @PathVariable UUID id,
            @PathVariable UUID itemId,
            @Valid @RequestBody MenuItemRequest request) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return restaurantService.updateMenuItem(id, itemId, request, caller);
    }
}

