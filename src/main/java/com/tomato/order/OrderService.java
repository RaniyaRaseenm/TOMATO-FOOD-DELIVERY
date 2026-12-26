package com.tomato.order;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.BadRequestException;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderItemRequest;
import com.tomato.order.dto.OrderItemResponse;
import com.tomato.order.dto.OrderResponse;
import com.tomato.order.dto.OrderStatusHistoryResponse;
import com.tomato.restaurant.MenuItem;
import com.tomato.restaurant.MenuItemRepository;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Core business logic for M2: order creation with server-side total calculation,
 * PostgreSQL-backed idempotency, state machine transitions, cancellation policy,
 * and ownership-protected history/detail queries.
 */
@Service
public class OrderService {

    static final String CREATE_ORDER_ENDPOINT = "POST /api/orders";

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final RiderRepository riderRepository;
    private final IdempotencyService idempotencyService;
    private final ApplicationEventPublisher eventPublisher;
    private final boolean requirePaymentBeforeAccept;

    public OrderService(
            OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            OrderStatusHistoryRepository historyRepository,
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository,
            RiderRepository riderRepository,
            IdempotencyService idempotencyService,
            ApplicationEventPublisher eventPublisher,
            @Value("${tomato.order.require-payment-before-accept:true}") boolean requirePaymentBeforeAccept) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.historyRepository = historyRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.riderRepository = riderRepository;
        this.idempotencyService = idempotencyService;
        this.eventPublisher = eventPublisher;
        this.requirePaymentBeforeAccept = requirePaymentBeforeAccept;
    }

    /**
     * Creates a new order in {@code PLACED} status with server-calculated totals.
     * When {@code rawIdempotencyKey} is supplied, duplicate requests (including concurrent ones)
     * return the original response without creating duplicate rows.
     */
    @Transactional
    public OrderCreationResult createOrder(
            CreateOrderRequest request,
            String rawIdempotencyKey,
            TomatoUserDetails caller) {
        if (caller.getRole() != UserRole.CUSTOMER) {
            throw new ForbiddenException("Only CUSTOMER accounts can place orders");
        }

        String idempotencyKey = idempotencyService.normalizeAndValidateKey(rawIdempotencyKey);
        Map<UUID, Integer> mergedQuantities = mergeAndValidateQuantities(request.items());
        String requestHash = idempotencyKey == null
                ? null
                : idempotencyService.computeCreateOrderHash(request, mergedQuantities);

        if (idempotencyKey != null) {
            Optional<IdempotencyService.StoredResponse> existing =
                    idempotencyService.findActive(caller.getUserId(), CREATE_ORDER_ENDPOINT, idempotencyKey);
            if (existing.isPresent()) {
                OrderResponse replayed = idempotencyService.verifyHashAndDeserialize(existing.get(), requestHash);
                return new OrderCreationResult(replayed, true);
            }

            boolean claimed = idempotencyService.tryClaim(
                    caller.getUserId(), CREATE_ORDER_ENDPOINT, idempotencyKey, requestHash);
            if (!claimed) {
                // Another concurrent transaction won the unique index lock and just committed
                IdempotencyService.StoredResponse committed = idempotencyService
                        .findActive(caller.getUserId(), CREATE_ORDER_ENDPOINT, idempotencyKey)
                        .orElseThrow(() -> new ConflictException(
                                "Concurrent request conflict for Idempotency-Key. Please retry."));
                OrderResponse replayed = idempotencyService.verifyHashAndDeserialize(committed, requestHash);
                return new OrderCreationResult(replayed, true);
            }
        }

        Restaurant restaurant = restaurantRepository.findById(request.restaurantId())
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant not found"));
        if (!restaurant.isOpen()) {
            throw new ConflictException("Restaurant is currently closed and not accepting orders");
        }

        List<ValidatedLine> validatedLines = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;
        for (Map.Entry<UUID, Integer> entry : mergedQuantities.entrySet()) {
            UUID menuItemId = entry.getKey();
            int quantity = entry.getValue();

            MenuItem menuItem = menuItemRepository.findByIdAndRestaurantId(menuItemId, restaurant.getId())
                    .orElseThrow(() -> new BadRequestException(
                            "Menu item " + menuItemId + " does not belong to restaurant " + restaurant.getId()));
            if (!menuItem.isAvailable()) {
                throw new ConflictException("Menu item '" + menuItem.getName() + "' is currently unavailable");
            }

            BigDecimal unitPrice = menuItem.getPrice().setScale(2, RoundingMode.HALF_UP);
            totalAmount = totalAmount.add(unitPrice.multiply(BigDecimal.valueOf(quantity)));
            validatedLines.add(new ValidatedLine(menuItem, unitPrice, quantity));
        }

        Order order = orderRepository.save(new Order(
                caller.getUserId(),
                restaurant.getId(),
                normalizeOptionalText(request.deliveryAddress()),
                request.deliveryLat(),
                request.deliveryLng(),
                totalAmount.setScale(2, RoundingMode.HALF_UP)
        ));

        List<OrderItem> savedItems = new ArrayList<>();
        for (ValidatedLine line : validatedLines) {
            savedItems.add(orderItemRepository.save(new OrderItem(
                    order.getId(),
                    line.menuItem().getId(),
                    line.menuItem().getName(),
                    line.unitPrice(),
                    line.quantity()
            )));
        }

        OrderStatusHistory initialHistory = historyRepository.save(new OrderStatusHistory(
                order.getId(),
                null,
                OrderStatus.PLACED,
                caller.getUserId(),
                caller.getRole(),
                "Order placed"
        ));

        OrderResponse response = toOrderResponse(order, savedItems, List.of(initialHistory));
        if (idempotencyKey != null) {
            idempotencyService.complete(
                    caller.getUserId(),
                    CREATE_ORDER_ENDPOINT,
                    idempotencyKey,
                    HttpStatus.CREATED.value(),
                    response
            );
        }

        publishStatusChanged(order, null, OrderStatus.PLACED, caller, "Order placed");
        return new OrderCreationResult(response, false);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(UUID orderId, TomatoUserDetails caller) {
        Order order = findOrderOrThrow(orderId);
        assertCanViewOrder(order, caller);
        return loadFullOrderResponse(order);
    }

    @Transactional(readOnly = true)
    public List<OrderStatusHistoryResponse> getOrderHistory(UUID orderId, TomatoUserDetails caller) {
        Order order = findOrderOrThrow(orderId);
        assertCanViewOrder(order, caller);
        return historyRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).stream()
                .map(OrderStatusHistoryResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> listMyOrders(TomatoUserDetails caller) {
        List<Order> orders = switch (caller.getRole()) {
            case CUSTOMER -> orderRepository.findByCustomerIdOrderByCreatedAtDesc(caller.getUserId());
            case RESTAURANT -> {
                List<UUID> restaurantIds = restaurantRepository
                        .findByOwnerUserIdOrderByNameAsc(caller.getUserId()).stream()
                        .map(Restaurant::getId)
                        .toList();
                yield restaurantIds.isEmpty()
                        ? List.of()
                        : orderRepository.findByRestaurantIdInOrderByCreatedAtDesc(restaurantIds);
            }
            case RIDER -> riderRepository.findByUserId(caller.getUserId())
                    .map(rider -> orderRepository.findByAssignedRiderIdOrderByCreatedAtDesc(rider.getId()))
                    .orElse(List.of());
            case ADMIN -> orderRepository.findAllByOrderByCreatedAtDesc();
        };

        return orders.stream().map(this::loadFullOrderResponse).toList();
    }

    /**
     * {@code PLACED -> ACCEPTED} by owning {@code RESTAURANT} or {@code ADMIN}.
     * Requires {@code payment_status == SUCCEEDED} when payment gating is enabled (M6 integration).
     */
    @Transactional
    public OrderResponse acceptOrder(UUID orderId, TomatoUserDetails caller) {
        Order order = findOrderOrThrow(orderId);
        assertRestaurantOwnerOrAdmin(order, caller, "Only the owning restaurant or ADMIN can accept this order");
        OrderStateMachine.assertTransitionAllowed(order.getStatus(), OrderStatus.ACCEPTED);

        if (requirePaymentBeforeAccept && order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            throw new ConflictException(
                    "Order cannot be accepted before payment succeeds (current paymentStatus: "
                            + order.getPaymentStatus() + ")");
        }

        return applyTransition(order, OrderStatus.ACCEPTED, caller, "Order accepted by restaurant");
    }

    /**
     * {@code ACCEPTED -> READY} by owning {@code RESTAURANT} or {@code ADMIN}.
     * Publishes {@link OrderStatusChangedEvent} so M4 dispatch can listen later.
     */
    @Transactional
    public OrderResponse markReady(UUID orderId, TomatoUserDetails caller) {
        Order order = findOrderOrThrow(orderId);
        assertRestaurantOwnerOrAdmin(order, caller, "Only the owning restaurant or ADMIN can mark this order ready");
        OrderStateMachine.assertTransitionAllowed(order.getStatus(), OrderStatus.READY);

        return applyTransition(order, OrderStatus.READY, caller, "Food prepared and ready for pickup");
    }

    /**
     * {@code READY -> PICKED_UP} by assigned {@code RIDER} or {@code ADMIN}.
     */
    @Transactional
    public OrderResponse markPickedUp(UUID orderId, TomatoUserDetails caller) {
        Order order = findOrderOrThrow(orderId);
        assertAssignedRiderOrAdmin(order, caller, "Only the assigned rider or ADMIN can pick up this order");
        OrderStateMachine.assertTransitionAllowed(order.getStatus(), OrderStatus.PICKED_UP);

        return applyTransition(order, OrderStatus.PICKED_UP, caller, "Order picked up");
    }

    /**
     * {@code PICKED_UP -> DELIVERED} by assigned {@code RIDER} or {@code ADMIN}.
     * Locks {@code orders} then {@code riders} (canonical order) and releases one capacity slot.
     */
    @Transactional
    public OrderResponse markDelivered(UUID orderId, TomatoUserDetails caller) {
        Order order = findOrderForUpdateOrThrow(orderId);
        assertAssignedRiderOrAdmin(order, caller, "Only the assigned rider or ADMIN can deliver this order");
        OrderStateMachine.assertTransitionAllowed(order.getStatus(), OrderStatus.DELIVERED);

        releaseRiderCapacityIfAssigned(order.getAssignedRiderId());
        return applyTransition(order, OrderStatus.DELIVERED, caller, "Order delivered");
    }

    /**
     * Cancels an order following the approved cancellation policy:
     * <ul>
     *   <li>{@code PLACED -> CANCELLED}: owning {@code CUSTOMER}, owning {@code RESTAURANT}, or {@code ADMIN}.</li>
     *   <li>{@code ACCEPTED -> CANCELLED} / {@code READY -> CANCELLED}: owning {@code RESTAURANT} or {@code ADMIN}.</li>
     *   <li>{@code PICKED_UP}, {@code DELIVERED}, {@code CANCELLED}: always rejected with {@code 409 Conflict}.</li>
     * </ul>
     *
     * <p>Locks {@code orders} then {@code riders} (canonical order), releases any assigned rider's
     * capacity slot, and publishes {@link OrderStatusChangedEvent} so M4 cancels pending offers
     * inside the same transaction.
     */
    @Transactional
    public OrderResponse cancelOrder(UUID orderId, String rawReason, TomatoUserDetails caller) {
        Order order = findOrderForUpdateOrThrow(orderId);
        assertCanInitiateCancel(order, caller);
        OrderStateMachine.assertCanCancel(order.getStatus(), caller.getRole());

        OrderStatus fromStatus = order.getStatus();
        String reason = normalizeOptionalText(rawReason);
        String historyReason = reason == null ? "Order cancelled by " + caller.getRole() : reason;

        releaseRiderCapacityIfAssigned(order.getAssignedRiderId());
        order.applyCancellation(caller.getRole(), reason);
        Order saved = orderRepository.save(order);
        historyRepository.save(new OrderStatusHistory(
                saved.getId(),
                fromStatus,
                OrderStatus.CANCELLED,
                caller.getUserId(),
                caller.getRole(),
                historyReason
        ));

        publishStatusChanged(saved, fromStatus, OrderStatus.CANCELLED, caller, historyReason);
        return loadFullOrderResponse(saved);
    }

    private OrderResponse applyTransition(
            Order order, OrderStatus targetStatus, TomatoUserDetails caller, String reason) {
        OrderStatus fromStatus = order.getStatus();
        order.applyStatusTransition(targetStatus);
        Order saved = orderRepository.save(order);
        historyRepository.save(new OrderStatusHistory(
                saved.getId(),
                fromStatus,
                targetStatus,
                caller.getUserId(),
                caller.getRole(),
                reason
        ));

        publishStatusChanged(saved, fromStatus, targetStatus, caller, reason);
        return loadFullOrderResponse(saved);
    }

    private void publishStatusChanged(
            Order order,
            OrderStatus fromStatus,
            OrderStatus toStatus,
            TomatoUserDetails caller,
            String reason) {
        eventPublisher.publishEvent(new OrderStatusChangedEvent(
                order.getId(),
                order.getRestaurantId(),
                order.getCustomerId(),
                order.getAssignedRiderId(),
                fromStatus,
                toStatus,
                caller.getUserId(),
                caller.getRole(),
                reason,
                Instant.now()
        ));
    }

    private Map<UUID, Integer> mergeAndValidateQuantities(List<OrderItemRequest> items) {
        if (items == null || items.isEmpty()) {
            throw new BadRequestException("Order must contain at least one menu item");
        }
        Map<UUID, Integer> merged = new LinkedHashMap<>();
        for (OrderItemRequest item : items) {
            if (item.menuItemId() == null) {
                throw new BadRequestException("Menu item ID is required");
            }
            if (item.quantity() <= 0) {
                throw new BadRequestException("Quantity must be at least 1");
            }
            merged.merge(item.menuItemId(), item.quantity(), Math::addExact);
        }
        return merged;
    }

    private void assertCanViewOrder(Order order, TomatoUserDetails caller) {
        if (SecurityUtils.isAdmin(caller)) {
            return;
        }
        if (caller.getRole() == UserRole.CUSTOMER && order.getCustomerId().equals(caller.getUserId())) {
            return;
        }
        if (caller.getRole() == UserRole.RESTAURANT && isRestaurantOwner(order.getRestaurantId(), caller.getUserId())) {
            return;
        }
        if (caller.getRole() == UserRole.RIDER && isAssignedRider(order, caller.getUserId())) {
            return;
        }
        throw new ForbiddenException("You do not have permission to view this order");
    }

    private void assertCanInitiateCancel(Order order, TomatoUserDetails caller) {
        if (SecurityUtils.isAdmin(caller)) {
            return;
        }
        if (caller.getRole() == UserRole.CUSTOMER && order.getCustomerId().equals(caller.getUserId())) {
            return;
        }
        if (caller.getRole() == UserRole.RESTAURANT && isRestaurantOwner(order.getRestaurantId(), caller.getUserId())) {
            return;
        }
        throw new ForbiddenException("You do not have permission to cancel this order");
    }

    private void assertRestaurantOwnerOrAdmin(Order order, TomatoUserDetails caller, String message) {
        if (SecurityUtils.isAdmin(caller)) {
            return;
        }
        if (caller.getRole() == UserRole.RESTAURANT && isRestaurantOwner(order.getRestaurantId(), caller.getUserId())) {
            return;
        }
        throw new ForbiddenException(message);
    }

    private void assertAssignedRiderOrAdmin(Order order, TomatoUserDetails caller, String message) {
        if (SecurityUtils.isAdmin(caller)) {
            return;
        }
        if (caller.getRole() == UserRole.RIDER && isAssignedRider(order, caller.getUserId())) {
            return;
        }
        throw new ForbiddenException(message);
    }

    private boolean isRestaurantOwner(UUID restaurantId, UUID userId) {
        return restaurantRepository.findById(restaurantId)
                .map(restaurant -> restaurant.getOwnerUserId().equals(userId))
                .orElse(false);
    }

    private boolean isAssignedRider(Order order, UUID userId) {
        if (order.getAssignedRiderId() == null) {
            return false;
        }
        return riderRepository.findByUserId(userId)
                .map(Rider::getId)
                .map(riderId -> riderId.equals(order.getAssignedRiderId()))
                .orElse(false);
    }

    private Order findOrderOrThrow(UUID orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
    }

    private Order findOrderForUpdateOrThrow(UUID orderId) {
        return orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
    }

    private void releaseRiderCapacityIfAssigned(UUID assignedRiderId) {
        if (assignedRiderId == null) {
            return;
        }
        riderRepository.findByIdForUpdate(assignedRiderId).ifPresent(rider -> {
            rider.decrementActiveOrderCount();
            riderRepository.save(rider);
        });
    }

    private OrderResponse loadFullOrderResponse(Order order) {
        List<OrderItem> items = orderItemRepository.findByOrderIdOrderByItemNameSnapshotAsc(order.getId());
        List<OrderStatusHistory> history = historyRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
        return toOrderResponse(order, items, history);
    }

    private OrderResponse toOrderResponse(
            Order order,
            List<OrderItem> items,
            List<OrderStatusHistory> history) {
        List<OrderItemResponse> itemResponses = items.stream().map(OrderItemResponse::from).toList();
        List<OrderStatusHistoryResponse> historyResponses = history.stream()
                .map(OrderStatusHistoryResponse::from)
                .toList();
        return OrderResponse.from(order, itemResponses, historyResponses);
    }

    private String normalizeOptionalText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record ValidatedLine(MenuItem menuItem, BigDecimal unitPrice, int quantity) {
    }

    public record OrderCreationResult(OrderResponse response, boolean replayed) {
    }
}

