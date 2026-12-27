package com.tomato.payment;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.order.IdempotencyService;
import com.tomato.order.Order;
import com.tomato.order.OrderItemRepository;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderService;
import com.tomato.order.OrderStatus;
import com.tomato.order.OrderStatusHistoryRepository;
import com.tomato.order.PaymentStatus;
import com.tomato.payment.dto.DemoPaymentResponse;
import com.tomato.restaurant.MenuItemRepository;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.RiderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link DemoPaymentService} including disabled-mode protection, ownership checks,
 * eligibility validation, idempotency, and unlocking {@link OrderService#acceptOrder}.
 */
@ExtendWith(MockitoExtension.class)
class DemoPaymentServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-27T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Mock private OrderRepository orderRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private OrderStatusHistoryRepository historyRepository;
    @Mock private RestaurantRepository restaurantRepository;
    @Mock private MenuItemRepository menuItemRepository;
    @Mock private RiderRepository riderRepository;
    @Mock private IdempotencyService idempotencyService;
    @Mock private ApplicationEventPublisher eventPublisher;

    private Order sampleOrder(UUID orderId, UUID customerId, UUID restaurantId, BigDecimal total) {
        Order order = new Order(customerId, restaurantId, "12 MG Road", 12.97, 77.59, total);
        ReflectionTestUtils.setField(order, "id", orderId);
        return order;
    }

    private TomatoUserDetails principal(UUID userId, UserRole role) {
        return new TomatoUserDetails(userId, role.name().toLowerCase() + "@tomato.local", "User", role);
    }

    @Test
    void rejectsWhenDemoModeDisabled() {
        DemoPaymentService service = new DemoPaymentService(orderRepository, paymentRepository, false, FIXED_CLOCK);
        UUID orderId = UUID.randomUUID();
        TomatoUserDetails customer = principal(UUID.randomUUID(), UserRole.CUSTOMER);

        assertThat(service.isDemoPaymentsEnabled()).isFalse();
        assertThatThrownBy(() -> service.simulateDemoPayment(orderId, customer))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("disabled");

        verify(orderRepository, never()).findByIdForUpdate(any());
        verify(paymentRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsCustomerAttemptingToPayAnotherCustomersOrder() {
        DemoPaymentService service = new DemoPaymentService(orderRepository, paymentRepository, true, FIXED_CLOCK);
        UUID orderId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        Order order = sampleOrder(orderId, ownerId, UUID.randomUUID(), new BigDecimal("250.00"));

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.simulateDemoPayment(orderId, principal(otherId, UserRole.CUSTOMER)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("own orders");

        verify(paymentRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsNonCustomerRoles() {
        DemoPaymentService service = new DemoPaymentService(orderRepository, paymentRepository, true, FIXED_CLOCK);
        UUID orderId = UUID.randomUUID();

        assertThatThrownBy(() -> service.simulateDemoPayment(orderId, principal(UUID.randomUUID(), UserRole.RIDER)))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.simulateDemoPayment(orderId, principal(UUID.randomUUID(), UserRole.RESTAURANT)))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void rejectsIneligibleStatusesAndNonDemoAlreadyPaidOrder() {
        DemoPaymentService service = new DemoPaymentService(orderRepository, paymentRepository, true, FIXED_CLOCK);
        UUID customerId = UUID.randomUUID();
        TomatoUserDetails customer = principal(customerId, UserRole.CUSTOMER);

        // Cancelled order
        UUID cancelledId = UUID.randomUUID();
        Order cancelled = sampleOrder(cancelledId, customerId, UUID.randomUUID(), new BigDecimal("100.00"));
        ReflectionTestUtils.setField(cancelled, "status", OrderStatus.CANCELLED);
        when(orderRepository.findByIdForUpdate(cancelledId)).thenReturn(Optional.of(cancelled));
        assertThatThrownBy(() -> service.simulateDemoPayment(cancelledId, customer))
                .isInstanceOf(ConflictException.class);

        // FAILED payment status
        UUID failedId = UUID.randomUUID();
        Order failed = sampleOrder(failedId, customerId, UUID.randomUUID(), new BigDecimal("100.00"));
        failed.applyPaymentStatus(PaymentStatus.FAILED);
        when(orderRepository.findByIdForUpdate(failedId)).thenReturn(Optional.of(failed));
        assertThatThrownBy(() -> service.simulateDemoPayment(failedId, customer))
                .isInstanceOf(ConflictException.class);

        // Already paid via real webhook (not demo_pay_<orderId>)
        UUID realPaidId = UUID.randomUUID();
        Order realPaid = sampleOrder(realPaidId, customerId, UUID.randomUUID(), new BigDecimal("100.00"));
        realPaid.applyPaymentStatus(PaymentStatus.SUCCEEDED);
        when(orderRepository.findByIdForUpdate(realPaidId)).thenReturn(Optional.of(realPaid));
        when(paymentRepository.findByProviderPaymentId("demo_pay_" + realPaidId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.simulateDemoPayment(realPaidId, customer))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("non-demo");
    }

    @Test
    void recordsDemoPaymentUsingServerSideOrderDataAndUnlocksRestaurantAccept() {
        DemoPaymentService service = new DemoPaymentService(orderRepository, paymentRepository, true, FIXED_CLOCK);
        UUID orderId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        BigDecimal total = new BigDecimal("549.50");
        Order order = sampleOrder(orderId, customerId, restaurantId, total);

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(paymentRepository.existsByOrderIdAndStatus(orderId, PaymentStatus.SUCCEEDED)).thenReturn(false);
        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        DemoPaymentResponse response = service.simulateDemoPayment(orderId, principal(customerId, UserRole.CUSTOMER));

        assertThat(response.demoPayment()).isTrue();
        assertThat(response.duplicate()).isFalse();
        assertThat(response.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(response.amount()).isEqualByComparingTo(total);
        assertThat(response.currency()).isEqualTo("INR");
        assertThat(response.providerPaymentId()).isEqualTo("demo_pay_" + orderId);
        assertThat(response.message()).contains("DEMO").contains("No real money");

        ArgumentCaptor<Payment> savedCaptor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).saveAndFlush(savedCaptor.capture());
        assertThat(savedCaptor.getValue().getProviderPaymentId()).startsWith(DemoPaymentService.DEMO_PAYMENT_ID_PREFIX);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);

        // Verify restaurant acceptance succeeds after demo payment with payment-before-accept enabled
        Restaurant restaurant = new Restaurant(ownerId, "ABC", "12 MG Road", 12.97, 77.59, true);
        ReflectionTestUtils.setField(restaurant, "id", restaurantId);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(restaurant));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(historyRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(orderItemRepository.findByOrderIdOrderByItemNameSnapshotAsc(orderId)).thenReturn(List.of());
        when(historyRepository.findByOrderIdOrderByCreatedAtAsc(orderId)).thenReturn(List.of());

        OrderService orderService = new OrderService(
                orderRepository, orderItemRepository, historyRepository, restaurantRepository,
                menuItemRepository, riderRepository, idempotencyService, eventPublisher, true);

        var accepted = orderService.acceptOrder(orderId, principal(ownerId, UserRole.RESTAURANT));
        assertThat(accepted.status()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(accepted.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @Test
    void repeatedDemoPaymentIsSafeAndIdempotent() {
        DemoPaymentService service = new DemoPaymentService(orderRepository, paymentRepository, true, FIXED_CLOCK);
        UUID orderId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        BigDecimal total = new BigDecimal("299.00");
        Order order = sampleOrder(orderId, customerId, UUID.randomUUID(), total);
        order.applyPaymentStatus(PaymentStatus.SUCCEEDED);

        Payment existing = new Payment(orderId, "demo_pay_" + orderId, total, "INR", PaymentStatus.SUCCEEDED, NOW);
        UUID existingId = UUID.randomUUID();
        ReflectionTestUtils.setField(existing, "id", existingId);

        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(paymentRepository.findByProviderPaymentId("demo_pay_" + orderId)).thenReturn(Optional.of(existing));

        DemoPaymentResponse response = service.simulateDemoPayment(orderId, principal(customerId, UserRole.CUSTOMER));

        assertThat(response.demoPayment()).isTrue();
        assertThat(response.duplicate()).isTrue();
        assertThat(response.paymentId()).isEqualTo(existingId);
        assertThat(response.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        verify(paymentRepository, never()).saveAndFlush(any());
        verify(orderRepository, never()).save(any());
    }
}
