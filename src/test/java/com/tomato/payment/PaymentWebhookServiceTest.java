package com.tomato.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.BadRequestException;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.common.exception.UnauthorizedException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.PaymentStatus;
import com.tomato.payment.dto.PaymentResponse;
import com.tomato.payment.dto.PaymentWebhookResponse;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link PaymentWebhookService} and {@link PaymentService}.
 */
@ExtendWith(MockitoExtension.class)
class PaymentWebhookServiceTest {

    private static final String SECRET = "m6-unit-test-webhook-secret-key-32bytes!";
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final String TS = String.valueOf(NOW.getEpochSecond());

    @Mock private WebhookEventRepository webhookEventRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private RestaurantRepository restaurantRepository;

    private WebhookSignatureVerifier verifier;
    private PaymentWebhookService webhookService;
    private PaymentService paymentService;

    private UUID orderId, customerId, restaurantId, ownerId;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        verifier = new WebhookSignatureVerifier(SECRET, 300, clock);
        webhookService = new PaymentWebhookService(
                verifier, webhookEventRepository, paymentRepository, orderRepository, new ObjectMapper(), clock);
        paymentService = new PaymentService(orderRepository, restaurantRepository, paymentRepository);

        orderId = UUID.randomUUID();
        customerId = UUID.randomUUID();
        restaurantId = UUID.randomUUID();
        ownerId = UUID.randomUUID();
    }

    private Order sampleOrder(BigDecimal total, PaymentStatus status) {
        Order o = new Order(customerId, restaurantId, "MG Rd", 12.97, 77.59, total);
        ReflectionTestUtils.setField(o, "id", orderId);
        ReflectionTestUtils.setField(o, "paymentStatus", status);
        return o;
    }

    private byte[] jsonBody(String eventId, String eventType, String payId, UUID oid, String amount, String currency, String status) {
        return """
                {"eventId":"%s","eventType":"%s","providerPaymentId":"%s","orderId":"%s","amount":%s,"currency":"%s","status":"%s"}
                """.formatted(eventId, eventType, payId, oid, amount, currency, status)
                .trim()
                .getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void succeededWebhookRecordsPaymentAndUpdatesOrderStatusIncludingScaleDifference() {
        Order order = sampleOrder(new BigDecimal("658.00"), PaymentStatus.PENDING);
        byte[] body = jsonBody("evt_ok", "payment.succeeded", "pay_1", orderId, "658.0", "INR", "SUCCEEDED");
        String sig = verifier.sign(TS, body);

        when(webhookEventRepository.tryClaimVerifiedEvent(any(), eq("evt_ok"), eq("payment.succeeded"),
                any(), eq("PROCESSED"), eq(NOW))).thenReturn(1);
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(paymentRepository.findByProviderPaymentId("pay_1")).thenReturn(Optional.empty());
        when(paymentRepository.existsByOrderIdAndStatus(orderId, PaymentStatus.SUCCEEDED)).thenReturn(false);

        PaymentWebhookResponse resp = webhookService.processWebhook("evt_ok", TS, sig, body);

        assertThat(resp.duplicate()).isFalse();
        assertThat(resp.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);

        ArgumentCaptor<Payment> payCaptor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).saveAndFlush(payCaptor.capture());
        assertThat(payCaptor.getValue().getProviderPaymentId()).isEqualTo("pay_1");
        assertThat(payCaptor.getValue().getPaidAt()).isEqualTo(NOW);
        verify(orderRepository).save(order);
    }

    @Test
    void forgedWebhookFailsWith401WithoutTouchingWebhookEventsOrPayments() {
        byte[] body = jsonBody("evt_real", "payment.succeeded", "pay_1", orderId, "658.00", "INR", "SUCCEEDED");

        assertThatThrownBy(() -> webhookService.processWebhook("evt_real", TS, "0".repeat(64), body))
                .isInstanceOf(UnauthorizedException.class);

        verifyNoInteractions(webhookEventRepository, paymentRepository, orderRepository);
    }

    @Test
    void duplicateEventIdReturns200WithoutReprocessing() {
        Order order = sampleOrder(new BigDecimal("658.00"), PaymentStatus.SUCCEEDED);
        byte[] body = jsonBody("evt_dup", "payment.succeeded", "pay_1", orderId, "658.00", "INR", "SUCCEEDED");
        String sig = verifier.sign(TS, body);

        when(webhookEventRepository.tryClaimVerifiedEvent(any(), eq("evt_dup"), eq("payment.succeeded"),
                any(), eq("PROCESSED"), eq(NOW))).thenReturn(0);
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

        PaymentWebhookResponse resp = webhookService.processWebhook("evt_dup", TS, sig, body);
        assertThat(resp.duplicate()).isTrue();
        assertThat(resp.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        verify(paymentRepository, never()).saveAndFlush(any());
        verify(orderRepository, never()).save(any());
    }

    @Test
    void neverDowngradesSucceededPaymentOnLateFailedOrPendingEvent() {
        Order paidOrder = sampleOrder(new BigDecimal("658.00"), PaymentStatus.SUCCEEDED);
        byte[] failedBody = jsonBody("evt_late_fail", "payment.failed", "pay_2", orderId, "658.00", "INR", "FAILED");
        String failSig = verifier.sign(TS, failedBody);

        when(webhookEventRepository.tryClaimVerifiedEvent(any(), eq("evt_late_fail"), eq("payment.failed"),
                any(), eq("PROCESSED"), eq(NOW))).thenReturn(1);
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(paidOrder));
        when(paymentRepository.findByProviderPaymentId("pay_2")).thenReturn(Optional.empty());

        PaymentWebhookResponse resp = webhookService.processWebhook("evt_late_fail", TS, failSig, failedBody);
        assertThat(resp.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(paidOrder.getPaymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        verify(paymentRepository, never()).saveAndFlush(any());
        verify(orderRepository, never()).save(any());
    }

    @Test
    void rejectsAmountMismatchCurrencyMismatchHeaderMismatchAndConflictingPaymentId() {
        Order order = sampleOrder(new BigDecimal("658.00"), PaymentStatus.PENDING);

        // Header vs body eventId mismatch
        byte[] mismatchId = jsonBody("evt_other", "payment.succeeded", "pay_1", orderId, "658.00", "INR", "SUCCEEDED");
        assertThatThrownBy(() -> webhookService.processWebhook("evt_hdr", TS, verifier.sign(TS, mismatchId), mismatchId))
                .isInstanceOf(BadRequestException.class);

        // Unsupported currency
        byte[] usd = jsonBody("evt_usd", "payment.succeeded", "pay_1", orderId, "658.00", "USD", "SUCCEEDED");
        assertThatThrownBy(() -> webhookService.processWebhook("evt_usd", TS, verifier.sign(TS, usd), usd))
                .isInstanceOf(BadRequestException.class);

        // eventType vs status mismatch
        byte[] mismatchStatus = jsonBody("evt_ms", "payment.succeeded", "pay_1", orderId, "658.00", "INR", "FAILED");
        assertThatThrownBy(() -> webhookService.processWebhook("evt_ms", TS, verifier.sign(TS, mismatchStatus), mismatchStatus))
                .isInstanceOf(BadRequestException.class);

        // Amount mismatch
        byte[] wrongAmt = jsonBody("evt_amt", "payment.succeeded", "pay_1", orderId, "1.00", "INR", "SUCCEEDED");
        when(webhookEventRepository.tryClaimVerifiedEvent(any(), eq("evt_amt"), any(), any(), any(), any())).thenReturn(1);
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        assertThatThrownBy(() -> webhookService.processWebhook("evt_amt", TS, verifier.sign(TS, wrongAmt), wrongAmt))
                .isInstanceOf(BadRequestException.class);

        // Conflicting providerPaymentId on different order
        byte[] conflict = jsonBody("evt_conf", "payment.succeeded", "pay_taken", orderId, "658.00", "INR", "SUCCEEDED");
        when(webhookEventRepository.tryClaimVerifiedEvent(any(), eq("evt_conf"), any(), any(), any(), any())).thenReturn(1);
        when(paymentRepository.findByProviderPaymentId("pay_taken"))
                .thenReturn(Optional.of(new Payment(UUID.randomUUID(), "pay_taken",
                        new BigDecimal("658.00"), "INR", PaymentStatus.SUCCEEDED, NOW)));
        assertThatThrownBy(() -> webhookService.processWebhook("evt_conf", TS, verifier.sign(TS, conflict), conflict))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void enforcesOwnershipOnPaymentReadEndpoint() {
        Order order = sampleOrder(new BigDecimal("658.00"), PaymentStatus.SUCCEEDED);
        Restaurant rest = new Restaurant(ownerId, "Kitchen", "MG Rd", 12.97, 77.59, true);
        Payment pay = new Payment(orderId, "pay_1", new BigDecimal("658.00"), "INR", PaymentStatus.SUCCEEDED, NOW);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(restaurantRepository.findById(restaurantId)).thenReturn(Optional.of(rest));
        when(paymentRepository.findByOrderIdOrderByCreatedAtDesc(orderId)).thenReturn(List.of(pay));

        TomatoUserDetails cust = new TomatoUserDetails(customerId, "c@t.local", "C", UserRole.CUSTOMER);
        TomatoUserDetails otherCust = new TomatoUserDetails(UUID.randomUUID(), "c2@t.local", "C2", UserRole.CUSTOMER);
        TomatoUserDetails owner = new TomatoUserDetails(ownerId, "o@t.local", "O", UserRole.RESTAURANT);
        TomatoUserDetails otherOwner = new TomatoUserDetails(UUID.randomUUID(), "o2@t.local", "O2", UserRole.RESTAURANT);
        TomatoUserDetails rider = new TomatoUserDetails(UUID.randomUUID(), "r@t.local", "R", UserRole.RIDER);
        TomatoUserDetails admin = new TomatoUserDetails(UUID.randomUUID(), "a@t.local", "A", UserRole.ADMIN);

        PaymentResponse r1 = paymentService.getOrderPayment(orderId, cust);
        assertThat(r1.payments()).hasSize(1);
        assertThat(paymentService.getOrderPayment(orderId, owner).orderPaymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(paymentService.getOrderPayment(orderId, admin).orderId()).isEqualTo(orderId);

        assertThatThrownBy(() -> paymentService.getOrderPayment(orderId, otherCust)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> paymentService.getOrderPayment(orderId, otherOwner)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> paymentService.getOrderPayment(orderId, rider)).isInstanceOf(ForbiddenException.class);

        when(orderRepository.findById(orderId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> paymentService.getOrderPayment(orderId, admin)).isInstanceOf(ResourceNotFoundException.class);
    }
}

