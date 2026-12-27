package com.tomato.payment;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.payment.dto.DemoPaymentResponse;
import com.tomato.payment.dto.DemoPaymentStatusResponse;
import com.tomato.payment.dto.PaymentResponse;
import com.tomato.payment.dto.PaymentWebhookResponse;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * REST endpoints for M6: Signed Payment Webhooks and payment status lookup.
 */
@RestController
public class PaymentController {

    public static final String HEADER_EVENT_ID = "X-Webhook-Event-Id";
    public static final String HEADER_TIMESTAMP = "X-Webhook-Timestamp";
    public static final String HEADER_SIGNATURE = "X-Webhook-Signature";

    private final PaymentWebhookService webhookService;
    private final PaymentService paymentService;
    private final DemoPaymentService demoPaymentService;

    public PaymentController(
            PaymentWebhookService webhookService,
            PaymentService paymentService,
            DemoPaymentService demoPaymentService) {
        this.webhookService = webhookService;
        this.paymentService = paymentService;
        this.demoPaymentService = demoPaymentService;
    }

    /**
     * Public provider callback authenticated exclusively via HMAC-SHA256 over the exact raw request bytes.
     */
    @PostMapping(value = "/api/payments/webhook", consumes = MediaType.APPLICATION_JSON_VALUE)
    public PaymentWebhookResponse handleWebhook(
            @RequestHeader(value = HEADER_EVENT_ID, required = false) String eventId,
            @RequestHeader(value = HEADER_TIMESTAMP, required = false) String timestamp,
            @RequestHeader(value = HEADER_SIGNATURE, required = false) String signature,
            @RequestBody(required = false) byte[] rawBody) {
        return webhookService.processWebhook(eventId, timestamp, signature, rawBody);
    }

    /**
     * Returns payment status and verified payment records for an order.
     * Restricted to the owning {@code CUSTOMER}, owning {@code RESTAURANT}, and {@code ADMIN}.
     */
    @GetMapping("/api/orders/{orderId}/payment")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'RESTAURANT', 'ADMIN')")
    public PaymentResponse getOrderPayment(@PathVariable UUID orderId) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return paymentService.getOrderPayment(orderId, caller);
    }

    /**
     * Returns whether opt-in demo payment simulation mode is enabled on the server.
     * Never exposes any secrets or credentials.
     */
    @GetMapping("/api/payments/demo-status")
    public DemoPaymentStatusResponse getDemoPaymentStatus() {
        return new DemoPaymentStatusResponse(demoPaymentService.isDemoPaymentsEnabled());
    }

    /**
     * Simulates a DEMO-only payment for the authenticated owning {@code CUSTOMER}'s order.
     * Strictly disabled unless {@code TOMATO_DEMO_PAYMENTS_ENABLED=true}.
     */
    @PostMapping("/api/orders/{orderId}/payment/demo")
    @PreAuthorize("hasRole('CUSTOMER')")
    public DemoPaymentResponse simulateDemoPayment(@PathVariable UUID orderId) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return demoPaymentService.simulateDemoPayment(orderId, caller);
    }
}

