package com.tomato.order;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.BadRequestException;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderItemRequest;
import com.tomato.order.dto.OrderResponse;
import com.tomato.restaurant.MenuItem;
import com.tomato.restaurant.MenuItemRepository;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Comprehensive unit tests for {@link OrderService}: server-side pricing, state machine,
 * payment gating, role/ownership isolation, cancellation rules, and idempotency.
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private OrderStatusHistoryRepository historyRepository;
    @Mock private RestaurantRepository restaurantRepository;
    @Mock private MenuItemRepository menuItemRepository;
    @Mock private RiderRepository riderRepository;
    @Mock private IdempotencyService idempotencyService;
    @Mock private ApplicationEventPublisher eventPublisher;

    private OrderService orderService;

    private UUID customerId, otherCustomerId, ownerId, otherOwnerId, riderUserId, otherRiderUserId;
    private UUID riderId, otherRiderId, restaurantId, item1Id, item2Id;
    private TomatoUserDetails customer, otherCustomer, owner, otherOwner, riderUser, otherRiderUser, admin;

    @BeforeEach
    void setUp() {
        orderService = new OrderService(
                orderRepository, orderItemRepository, historyRepository,
                restaurantRepository, menuItemRepository, riderRepository,
                idempotencyService, eventPublisher, true
        );

        customerId = UUID.randomUUID();
        otherCustomerId = UUID.randomUUID();
        ownerId = UUID.randomUUID();
        otherOwnerId = UUID.randomUUID();
        riderUserId = UUID.randomUUID();
        otherRiderUserId = UUID.randomUUID();
        riderId = UUID.randomUUID();
        otherRiderId = UUID.randomUUID();
        restaurantId = UUID.randomUUID();
        item1Id = UUID.randomUUID();
        item2Id = UUID.randomUUID();

        customer = new TomatoUserDetails(customerId, "cust@tomato.local", "Customer", UserRole.CUSTOMER);
        otherCustomer = new TomatoUserDetails(otherCustomerId, "other@tomato.local", "Other", UserRole.CUSTOMER);
        owner = new TomatoUserDetails(ownerId, "owner@tomato.local", "Owner", UserRole.RESTAURANT);
        otherOwner = new TomatoUserDetails(otherOwnerId, "owner2@tomato.local", "Other Owner", UserRole.RESTAURANT);
        riderUser = new TomatoUserDetails(riderUserId, "rider@tomato.local", "Rider A", UserRole.RIDER);
        otherRiderUser = new TomatoUserDetails(otherRiderUserId, "rider2@tomato.local", "Rider B", UserRole.RIDER);
        admin = new TomatoUserDetails(UUID.randomUUID(), "admin@tomato.local", "Admin", UserRole.ADMIN);
    }

    private Restaurant openRestaurant(UUID restId, UUID restOwnerId) {
        Restaurant r = new Restaurant(restOwnerId, "ABC Restaurant", "12 MG Rd", 12.9716, 77.5946, true);
        ReflectionTestUtils.setField(r, "id", restId);
        return r;
    }

    private MenuItem menuItem(UUID id, String name, String price, boolean available) {
        MenuItem m = new MenuItem(restaurantId, name, "Desc", new BigDecimal(price), available);
        ReflectionTestUtils.setField(m, "id", id);
        return m;
    }

    private Order sampleOrder(OrderStatus status, PaymentStatus paymentStatus, UUID assignedRiderId) {
        Order o = new Order(customerId, restaurantId, "12 MG Rd", 12.97, 77.59, new BigDecimal("658.00"));
        ReflectionTestUtils.setField(o, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(o, "status", status);
        ReflectionTestUtils.setField(o, "paymentStatus", paymentStatus);
        ReflectionTestUtils.setField(o, "assignedRiderId", assignedRiderId);
        return o;
    }

    private Rider riderProfile(UUID id, UUID userId) {
        Rider r = new Rider(userId, 2);
        ReflectionTestUtils.setField(r, "id", id);
        return r;
    }

    @Test
    void createsOrderWithServerCalculatedTotalAndMergesDuplicateLineItems() {
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(openRestaurant(restaurantId, ownerId)));
        when(menuItemRepository.findByIdAndRestaurantId(item1Id, restaurantId))
                .thenReturn(Optional.of(menuItem(item1Id, "Margherita Pizza", "299.00", true)));
        when(menuItemRepository.findByIdAndRestaurantId(item2Id, restaurantId))
                .thenReturn(Optional.of(menuItem(item2Id, "Garlic Naan", "60.00", true)));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            ReflectionTestUtils.setField(o, "id", UUID.randomUUID());
            return o;
        });
        when(orderItemRepository.save(any(OrderItem.class))).thenAnswer(inv -> inv.getArgument(0));
        when(historyRepository.save(any(OrderStatusHistory.class))).thenAnswer(inv -> inv.getArgument(0));

        // 2 * 299.00 (merged 1+1) + 1 * 60.00 = 658.00
        CreateOrderRequest request = new CreateOrderRequest(
                restaurantId,
                List.of(
                        new OrderItemRequest(item1Id, 1),
                        new OrderItemRequest(item2Id, 1),
                        new OrderItemRequest(item1Id, 1)
                ),
                "  45 Park St  ", 12.97, 77.59
        );

        OrderService.OrderCreationResult result = orderService.createOrder(request, null, customer);

        assertThat(result.replayed()).isFalse();
        assertThat(result.response().status()).isEqualTo(OrderStatus.PLACED);
        assertThat(result.response().paymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(result.response().totalAmount()).isEqualByComparingTo("658.00");
        assertThat(result.response().deliveryAddress()).isEqualTo("45 Park St");
        assertThat(result.response().items()).hasSize(2);
        assertThat(result.response().statusHistory()).hasSize(1);
        verify(eventPublisher).publishEvent(any(OrderStatusChangedEvent.class));
    }

    @Test
    void rejectsOrderCreationForClosedRestaurantWrongMenuItemUnavailableItemOrBadQuantity() {
        CreateOrderRequest request = new CreateOrderRequest(
                restaurantId, List.of(new OrderItemRequest(item1Id, 1)), "Addr", 12.97, 77.59);

        // Non-customer forbidden
        assertThatThrownBy(() -> orderService.createOrder(request, null, riderUser))
                .isInstanceOf(ForbiddenException.class);

        // Missing restaurant
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> orderService.createOrder(request, null, customer))
                .isInstanceOf(ResourceNotFoundException.class);

        // Closed restaurant
        Restaurant closed = new Restaurant(ownerId, "Closed", "Addr", 12.97, 77.59, false);
        ReflectionTestUtils.setField(closed, "id", restaurantId);
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(closed));
        assertThatThrownBy(() -> orderService.createOrder(request, null, customer))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("closed");

        // Item does not belong to restaurant
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(openRestaurant(restaurantId, ownerId)));
        when(menuItemRepository.findByIdAndRestaurantId(item1Id, restaurantId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> orderService.createOrder(request, null, customer))
                .isInstanceOf(BadRequestException.class);

        // Unavailable menu item
        when(menuItemRepository.findByIdAndRestaurantId(item1Id, restaurantId))
                .thenReturn(Optional.of(menuItem(item1Id, "Sold Out", "100.00", false)));
        assertThatThrownBy(() -> orderService.createOrder(request, null, customer))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("unavailable");

        // Bad quantity
        CreateOrderRequest badQty = new CreateOrderRequest(
                restaurantId, List.of(new OrderItemRequest(item1Id, 0)), "Addr", 12.97, 77.59);
        assertThatThrownBy(() -> orderService.createOrder(badQty, null, customer))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void replaysSavedOrderForDuplicateIdempotencyKeyAndConcurrentWinner() {
        OrderResponse cached = new OrderResponse(
                UUID.randomUUID(), customerId, restaurantId, null,
                OrderStatus.PLACED, PaymentStatus.PENDING, "Addr", 12.97, 77.59,
                new BigDecimal("299.00"), null, null, null, null, 0L,
                Instant.now(), Instant.now(), List.of(), List.of()
        );
        CreateOrderRequest request = new CreateOrderRequest(
                restaurantId, List.of(new OrderItemRequest(item1Id, 1)), "Addr", 12.97, 77.59);

        when(idempotencyService.normalizeAndValidateKey("key-1")).thenReturn("key-1");
        when(idempotencyService.computeCreateOrderHash(eq(request), any())).thenReturn("hash-1");

        // Case 1: Already stored before claim
        IdempotencyService.StoredResponse stored = new IdempotencyService.StoredResponse("hash-1", 201, "{}");
        when(idempotencyService.findActive(customerId, OrderService.CREATE_ORDER_ENDPOINT, "key-1"))
                .thenReturn(Optional.of(stored));
        when(idempotencyService.verifyHashAndDeserialize(stored, "hash-1")).thenReturn(cached);

        OrderService.OrderCreationResult replay1 = orderService.createOrder(request, "key-1", customer);
        assertThat(replay1.replayed()).isTrue();
        assertThat(replay1.response().id()).isEqualTo(cached.id());
        verify(orderRepository, never()).save(any());

        // Case 2: Concurrent race — findActive initially empty, tryClaim returns false, second findActive hits winner
        when(idempotencyService.findActive(customerId, OrderService.CREATE_ORDER_ENDPOINT, "key-1"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(stored));
        when(idempotencyService.tryClaim(customerId, OrderService.CREATE_ORDER_ENDPOINT, "key-1", "hash-1"))
                .thenReturn(false);

        OrderService.OrderCreationResult replay2 = orderService.createOrder(request, "key-1", customer);
        assertThat(replay2.replayed()).isTrue();
        assertThat(replay2.response().id()).isEqualTo(cached.id());
        verify(orderRepository, never()).save(any());
    }

    @Test
    void rejectsSameIdempotencyKeyWithDifferentPayload() {
        CreateOrderRequest request = new CreateOrderRequest(
                restaurantId, List.of(new OrderItemRequest(item1Id, 2)), "Addr", 12.97, 77.59);
        IdempotencyService.StoredResponse stored = new IdempotencyService.StoredResponse("old-hash", 201, "{}");

        when(idempotencyService.normalizeAndValidateKey("key-1")).thenReturn("key-1");
        when(idempotencyService.computeCreateOrderHash(eq(request), any())).thenReturn("new-hash");
        when(idempotencyService.findActive(customerId, OrderService.CREATE_ORDER_ENDPOINT, "key-1"))
                .thenReturn(Optional.of(stored));
        when(idempotencyService.verifyHashAndDeserialize(stored, "new-hash"))
                .thenThrow(new ConflictException("Idempotency-Key was already used with a different request payload"));

        assertThatThrownBy(() -> orderService.createOrder(request, "key-1", customer))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("different request payload");
        verify(orderRepository, never()).save(any());
    }

    @Test
    void enforcesPaymentGateAndRunsFullValidLifecycle() {
        Order order = sampleOrder(OrderStatus.PLACED, PaymentStatus.PENDING, riderId);
        Rider assignedRider = riderProfile(riderId, riderUserId);
        ReflectionTestUtils.setField(assignedRider, "online", true);
        ReflectionTestUtils.setField(assignedRider, "activeOrderCount", 2);
        ReflectionTestUtils.setField(assignedRider, "availabilityStatus", com.tomato.rider.RiderAvailabilityStatus.BUSY);

        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(openRestaurant(restaurantId, ownerId)));
        when(riderRepository.findByUserId(riderUserId)).thenReturn(Optional.of(assignedRider));
        when(riderRepository.findByIdForUpdate(riderId)).thenReturn(Optional.of(assignedRider));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderItemRepository.findByOrderIdOrderByItemNameSnapshotAsc(order.getId())).thenReturn(List.of());
        when(historyRepository.findByOrderIdOrderByCreatedAtAsc(order.getId())).thenReturn(List.of());

        // Blocked before payment succeeds
        assertThatThrownBy(() -> orderService.acceptOrder(order.getId(), owner))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("payment");

        // Once payment succeeds (simulated M6 update)
        ReflectionTestUtils.setField(order, "paymentStatus", PaymentStatus.SUCCEEDED);

        assertThat(orderService.acceptOrder(order.getId(), owner).status()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(orderService.markReady(order.getId(), owner).status()).isEqualTo(OrderStatus.READY);
        assertThat(orderService.markPickedUp(order.getId(), riderUser).status()).isEqualTo(OrderStatus.PICKED_UP);
        assertThat(orderService.markDelivered(order.getId(), riderUser).status()).isEqualTo(OrderStatus.DELIVERED);
        // Capacity slot released on delivery (2 -> 1, BUSY -> AVAILABLE)
        assertThat(assignedRider.getActiveOrderCount()).isEqualTo(1);
        assertThat(assignedRider.getAvailabilityStatus()).isEqualTo(com.tomato.rider.RiderAvailabilityStatus.AVAILABLE);

        // Terminal state cannot move back
        assertThatThrownBy(() -> orderService.acceptOrder(order.getId(), owner))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("DELIVERED -> ACCEPTED");
    }

    @Test
    void enforcesOwnershipAndRoleChecksOnViewAndTransitions() {
        Order order = sampleOrder(OrderStatus.READY, PaymentStatus.SUCCEEDED, riderId);
        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(openRestaurant(restaurantId, ownerId)));
        when(riderRepository.findByUserId(otherRiderUserId)).thenReturn(Optional.of(riderProfile(otherRiderId, otherRiderUserId)));

        assertThatThrownBy(() -> orderService.getOrder(order.getId(), otherCustomer))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> orderService.getOrder(order.getId(), otherOwner))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> orderService.getOrder(order.getId(), otherRiderUser))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> orderService.markReady(order.getId(), otherOwner))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> orderService.markPickedUp(order.getId(), otherRiderUser))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void enforcesCancellationRulesAndRecordsAuditHistory() {
        Order placedOrder = sampleOrder(OrderStatus.PLACED, PaymentStatus.PENDING, null);
        when(orderRepository.findByIdForUpdate(placedOrder.getId())).thenReturn(Optional.of(placedOrder));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderItemRepository.findByOrderIdOrderByItemNameSnapshotAsc(placedOrder.getId())).thenReturn(List.of());
        when(historyRepository.findByOrderIdOrderByCreatedAtAsc(placedOrder.getId())).thenReturn(List.of());

        OrderResponse cancelled = orderService.cancelOrder(placedOrder.getId(), "Changed my mind", customer);
        assertThat(cancelled.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(cancelled.cancelledByRole()).isEqualTo("CUSTOMER");
        assertThat(cancelled.cancellationReason()).isEqualTo("Changed my mind");

        ArgumentCaptor<OrderStatusHistory> historyCaptor = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(historyRepository).save(historyCaptor.capture());
        assertThat(historyCaptor.getValue().getFromStatus()).isEqualTo(OrderStatus.PLACED);
        assertThat(historyCaptor.getValue().getToStatus()).isEqualTo(OrderStatus.CANCELLED);

        // Customer cannot cancel ACCEPTED order (403)
        Order acceptedOrder = sampleOrder(OrderStatus.ACCEPTED, PaymentStatus.SUCCEEDED, null);
        when(orderRepository.findByIdForUpdate(acceptedOrder.getId())).thenReturn(Optional.of(acceptedOrder));
        assertThatThrownBy(() -> orderService.cancelOrder(acceptedOrder.getId(), "Too late", customer))
                .isInstanceOf(ForbiddenException.class);

        // Nobody can cancel PICKED_UP order (409)
        Order pickedUpOrder = sampleOrder(OrderStatus.PICKED_UP, PaymentStatus.SUCCEEDED, riderId);
        when(orderRepository.findByIdForUpdate(pickedUpOrder.getId())).thenReturn(Optional.of(pickedUpOrder));
        assertThatThrownBy(() -> orderService.cancelOrder(pickedUpOrder.getId(), "Stop", admin))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("PICKED_UP -> CANCELLED");
    }

    @Test
    void listsMyOrdersByRole() {
        Order order = sampleOrder(OrderStatus.PLACED, PaymentStatus.PENDING, null);
        when(orderItemRepository.findByOrderIdOrderByItemNameSnapshotAsc(order.getId())).thenReturn(List.of());
        when(historyRepository.findByOrderIdOrderByCreatedAtAsc(order.getId())).thenReturn(List.of());

        when(orderRepository.findByCustomerIdOrderByCreatedAtDesc(customerId)).thenReturn(List.of(order));
        assertThat(orderService.listMyOrders(customer)).hasSize(1);

        when(restaurantRepository.findByOwnerUserIdOrderByNameAsc(ownerId))
                .thenReturn(List.of(openRestaurant(restaurantId, ownerId)));
        when(orderRepository.findByRestaurantIdInOrderByCreatedAtDesc(List.of(restaurantId)))
                .thenReturn(List.of(order));
        assertThat(orderService.listMyOrders(owner)).hasSize(1);

        when(riderRepository.findByUserId(riderUserId)).thenReturn(Optional.of(riderProfile(riderId, riderUserId)));
        when(orderRepository.findByAssignedRiderIdOrderByCreatedAtDesc(riderId)).thenReturn(List.of(order));
        assertThat(orderService.listMyOrders(riderUser)).hasSize(1);

        when(orderRepository.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(order));
        assertThat(orderService.listMyOrders(admin)).hasSize(1);
    }
}

