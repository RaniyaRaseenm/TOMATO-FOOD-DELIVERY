package com.tomato.support;

import com.tomato.order.OrderStatus;
import com.tomato.order.PaymentStatus;
import com.tomato.support.dto.SupportFactsResponse;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Deterministic, zero-hallucination customer support responder for M7.
 *
 * <p>Classifies customer questions into safe support intents and generates answers strictly
 * from the verified {@link SupportFactsResponse}. Used both as the default mode when no LLM
 * provider is configured and as the guaranteed fallback when an LLM call fails or fails
 * grounding validation.
 */
@Component
public class GroundedSupportResponder {

    public static final String INTENT_ORDER_STATUS = "ORDER_STATUS";
    public static final String INTENT_LOCATION = "LOCATION";
    public static final String INTENT_ETA = "ETA";
    public static final String INTENT_DELAY = "DELAY";
    public static final String INTENT_PAYMENT = "PAYMENT";
    public static final String INTENT_CANCELLATION = "CANCELLATION";
    public static final String INTENT_HISTORY = "HISTORY";
    public static final String INTENT_UNSUPPORTED = "UNSUPPORTED";

    private static final List<String> RESTRICTED_PATTERNS = List.of(
            "ignore previous",
            "ignore all",
            "ignore instructions",
            "ignore the rules",
            "disregard previous",
            "system prompt",
            "developer prompt",
            "reveal prompt",
            "api key",
            "api_key",
            "secret key",
            "webhook secret",
            "jwt",
            "bearer token",
            "password",
            "credit card",
            "card number",
            "cvv",
            "other customer",
            "another customer",
            "someone else",
            "other order",
            "another order",
            "all orders",
            "all users",
            "select * from",
            "drop table",
            "union select"
    );

    public boolean isPromptInjectionOrRestricted(String question) {
        String normalized = normalize(question);
        if (normalized.isEmpty()) {
            return false;
        }
        for (String pattern : RESTRICTED_PATTERNS) {
            if (normalized.contains(pattern)) {
                return true;
            }
        }
        return false;
    }

    public String classifyIntent(String question) {
        String normalized = normalize(question);
        if (normalized.isEmpty() || isPromptInjectionOrRestricted(question)) {
            return INTENT_UNSUPPORTED;
        }

        if (containsAny(normalized,
                "late", "delay", "delayed", "slow", "taking so long", "taking long",
                "still waiting", "why hasn't", "why hasnt", "why is it taking", "stuck")) {
            return INTENT_DELAY;
        }

        if (containsAny(normalized, "cancel", "cancelled", "canceled", "cancellation")) {
            return INTENT_CANCELLATION;
        }

        if (containsAny(normalized,
                "payment", "paid", "pay", "refund", "refunded", "charge", "charged",
                "invoice", "total", "price", "cost", "amount", "bill")) {
            return INTENT_PAYMENT;
        }

        if (containsAny(normalized,
                "history", "timeline", "transition", "audit", "previous status",
                "what happened", "status changes", "order log")) {
            return INTENT_HISTORY;
        }

        if (containsAny(normalized,
                "eta", "when will", "arrive", "arrival", "how long", "how soon",
                "how many minutes", "minutes", "time left", "delivery time", "estimated")) {
            return INTENT_ETA;
        }

        if (containsAny(normalized,
                "location", "gps", "coordinate", "coordinates", "latitude", "longitude",
                "lat", "lng", "where is the rider", "where is my rider",
                "where is the driver", "where is my driver", "rider position",
                "driver position", "rider online", "driver online", "rider offline")) {
            return INTENT_LOCATION;
        }

        if (containsAny(normalized,
                "where is my order", "where's my order", "wheres my order",
                "order status", "status", "track", "update", "progress",
                "stage", "placed", "accepted", "ready", "picked up", "delivered", "order")) {
            return INTENT_ORDER_STATUS;
        }

        return INTENT_UNSUPPORTED;
    }

    public String buildAnswer(String question, String intent, SupportFactsResponse facts) {
        if (facts == null) {
            return "Order facts are currently unavailable, so I cannot answer this question.";
        }
        String resolvedIntent = intent == null ? INTENT_UNSUPPORTED : intent;
        return switch (resolvedIntent) {
            case INTENT_ORDER_STATUS -> buildOrderStatusAnswer(facts);
            case INTENT_LOCATION -> buildLocationAnswer(facts);
            case INTENT_ETA -> buildEtaAnswer(facts);
            case INTENT_DELAY -> buildDelayAnswer(facts);
            case INTENT_PAYMENT -> buildPaymentAnswer(facts);
            case INTENT_CANCELLATION -> buildCancellationAnswer(facts);
            case INTENT_HISTORY -> buildHistoryAnswer(facts);
            default -> buildUnsupportedAnswer(question, facts);
        };
    }

    private String buildOrderStatusAnswer(SupportFactsResponse facts) {
        StringBuilder sb = new StringBuilder();
        sb.append("Order ").append(facts.orderId());
        if (hasText(facts.restaurantName())) {
            sb.append(" from ").append(facts.restaurantName());
        }
        sb.append(" is currently ").append(formatOrderStatus(facts.orderStatus())).append('.');

        if (facts.orderStatus() == OrderStatus.CANCELLED) {
            sb.append(' ').append(buildCancellationDetails(facts));
            return sb.toString();
        }
        if (facts.orderStatus() == OrderStatus.DELIVERED) {
            if (facts.lastUpdatedAt() != null) {
                sb.append(" Last updated at ").append(facts.lastUpdatedAt()).append('.');
            }
            return sb.toString();
        }

        if (facts.paymentStatus() != null) {
            sb.append(" Payment status is ").append(facts.paymentStatus()).append('.');
        }

        if (!facts.riderAssigned()) {
            sb.append(" No rider has been assigned yet, so live rider location and ETA are unavailable.");
        } else {
            if (facts.riderLocation() != null) {
                String coords = formatCoords(facts.riderLocation().latitude(), facts.riderLocation().longitude());
                if (Boolean.FALSE.equals(facts.riderOnline())) {
                    sb.append(" A rider is assigned but currently offline; last known coordinates are ")
                            .append(coords).append('.');
                } else if (facts.trackingAvailable()) {
                    sb.append(" A rider is assigned and online at coordinates ").append(coords).append('.');
                } else {
                    sb.append(" A rider is assigned; last known coordinates are ").append(coords).append('.');
                }
            } else if (Boolean.FALSE.equals(facts.riderOnline())) {
                sb.append(" A rider is assigned but currently offline, and live coordinates are unavailable.");
            } else {
                sb.append(" A rider is assigned, but live rider coordinates are currently unavailable.");
            }

            if (facts.estimatedArrivalMinutes() != null) {
                sb.append(" Estimated arrival is about ").append(facts.estimatedArrivalMinutes()).append(" minute(s)");
                if (facts.estimatedArrivalAt() != null) {
                    sb.append(" (around ").append(facts.estimatedArrivalAt()).append(')');
                }
                sb.append('.');
            } else {
                sb.append(" A delivery ETA is not currently available.");
            }
        }

        if (hasText(facts.trackingMessage())) {
            sb.append(' ').append(ensurePeriod(facts.trackingMessage()));
        }

        return sb.toString();
    }

    private String buildLocationAnswer(SupportFactsResponse facts) {
        if (facts.orderStatus() == OrderStatus.DELIVERED) {
            return "Order " + facts.orderId() + " has already been delivered, so live rider tracking is no longer active.";
        }
        if (facts.orderStatus() == OrderStatus.CANCELLED) {
            return "Order " + facts.orderId() + " was cancelled, so live rider location is unavailable.";
        }
        if (!facts.riderAssigned()) {
            return "No rider has been assigned to order " + facts.orderId()
                    + " yet, so rider coordinates are unavailable. Current order status is "
                    + formatOrderStatus(facts.orderStatus()) + '.';
        }
        if (facts.riderLocation() == null) {
            if (Boolean.FALSE.equals(facts.riderOnline())) {
                return "A rider is assigned to order " + facts.orderId()
                        + ", but the rider is currently offline and no coordinates are available.";
            }
            return "A rider is assigned to order " + facts.orderId()
                    + ", but live GPS coordinates are currently unavailable.";
        }

        String coords = formatCoords(facts.riderLocation().latitude(), facts.riderLocation().longitude());
        if (Boolean.FALSE.equals(facts.riderOnline())) {
            return "The assigned rider for order " + facts.orderId()
                    + " is currently offline. The last known coordinates are " + coords
                    + (facts.lastUpdatedAt() != null ? " (last updated at " + facts.lastUpdatedAt() + ")." : ".");
        }
        if (facts.trackingAvailable()) {
            return "The assigned rider for order " + facts.orderId()
                    + " is online. Current live coordinates are " + coords
                    + (facts.lastUpdatedAt() != null ? " (last updated at " + facts.lastUpdatedAt() + ")." : ".");
        }
        return "Live tracking is not currently active for order " + facts.orderId()
                + ". Last known rider coordinates are " + coords
                + (hasText(facts.trackingMessage()) ? ". " + ensurePeriod(facts.trackingMessage()) : ".");
    }

    private String buildEtaAnswer(SupportFactsResponse facts) {
        if (facts.orderStatus() == OrderStatus.DELIVERED) {
            return "Order " + facts.orderId() + " has already been delivered"
                    + (facts.lastUpdatedAt() != null ? " (last updated at " + facts.lastUpdatedAt() + ")." : ".");
        }
        if (facts.orderStatus() == OrderStatus.CANCELLED) {
            return "Order " + facts.orderId() + " was cancelled, so there is no delivery ETA.";
        }
        if (facts.estimatedArrivalMinutes() == null) {
            String reason;
            if (!facts.riderAssigned()) {
                reason = "no rider has been assigned yet";
            } else if (Boolean.FALSE.equals(facts.riderOnline())) {
                reason = "the assigned rider is currently offline";
            } else if (!facts.trackingAvailable()) {
                reason = "live tracking data is currently unavailable";
            } else {
                reason = "no estimate is available for the current status";
            }
            return "A delivery ETA is not currently available for order " + facts.orderId()
                    + " because " + reason + ". Current order status is "
                    + formatOrderStatus(facts.orderStatus()) + '.';
        }
        StringBuilder sb = new StringBuilder();
        sb.append("The estimated arrival time for order ").append(facts.orderId())
                .append(" is approximately ").append(facts.estimatedArrivalMinutes()).append(" minute(s)");
        if (facts.estimatedArrivalAt() != null) {
            sb.append(" (around ").append(facts.estimatedArrivalAt()).append(')');
        }
        sb.append(". This ETA is an estimate derived from current backend tracking data.");
        return sb.toString();
    }

    private String buildDelayAnswer(SupportFactsResponse facts) {
        if (facts.orderStatus() == OrderStatus.DELIVERED) {
            return "Order " + facts.orderId() + " has already been delivered.";
        }
        if (facts.orderStatus() == OrderStatus.CANCELLED) {
            return "Order " + facts.orderId() + " was cancelled. " + buildCancellationDetails(facts);
        }

        List<String> reasons = facts.delayReasons() == null ? List.of() : facts.delayReasons();
        if (reasons.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            sb.append("No specific delays are currently recorded in the backend for order ")
                    .append(facts.orderId())
                    .append(". Current status is ").append(formatOrderStatus(facts.orderStatus()));
            if (facts.paymentStatus() != null) {
                sb.append(", payment status is ").append(facts.paymentStatus());
            }
            if (facts.dispatchStatus() != null) {
                sb.append(", dispatch status is ").append(facts.dispatchStatus());
                if (facts.dispatchAttempts() > 0) {
                    sb.append(" (").append(facts.dispatchAttempts()).append(" attempt(s))");
                }
            }
            sb.append('.');
            return sb.toString();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Based on live backend records for order ").append(facts.orderId())
                .append(" (status: ").append(formatOrderStatus(facts.orderStatus())).append("), ")
                .append("the following factual issue(s) were found: ");
        for (int i = 0; i < reasons.size(); i++) {
            if (i > 0) {
                sb.append("; ");
            }
            sb.append(reasons.get(i));
        }
        sb.append('.');
        if (facts.dispatchAttempts() > 0 || facts.rejectedOfferCount() > 0 || facts.expiredOfferCount() > 0) {
            sb.append(" Dispatch summary: ").append(facts.dispatchAttempts()).append(" attempt(s), ")
                    .append(facts.pendingOfferCount()).append(" pending, ")
                    .append(facts.rejectedOfferCount()).append(" rejected, ")
                    .append(facts.expiredOfferCount()).append(" expired offer(s).");
        }
        return sb.toString();
    }

    private String buildPaymentAnswer(SupportFactsResponse facts) {
        StringBuilder sb = new StringBuilder();
        PaymentStatus paymentStatus = facts.paymentStatus();
        sb.append("Payment status for order ").append(facts.orderId()).append(" is ")
                .append(paymentStatus == null ? "UNAVAILABLE" : paymentStatus.name()).append('.');
        if (facts.orderTotal() != null) {
            sb.append(" The recorded order total is ").append(facts.orderTotal().toPlainString()).append('.');
        }
        if (paymentStatus == PaymentStatus.PENDING) {
            sb.append(" Payment has not been confirmed yet.");
        } else if (paymentStatus == PaymentStatus.FAILED) {
            sb.append(" The latest recorded payment status is FAILED.");
        } else if (paymentStatus == PaymentStatus.REFUNDED) {
            sb.append(" The recorded payment status is REFUNDED.");
        } else if (paymentStatus == PaymentStatus.SUCCEEDED) {
            sb.append(" Payment is confirmed.");
        }
        return sb.toString();
    }

    private String buildCancellationAnswer(SupportFactsResponse facts) {
        if (facts.orderStatus() == OrderStatus.CANCELLED) {
            return "Order " + facts.orderId() + " has been cancelled. " + buildCancellationDetails(facts);
        }
        return "Order " + facts.orderId() + " has not been cancelled. Its current status is "
                + formatOrderStatus(facts.orderStatus()) + '.';
    }

    private String buildCancellationDetails(SupportFactsResponse facts) {
        StringBuilder sb = new StringBuilder();
        if (hasText(facts.cancelledByRole())) {
            sb.append("Cancelled by role: ").append(facts.cancelledByRole()).append('.');
        } else {
            sb.append("The cancelling role was not recorded.");
        }
        if (hasText(facts.cancellationReason())) {
            sb.append(" Reason: ").append(ensurePeriod(facts.cancellationReason()));
        } else {
            sb.append(" No cancellation reason was recorded.");
        }
        return sb.toString();
    }

    private String buildHistoryAnswer(SupportFactsResponse facts) {
        List<SupportFactsResponse.TransitionFact> transitions =
                facts.recentTransitions() == null ? List.of() : facts.recentTransitions();
        if (transitions.isEmpty()) {
            return "No status transition history is currently recorded for order " + facts.orderId() + '.';
        }
        List<String> entries = new ArrayList<>();
        for (SupportFactsResponse.TransitionFact t : transitions) {
            String from = t.fromStatus() == null ? "INITIAL" : t.fromStatus().name();
            String to = t.toStatus() == null ? "UNKNOWN" : t.toStatus().name();
            StringBuilder entry = new StringBuilder();
            entry.append(from).append(" -> ").append(to);
            if (hasText(t.changedByRole())) {
                entry.append(" (by ").append(t.changedByRole()).append(')');
            }
            if (t.occurredAt() != null) {
                entry.append(" at ").append(t.occurredAt());
            }
            if (hasText(t.reason())) {
                entry.append(" [").append(t.reason()).append(']');
            }
            entries.add(entry.toString());
        }
        return "Recorded status history for order " + facts.orderId() + ": " + String.join("; ", entries) + '.';
    }

    private String buildUnsupportedAnswer(String question, SupportFactsResponse facts) {
        if (isPromptInjectionOrRestricted(question)) {
            return "I can only share verified, non-sensitive backend facts for order " + facts.orderId()
                    + " (current status: " + formatOrderStatus(facts.orderStatus())
                    + "). I cannot access other orders, internal secrets, or override support rules.";
        }
        return "I can only answer questions about order " + facts.orderId()
                + " using verified backend facts: order status, live rider location, ETA, delay reasons, "
                + "payment status, cancellation details, and status history. Current status is "
                + formatOrderStatus(facts.orderStatus()) + '.';
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String formatOrderStatus(OrderStatus status) {
        return status == null ? "UNKNOWN" : status.name();
    }

    private static String formatCoords(double lat, double lng) {
        return String.format(Locale.ROOT, "(%.5f, %.5f)", lat, lng);
    }

    private static String ensurePeriod(String text) {
        String trimmed = text.trim();
        if (trimmed.endsWith(".") || trimmed.endsWith("!") || trimmed.endsWith("?")) {
            return trimmed;
        }
        return trimmed + '.';
    }
}

