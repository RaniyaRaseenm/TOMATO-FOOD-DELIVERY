package com.tomato.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.common.exception.BadRequestException;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.PaymentStatus;
import com.tomato.payment.dto.PaymentWebhookPayload;
import com.tomato.payment.dto.PaymentWebhookResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Processes verified, replay-protected, idempotent payment webhooks (M6).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Forged or expired requests fail with {@code 401} BEFORE JSON parsing and NEVER enter
 *       {@code webhook_events} (preventing event-ID poisoning attacks).</li>
 *   <li>Duplicate already-processed {@code event_id} values return HTTP {@code 200 OK} without
 *       reprocessing (idempotent acknowledgment via PostgreSQL {@code UNIQUE (event_id)}).</li>
 *   <li>Orders are locked with {@code PESSIMISTIC_WRITE} before payment writes so competing
 *       webhooks serialize cleanly, complemented by {@code UNIQUE (provider_payment_id)} and
 *       {@code V4}'s partial unique index {@code ux_payments_one_succeeded_per_order}.</li>
 *   <li>{@code SUCCEEDED} (and {@code REFUNDED}) payment status is never downgraded by late
 *       {@code FAILED} or {@code PENDING} events.</li>
 * </ul>
 */
@Service
public class PaymentWebhookService {

    public static final String EXPECTED_CURRENCY = "INR";
    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookService.class);
    private static final Set<String> SUPPORTED_EVENT_TYPES = Set.of(
            "payment.succeeded", "payment.failed", "payment.pending"
    );

    private final WebhookSignatureVerifier signatureVerifier;
    private final WebhookEventRepository webhookEventRepository;
    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public PaymentWebhookService(
            WebhookSignatureVerifier signatureVerifier,
            WebhookEventRepository webhookEventRepository,
            PaymentRepository paymentRepository,
            OrderRepository orderRepository,
            ObjectMapper objectMapper) {
        this(signatureVerifier, webhookEventRepository, paymentRepository,
                orderRepository, objectMapper, Clock.systemUTC());
    }

    PaymentWebhookService(
            WebhookSignatureVerifier signatureVerifier,
            WebhookEventRepository webhookEventRepository,
            PaymentRepository paymentRepository,
            OrderRepository orderRepository,
            ObjectMapper objectMapper,
            Clock clock) {
        this.signatureVerifier = signatureVerifier;
        this.webhookEventRepository = webhookEventRepository;
        this.paymentRepository = paymentRepository;
        this.orderRepository = orderRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Verifies HMAC signature and replay window over raw bytes, validates payload fields, and
     * applies the payment event atomically and idempotently.
     */
    @Transactional
    public PaymentWebhookResponse processWebhook(
            String eventIdHeader,
            String timestampHeader,
            String signatureHeader,
            byte[] rawBody) {
        // 1. Authenticate & check replay window strictly BEFORE parsing JSON or touching the DB
        Instant payloadTimestamp = signatureVerifier.verify(
                eventIdHeader, timestampHeader, signatureHeader, rawBody);

        // 2. Parse & validate payload fields
        PaymentWebhookPayload payload = parsePayload(rawBody);
        validatePayload(eventIdHeader, payload);

        String eventId = eventIdHeader.trim();
        String eventType = payload.eventType().trim().toLowerCase();
        String providerPaymentId = payload.providerPaymentId().trim();
        String currency = payload.currency().trim().toUpperCase();
        UUID orderId = payload.orderId();
        Instant now = clock.instant();

        // 3. Atomically claim verified event_id; duplicates return 200 OK without reprocessing
        int claimed = webhookEventRepository.tryClaimVerifiedEvent(
                UUID.randomUUID(),
                eventId,
                eventType,
                payloadTimestamp,
                WebhookEventStatus.PROCESSED.name(),
                now);
        if (claimed == 0) {
            log.info("Duplicate verified payment webhook ignored (eventId={})", eventId);
            PaymentStatus currentStatus = orderRepository.findById(orderId)
                    .map(Order::getPaymentStatus)
                    .orElse(payload.status());
            return new PaymentWebhookResponse(
                    eventId,
                    orderId,
                    providerPaymentId,
                    currentStatus,
                    true,
                    "Duplicate webhook event already processed");
        }

        // 4. Lock order row (canonical lock for competing payment events on the same order)
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        // 5. Verify exact monetary amount using compareTo (ignores BigDecimal scale differences)
        if (payload.amount().compareTo(order.getTotalAmount()) != 0) {
            log.warn("Payment webhook amount mismatch for order {} (eventId={}): expected={}, received={}",
                    orderId, eventId, order.getTotalAmount(), payload.amount());
            throw new BadRequestException("Webhook payment amount does not match order total");
        }

        // 6. Check existing provider_payment_id (prevents duplicate payment records across different event IDs)
        Optional<Payment> existingPayment = paymentRepository.findByProviderPaymentId(providerPaymentId);
        if (existingPayment.isPresent()) {
            Payment existing = existingPayment.get();
            if (!existing.getOrderId().equals(orderId)) {
                throw new ConflictException("providerPaymentId is already associated with a different order");
            }
            log.info("Duplicate providerPaymentId ignored (eventId={}, providerPaymentId={})",
                    eventId, providerPaymentId);
            return new PaymentWebhookResponse(
                    eventId,
                    orderId,
                    providerPaymentId,
                    order.getPaymentStatus(),
                    true,
                    "Payment already recorded");
        }

        // 7. Apply status safely — never downgrade SUCCEEDED/REFUNDED and allow at most one SUCCEEDED per order
        PaymentStatus incoming = payload.status();
        PaymentStatus current = order.getPaymentStatus();

        if (incoming == PaymentStatus.SUCCEEDED) {
            if (current == PaymentStatus.SUCCEEDED
                    || current == PaymentStatus.REFUNDED
                    || paymentRepository.existsByOrderIdAndStatus(orderId, PaymentStatus.SUCCEEDED)) {
                log.info("Order {} already has a SUCCEEDED payment; ignoring competing event {}",
                        orderId, eventId);
                return new PaymentWebhookResponse(
                        eventId,
                        orderId,
                        providerPaymentId,
                        current,
                        true,
                        "Order already has a succeeded payment");
            }

            paymentRepository.saveAndFlush(new Payment(
                    orderId, providerPaymentId, payload.amount(), currency, PaymentStatus.SUCCEEDED, now));
            order.applyPaymentStatus(PaymentStatus.SUCCEEDED);
            orderRepository.save(order);
            log.info("Payment SUCCEEDED recorded for order {} (eventId={}, providerPaymentId={})",
                    orderId, eventId, providerPaymentId);
            return new PaymentWebhookResponse(
                    eventId,
                    orderId,
                    providerPaymentId,
                    PaymentStatus.SUCCEEDED,
                    false,
                    "Payment succeeded and recorded");
        }

        if (incoming == PaymentStatus.FAILED) {
            if (current == PaymentStatus.SUCCEEDED || current == PaymentStatus.REFUNDED) {
                log.info("Ignoring late FAILED webhook for already-paid order {} (eventId={})", orderId, eventId);
                return new PaymentWebhookResponse(
                        eventId,
                        orderId,
                        providerPaymentId,
                        current,
                        false,
                        "Ignored late FAILED event; order payment already succeeded");
            }
            paymentRepository.saveAndFlush(new Payment(
                    orderId, providerPaymentId, payload.amount(), currency, PaymentStatus.FAILED, null));
            order.applyPaymentStatus(PaymentStatus.FAILED);
            orderRepository.save(order);
            log.info("Payment FAILED recorded for order {} (eventId={}, providerPaymentId={})",
                    orderId, eventId, providerPaymentId);
            return new PaymentWebhookResponse(
                    eventId,
                    orderId,
                    providerPaymentId,
                    PaymentStatus.FAILED,
                    false,
                    "Payment failure recorded");
        }

        // incoming == PaymentStatus.PENDING
        if (current != PaymentStatus.PENDING) {
            log.info("Ignoring late PENDING webhook for order {} (currentStatus={}, eventId={})",
                    orderId, current, eventId);
            return new PaymentWebhookResponse(
                    eventId,
                    orderId,
                    providerPaymentId,
                    current,
                    false,
                    "Ignored late PENDING event; order payment status unchanged");
        }
        paymentRepository.saveAndFlush(new Payment(
                orderId, providerPaymentId, payload.amount(), currency, PaymentStatus.PENDING, null));
        log.info("Payment PENDING recorded for order {} (eventId={}, providerPaymentId={})",
                orderId, eventId, providerPaymentId);
        return new PaymentWebhookResponse(
                eventId,
                orderId,
                providerPaymentId,
                PaymentStatus.PENDING,
                false,
                "Pending payment recorded");
    }

    private PaymentWebhookPayload parsePayload(byte[] rawBody) {
        try {
            PaymentWebhookPayload payload = objectMapper.readValue(rawBody, PaymentWebhookPayload.class);
            if (payload == null) {
                throw new BadRequestException("Webhook payload cannot be null");
            }
            return payload;
        } catch (IOException ex) {
            throw new BadRequestException("Malformed webhook JSON payload");
        }
    }

    private void validatePayload(String eventIdHeader, PaymentWebhookPayload payload) {
        if (payload.eventId() != null && !payload.eventId().isBlank()
                && !payload.eventId().trim().equals(eventIdHeader.trim())) {
            throw new BadRequestException("eventId in payload does not match X-Webhook-Event-Id header");
        }
        if (payload.eventType() == null || payload.eventType().isBlank()) {
            throw new BadRequestException("eventType is required");
        }
        String normalizedType = payload.eventType().trim().toLowerCase();
        if (!SUPPORTED_EVENT_TYPES.contains(normalizedType)) {
            throw new BadRequestException("Unsupported webhook eventType: " + payload.eventType());
        }
        if (payload.status() == null) {
            throw new BadRequestException("status is required");
        }
        PaymentStatus expectedStatus = switch (normalizedType) {
            case "payment.succeeded" -> PaymentStatus.SUCCEEDED;
            case "payment.failed" -> PaymentStatus.FAILED;
            case "payment.pending" -> PaymentStatus.PENDING;
            default -> throw new BadRequestException("Unsupported webhook eventType");
        };
        if (payload.status() != expectedStatus) {
            throw new BadRequestException("status does not match eventType");
        }
        if (payload.providerPaymentId() == null || payload.providerPaymentId().isBlank()
                || payload.providerPaymentId().trim().length() > 255) {
            throw new BadRequestException("providerPaymentId is required and must be at most 255 characters");
        }
        if (payload.orderId() == null) {
            throw new BadRequestException("orderId is required");
        }
        if (payload.amount() == null || payload.amount().compareTo(BigDecimal.ZERO) < 0) {
            throw new BadRequestException("amount must be non-null and non-negative");
        }
        if (payload.currency() == null || !EXPECTED_CURRENCY.equalsIgnoreCase(payload.currency().trim())) {
            throw new BadRequestException("Unsupported currency; expected " + EXPECTED_CURRENCY);
        }
    }
}

