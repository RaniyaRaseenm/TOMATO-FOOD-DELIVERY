package com.tomato.payment;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.payment.dto.PaymentResponse;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Ownership-protected read service for order payment status and payment records (M6).
 */
@Service
public class PaymentService {

    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final PaymentRepository paymentRepository;

    public PaymentService(
            OrderRepository orderRepository,
            RestaurantRepository restaurantRepository,
            PaymentRepository paymentRepository) {
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.paymentRepository = paymentRepository;
    }

    /**
     * Returns payment details for an order.
     * Restricted strictly to the owning {@code CUSTOMER}, owning {@code RESTAURANT}, and {@code ADMIN}.
     */
    @Transactional(readOnly = true)
    public PaymentResponse getOrderPayment(UUID orderId, TomatoUserDetails caller) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        assertAuthorizedToViewPayment(order, caller);

        List<PaymentResponse.PaymentRecordDto> records = paymentRepository
                .findByOrderIdOrderByCreatedAtDesc(orderId)
                .stream()
                .map(PaymentResponse.PaymentRecordDto::from)
                .toList();

        return new PaymentResponse(order.getId(), order.getPaymentStatus(), records);
    }

    private void assertAuthorizedToViewPayment(Order order, TomatoUserDetails caller) {
        if (SecurityUtils.isAdmin(caller)) {
            return;
        }
        if (caller.getRole() == UserRole.CUSTOMER && order.getCustomerId().equals(caller.getUserId())) {
            return;
        }
        if (caller.getRole() == UserRole.RESTAURANT) {
            Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
            if (restaurant != null && restaurant.getOwnerUserId().equals(caller.getUserId())) {
                return;
            }
        }
        throw new ForbiddenException("You do not have permission to view payment details for this order");
    }
}

