package com.tomato.tracking;

import com.tomato.auth.UserRole;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.order.OrderStatusChangedEvent;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.RiderLocationUpdatedEvent;
import com.tomato.rider.RiderOfflineEvent;
import com.tomato.tracking.dto.RiderLocationDto;
import com.tomato.tracking.dto.TrackingEventPayload;
import com.tomato.tracking.dto.TrackingSnapshotResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link TrackingEventListener} covering status changes, batched rider location
 * updates, ETA change deduplication, offline transitions, and terminal cleanup.
 */
@ExtendWith(MockitoExtension.class)
class TrackingEventListenerTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");

    @Mock private OrderRepository orderRepository;
    @Mock private RestaurantRepository restaurantRepository;
    @Mock private TrackingService trackingService;
    @Mock private TrackingPubSubBridge pubSubBridge;

    private TrackingEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new TrackingEventListener(orderRepository, restaurantRepository, trackingService, pubSubBridge);
        lenientCreatePayload();
    }

    private void lenientCreatePayload() {
        org.mockito.Mockito.lenient()
                .when(trackingService.createEventPayload(anyString(), any(UUID.class), any(TrackingSnapshotResponse.class)))
                .thenAnswer(inv -> new TrackingEventPayload(
                        inv.getArgument(1) + "-1",
                        inv.getArgument(0),
                        inv.getArgument(1),
                        inv.getArgument(2),
                        NOW));
    }

    private Order order(UUID orderId, UUID restaurantId, UUID riderId, OrderStatus status) {
        Order o = new Order(UUID.randomUUID(), restaurantId, "Addr", 12.9784, 77.6408, new BigDecimal("199.00"));
        ReflectionTestUtils.setField(o, "id", orderId);
        ReflectionTestUtils.setField(o, "assignedRiderId", riderId);
        ReflectionTestUtils.setField(o, "status", status);
        return o;
    }

    private TrackingSnapshotResponse snapshot(UUID orderId, OrderStatus status, Integer etaMinutes, boolean live) {
        return new TrackingSnapshotResponse(
                orderId,
                status,
                true,
                live ? new RiderLocationDto(12.9716, 77.5946) : null,
                live ? NOW : null,
                live,
                etaMinutes,
                etaMinutes == null ? null : NOW.plusSeconds(etaMinutes * 60L),
                live,
                NOW,
                "status");
    }

    @Test
    void onOrderStatusChangedPublishesStatusAndEtaThenSkipsEtaOnDelivered() {
        UUID orderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();

        Order pickedUp = order(orderId, restId, riderId, OrderStatus.PICKED_UP);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(pickedUp));
        when(trackingService.buildSnapshot(pickedUp, null))
                .thenReturn(snapshot(orderId, OrderStatus.PICKED_UP, 14, true));

        listener.onOrderStatusChanged(new OrderStatusChangedEvent(
                orderId, restId, pickedUp.getCustomerId(), riderId,
                OrderStatus.READY, OrderStatus.PICKED_UP, riderId, UserRole.RIDER, "picked up", NOW));

        Order delivered = order(orderId, restId, riderId, OrderStatus.DELIVERED);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(delivered));
        when(trackingService.buildSnapshot(delivered, null))
                .thenReturn(snapshot(orderId, OrderStatus.DELIVERED, 0, false));

        listener.onOrderStatusChanged(new OrderStatusChangedEvent(
                orderId, restId, delivered.getCustomerId(), riderId,
                OrderStatus.PICKED_UP, OrderStatus.DELIVERED, riderId, UserRole.RIDER, "delivered", NOW));

        ArgumentCaptor<TrackingEventPayload> captor = ArgumentCaptor.forClass(TrackingEventPayload.class);
        verify(pubSubBridge, times(3)).publish(captor.capture());
        assertThat(captor.getAllValues()).extracting(TrackingEventPayload::eventType)
                .containsExactly(
                        SseEmitterRegistry.EVENT_ORDER_STATUS_UPDATED,
                        SseEmitterRegistry.EVENT_ETA_UPDATED,
                        SseEmitterRegistry.EVENT_ORDER_STATUS_UPDATED);
    }

    @Test
    void onRiderLocationUpdatedBatchesRestaurantsAndDeduplicatesUnchangedEta() {
        UUID riderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        UUID order1Id = UUID.randomUUID();
        UUID order2Id = UUID.randomUUID();

        Order o1 = order(order1Id, restId, riderId, OrderStatus.READY);
        Order o2 = order(order2Id, restId, riderId, OrderStatus.PICKED_UP);
        Restaurant rest = new Restaurant(UUID.randomUUID(), "M5 Kitchen", "MG Rd", 12.9716, 77.5946, true);
        ReflectionTestUtils.setField(rest, "id", restId);

        when(orderRepository.findByAssignedRiderIdAndStatusIn(
                eq(riderId), eq(List.of(OrderStatus.READY, OrderStatus.PICKED_UP))))
                .thenReturn(List.of(o1, o2));
        when(restaurantRepository.findAllById(Set.of(restId))).thenReturn(List.of(rest));
        when(trackingService.buildSnapshot(o1, rest))
                .thenReturn(snapshot(order1Id, OrderStatus.READY, 18, true));
        when(trackingService.buildSnapshot(o2, rest))
                .thenReturn(snapshot(order2Id, OrderStatus.PICKED_UP, 10, true))
                .thenReturn(snapshot(order2Id, OrderStatus.PICKED_UP, 10, true));

        // Ping 1: publishes location-updated + eta-updated for both orders
        listener.onRiderLocationUpdated(new RiderLocationUpdatedEvent(riderId, 12.9716, 77.5946, NOW));
        // Ping 2: ETA unchanged -> only location-updated published (no duplicate eta-updated)
        listener.onRiderLocationUpdated(new RiderLocationUpdatedEvent(riderId, 12.9720, 77.5950, NOW.plusSeconds(5)));

        verify(restaurantRepository, times(2)).findAllById(Set.of(restId));
        ArgumentCaptor<TrackingEventPayload> captor = ArgumentCaptor.forClass(TrackingEventPayload.class);
        verify(pubSubBridge, times(6)).publish(captor.capture());

        long etaEvents = captor.getAllValues().stream()
                .filter(p -> p.eventType().equals(SseEmitterRegistry.EVENT_ETA_UPDATED))
                .count();
        long locationEvents = captor.getAllValues().stream()
                .filter(p -> p.eventType().equals(SseEmitterRegistry.EVENT_LOCATION_UPDATED))
                .count();
        assertThat(locationEvents).isEqualTo(4);
        assertThat(etaEvents).isEqualTo(2);
    }

    @Test
    void onRiderLocationUpdatedDoesNothingWhenRiderHasNoActiveOrders() {
        UUID riderId = UUID.randomUUID();
        when(orderRepository.findByAssignedRiderIdAndStatusIn(
                eq(riderId), eq(List.of(OrderStatus.READY, OrderStatus.PICKED_UP))))
                .thenReturn(List.of());

        listener.onRiderLocationUpdated(new RiderLocationUpdatedEvent(riderId, 12.97, 77.59, NOW));

        verify(restaurantRepository, never()).findAllById(any());
        verify(pubSubBridge, never()).publish(any());
    }

    @Test
    void onRiderOfflinePublishesTrackingUnavailableAndResetsCachedEta() {
        UUID riderId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        Order o = order(orderId, restId, riderId, OrderStatus.PICKED_UP);

        Restaurant rest = new Restaurant(UUID.randomUUID(), "M5 Kitchen", "MG Rd", 12.9716, 77.5946, true);
        ReflectionTestUtils.setField(rest, "id", restId);

        when(orderRepository.findByAssignedRiderIdAndStatusIn(
                eq(riderId), eq(List.of(OrderStatus.READY, OrderStatus.PICKED_UP))))
                .thenReturn(List.of(o));
        when(trackingService.buildSnapshot(eq(o), eq((Restaurant) null)))
                .thenReturn(snapshot(orderId, OrderStatus.PICKED_UP, null, false));
        when(trackingService.buildSnapshot(eq(o), eq(rest)))
                .thenReturn(snapshot(orderId, OrderStatus.PICKED_UP, 12, true));
        when(restaurantRepository.findAllById(Set.of(restId))).thenReturn(List.of(rest));

        // Prime cached ETA at 12, go offline (clears cache), reconnect with ETA 12 -> emits eta-updated again
        listener.onRiderLocationUpdated(new RiderLocationUpdatedEvent(riderId, 12.97, 77.59, NOW));
        listener.onRiderOffline(new RiderOfflineEvent(riderId, NOW.plusSeconds(60)));
        listener.onRiderLocationUpdated(new RiderLocationUpdatedEvent(riderId, 12.97, 77.59, NOW.plusSeconds(90)));

        ArgumentCaptor<TrackingEventPayload> captor = ArgumentCaptor.forClass(TrackingEventPayload.class);
        verify(pubSubBridge, times(5)).publish(captor.capture());
        assertThat(captor.getAllValues()).extracting(TrackingEventPayload::eventType)
                .containsExactly(
                        SseEmitterRegistry.EVENT_LOCATION_UPDATED,
                        SseEmitterRegistry.EVENT_ETA_UPDATED,
                        SseEmitterRegistry.EVENT_TRACKING_UNAVAILABLE,
                        SseEmitterRegistry.EVENT_LOCATION_UPDATED,
                        SseEmitterRegistry.EVENT_ETA_UPDATED);
    }
}

