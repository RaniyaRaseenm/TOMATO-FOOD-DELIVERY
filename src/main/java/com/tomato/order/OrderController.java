package com.tomato.order;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.order.dto.CancelOrderRequest;
import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderResponse;
import com.tomato.order.dto.OrderStatusHistoryResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * REST endpoints for M2: order creation (with {@code Idempotency-Key}), lifecycle state transitions,
 * cancellation rules, order details, and audit history.
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final String IDEMPOTENCY_REPLAYED_HEADER = "Idempotency-Replayed";

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<OrderResponse> createOrder(
            @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        OrderService.OrderCreationResult result = orderService.createOrder(request, idempotencyKey, caller);

        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.CREATED);
        if (result.replayed()) {
            builder.header(IDEMPOTENCY_REPLAYED_HEADER, "true");
        }
        return builder.body(result.response());
    }

    @GetMapping("/my")
    public List<OrderResponse> listMyOrders() {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return orderService.listMyOrders(caller);
    }

    @GetMapping("/{id}")
    public OrderResponse getOrder(@PathVariable UUID id) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return orderService.getOrder(id, caller);
    }

    @GetMapping("/{id}/history")
    public List<OrderStatusHistoryResponse> getOrderHistory(@PathVariable UUID id) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return orderService.getOrderHistory(id, caller);
    }

    @PatchMapping("/{id}/accept")
    @PreAuthorize("hasAnyRole('RESTAURANT', 'ADMIN')")
    public OrderResponse acceptOrder(@PathVariable UUID id) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return orderService.acceptOrder(id, caller);
    }

    @PatchMapping("/{id}/ready")
    @PreAuthorize("hasAnyRole('RESTAURANT', 'ADMIN')")
    public OrderResponse markReady(@PathVariable UUID id) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return orderService.markReady(id, caller);
    }

    @PatchMapping("/{id}/pickup")
    @PreAuthorize("hasAnyRole('RIDER', 'ADMIN')")
    public OrderResponse markPickedUp(@PathVariable UUID id) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return orderService.markPickedUp(id, caller);
    }

    @PatchMapping("/{id}/deliver")
    @PreAuthorize("hasAnyRole('RIDER', 'ADMIN')")
    public OrderResponse markDelivered(@PathVariable UUID id) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return orderService.markDelivered(id, caller);
    }

    @PatchMapping("/{id}/cancel")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'RESTAURANT', 'ADMIN')")
    public OrderResponse cancelOrder(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) CancelOrderRequest request) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        String reason = request == null ? null : request.reason();
        return orderService.cancelOrder(id, reason, caller);
    }
}

