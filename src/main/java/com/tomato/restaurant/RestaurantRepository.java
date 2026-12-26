package com.tomato.restaurant;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link Restaurant} entities.
 */
public interface RestaurantRepository extends JpaRepository<Restaurant, UUID> {

    List<Restaurant> findAllByOrderByNameAsc();

    List<Restaurant> findByOwnerUserIdOrderByNameAsc(UUID ownerUserId);
}

