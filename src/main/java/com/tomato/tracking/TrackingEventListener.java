package com.tomato.tracking;

import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.order.OrderStatusChangedEvent;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.RiderLocationUpdatedEvent;
import com.tomato.rider.RiderOfflineEvent;
import com.tomato.tracking.dto.TrackingSnapshotResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Connects committed order status changes, rider GPS updates, and rider offline transitions
 * to real-time SSE tracking via {@link TrackingPubSubBridge}.
 *
 * <p>All handlers run {@code AFTER_COMMIT} so clients never see uncommitted or rolled-back state.
 */
@Component
public class TrackingEventListener {

    private static final Logger log = LoggerFactory.getLogger(TrackingEventListener.class);
    private static final List<OrderStatus> ACTIVE_TRACKING_STATUSES =
            List.of(OrderStatus.READY, OrderStatus.PICKED_UP);

    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final TrackingService trackingService;
    private final TrackingPubSubBridge pubSubBridge;
    private final Map<UUID, Integer> lastPublishedEtaByOrder = new ConcurrentHashMap<>();

    public TrackingEventListener(
            OrderRepository orderRepository,
            RestaurantRepository restaurantRepository,
            TrackingService trackingService,
            TrackingPubSubBridge pubSubBridge) {
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.trackingService = trackingService;
        this.pubSubBridge = pubSubBridge;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderStatusChanged(OrderStatusChangedEvent event) {
        try {
            Order order = orderRepository.findById(event.orderId()).orElse(null);
            if (order == null) {
                return;
            }
            TrackingSnapshotResponse snapshot = trackingService.buildSnapshot(order, null);
            publishSnapshotAndEtaChange(
                    SseEmitterRegistry.EVENT_ORDER_STATUS_UPDATED, order.getId(), snapshot);

            if (order.getStatus() == OrderStatus.DELIVERED || order.getStatus() == OrderStatus.CANCELLED) {
                lastPublishedEtaByOrder.remove(order.getId());
            }
        } catch (RuntimeException ex) {
            log.warn("Failed publishing order status tracking event for order {}: {}",
                    event.orderId(), ex.getMessage());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRiderLocationUpdated(RiderLocationUpdatedEvent event) {
        try {
            List<Order> activeOrders = orderRepository.findByAssignedRiderIdAndStatusIn(
                    event.riderId(), ACTIVE_TRACKING_STATUSES);
            if (activeOrders.isEmpty()) {
                return;
            }

            Set<UUID> restaurantIds = activeOrders.stream()
                    .map(Order::getRestaurantId)
                    .collect(Collectors.toSet());
            Map<UUID, Restaurant> restaurantsById = restaurantRepository.findAllById(restaurantIds).stream()
                    .collect(Collectors.toMap(Restaurant::getId, Function.identity()));

            for (Order order : activeOrders) {
                Restaurant restaurant = restaurantsById.get(order.getRestaurantId());
                TrackingSnapshotResponse snapshot = trackingService.buildSnapshot(order, restaurant);
                publishSnapshotAndEtaChange(
                        SseEmitterRegistry.EVENT_LOCATION_UPDATED, order.getId(), snapshot);
            }
        } catch (RuntimeException ex) {
            log.warn("Failed publishing location tracking event for rider {}: {}",
                    event.riderId(), ex.getMessage());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRiderOffline(RiderOfflineEvent event) {
        try {
            List<Order> activeOrders = orderRepository.findByAssignedRiderIdAndStatusIn(
                    event.riderId(), ACTIVE_TRACKING_STATUSES);
            for (Order order : activeOrders) {
                TrackingSnapshotResponse snapshot = trackingService.buildSnapshot(order, null);
                pubSubBridge.publish(trackingService.createEventPayload(
                        SseEmitterRegistry.EVENT_TRACKING_UNAVAILABLE, order.getId(), snapshot));
                lastPublishedEtaByOrder.remove(order.getId());
            }
        } catch (RuntimeException ex) {
            log.warn("Failed publishing offline tracking event for rider {}: {}",
                    event.riderId(), ex.getMessage());
        }
    }

    private void publishSnapshotAndEtaChange(
            String primaryEventType, UUID orderId, TrackingSnapshotResponse snapshot) {
        pubSubBridge.publish(trackingService.createEventPayload(primaryEventType, orderId, snapshot));

        Integer newEta = snapshot.estimatedArrivalMinutes();
        boolean terminal = snapshot.orderStatus() == OrderStatus.DELIVERED
                || snapshot.orderStatus() == OrderStatus.CANCELLED;
        if (terminal) {
            lastPublishedEtaByOrder.remove(orderId);
            return;
        }
        Integer previousEta = lastPublishedEtaByOrder.get(orderId);
        if (newEta != null && !Objects.equals(previousEta, newEta)) {
            lastPublishedEtaByOrder.put(orderId, newEta);
            pubSubBridge.publish(trackingService.createEventPayload(
                    SseEmitterRegistry.EVENT_ETA_UPDATED, orderId, snapshot));
        } else if (newEta == null) {
            lastPublishedEtaByOrder.remove(orderId);
        }
    }
}
