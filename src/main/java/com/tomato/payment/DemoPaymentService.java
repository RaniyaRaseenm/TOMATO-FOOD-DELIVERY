package com.tomato.payment;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.order.PaymentStatus;
import com.tomato.payment.dto.DemoPaymentResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Opt-in, explicitly simulated DEMO payment service for controlled demonstrations.
 *
 * <p>Disabled by default ({@code TOMATO_DEMO_PAYMENTS_ENABLED=false}). Never weakens or bypasses
 * {@link WebhookSignatureVerifier}, never exposes {@code PAYMENT_WEBHOOK_SECRET}, enforces strict
 * customer ownership and pessimistic row locking, derives amount and currency exclusively from the
 * persisted {@link Order}, and clearly marks every simulated payment with prefix {@code demo_pay_}.
 */
@Service
public class DemoPaymentService {

    public static final String DEMO_PAYMENT_ID_PREFIX = "demo_pay_";
    private static final Logger log = LoggerFactory.getLogger(DemoPaymentService.class);

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final boolean demoPaymentsEnabled;
    private final Clock clock;

    @Autowired
    public DemoPaymentService(
            OrderRepository orderRepository,
            PaymentRepository paymentRepository,
            @Value("${tomato.payment.demo-enabled:false}") boolean demoPaymentsEnabled) {
        this(orderRepository, paymentRepository, demoPaymentsEnabled, Clock.systemUTC());
    }

    DemoPaymentService(
            OrderRepository orderRepository,
            PaymentRepository paymentRepository,
            boolean demoPaymentsEnabled,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.demoPaymentsEnabled = demoPaymentsEnabled;
        this.clock = clock;
    }

    public boolean isDemoPaymentsEnabled() {
        return demoPaymentsEnabled;
    }

    /**
     * Simulates a successful DEMO payment for the authenticated owning customer's eligible order.
     * Safe and idempotent on repeated calls for the same already-simulated order.
     */
    @Transactional
    public DemoPaymentResponse simulateDemoPayment(UUID orderId, TomatoUserDetails caller) {
        if (!demoPaymentsEnabled) {
            throw new ForbiddenException("Demo payment mode is disabled");
        }
        if (caller == null || caller.getRole() != UserRole.CUSTOMER) {
            throw new ForbiddenException("Only CUSTOMER accounts can simulate demo payments");
        }

        // Canonical lock on the order row prevents concurrent duplicate demo/webhook races
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        if (!order.getCustomerId().equals(caller.getUserId())) {
            throw new ForbiddenException("You can only simulate payment for your own orders");
        }

        String demoProviderPaymentId = DEMO_PAYMENT_ID_PREFIX + order.getId();

        // Idempotent handling when this order already has a recorded DEMO payment
        if (order.getPaymentStatus() == PaymentStatus.SUCCEEDED) {
            Optional<Payment> existingDemo = paymentRepository.findByProviderPaymentId(demoProviderPaymentId);
            if (existingDemo.isPresent()) {
                Payment payment = existingDemo.get();
                return new DemoPaymentResponse(
                        order.getId(),
                        payment.getId(),
                        payment.getProviderPaymentId(),
                        payment.getAmount(),
                        payment.getCurrency(),
                        order.getPaymentStatus(),
                        true,
                        true,
                        "DEMO payment already recorded. No real money was charged."
                );
            }
            throw new ConflictException("Order already has a non-demo payment recorded");
        }

        if (order.getStatus() != OrderStatus.PLACED) {
            throw new ConflictException(
                    "Demo payment is only allowed for orders in PLACED status (current: "
                            + order.getStatus() + ")");
        }

        if (order.getPaymentStatus() != PaymentStatus.PENDING) {
            throw new ConflictException(
                    "Demo payment is only allowed when paymentStatus is PENDING (current: "
                            + order.getPaymentStatus() + ")");
        }

        if (paymentRepository.existsByOrderIdAndStatus(order.getId(), PaymentStatus.SUCCEEDED)) {
            throw new ConflictException("Order already has a succeeded payment record");
        }

        Instant now = clock.instant();
        Payment saved = paymentRepository.saveAndFlush(new Payment(
                order.getId(),
                demoProviderPaymentId,
                order.getTotalAmount(),
                PaymentWebhookService.EXPECTED_CURRENCY,
                PaymentStatus.SUCCEEDED,
                now
        ));

        order.applyPaymentStatus(PaymentStatus.SUCCEEDED);
        orderRepository.save(order);

        log.info("DEMO payment simulated for order {} (providerPaymentId={}, amount={} {}, demoOnly=true)",
                order.getId(), demoProviderPaymentId, saved.getAmount(), saved.getCurrency());

        return new DemoPaymentResponse(
                order.getId(),
                saved.getId(),
                saved.getProviderPaymentId(),
                saved.getAmount(),
                saved.getCurrency(),
                PaymentStatus.SUCCEEDED,
                true,
                false,
                "DEMO payment simulated successfully. No real money was charged."
        );
    }
}
