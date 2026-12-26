package com.tomato.order;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link Order} entities.
 */
public interface OrderRepository extends JpaRepository<Order, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE Order o
               SET o.assignedRiderId = :riderId,
                   o.version = o.version + 1,
                   o.updatedAt = CURRENT_TIMESTAMP
             WHERE o.id = :orderId
               AND o.status = com.tomato.order.OrderStatus.READY
               AND o.assignedRiderId IS NULL
            """)
    int assignRiderIfReadyAndUnassigned(
            @Param("orderId") UUID orderId,
            @Param("riderId") UUID riderId);

    List<Order> findByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    List<Order> findByRestaurantIdInOrderByCreatedAtDesc(Collection<UUID> restaurantIds);

    List<Order> findByAssignedRiderIdOrderByCreatedAtDesc(UUID assignedRiderId);

    List<Order> findByAssignedRiderIdAndStatusIn(UUID assignedRiderId, Collection<OrderStatus> statuses);

    List<Order> findAllByOrderByCreatedAtDesc();
}

