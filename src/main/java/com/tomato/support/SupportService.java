package com.tomato.support;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.dispatch.DispatchJob;
import com.tomato.dispatch.DispatchJobRepository;
import com.tomato.dispatch.DispatchJobStatus;
import com.tomato.dispatch.DispatchOffer;
import com.tomato.dispatch.DispatchOfferRepository;
import com.tomato.dispatch.DispatchOfferStatus;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.order.OrderStatusHistory;
import com.tomato.order.OrderStatusHistoryRepository;
import com.tomato.order.PaymentStatus;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.support.dto.SupportAskRequest;
import com.tomato.support.dto.SupportAskResponse;
import com.tomato.support.dto.SupportFactsResponse;
import com.tomato.tracking.TrackingService;
import com.tomato.tracking.dto.RiderLocationDto;
import com.tomato.tracking.dto.TrackingSnapshotResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Orchestrates M7 AI Customer Support with strict server-side grounding.
 *
 * <p>Always verifies order existence and caller ownership BEFORE loading restaurant, history,
 * dispatch, or live tracking data. Never queries other orders, never leaks internal user IDs
 * or secrets, and always falls back to {@link GroundedSupportResponder} when tracking/Redis or
 * the optional LLM provider is unavailable or returns invalid output.
 */
@Service
public class SupportService {

    private static final Logger log = LoggerFactory.getLogger(SupportService.class);

    static final int PLACED_DELAY_THRESHOLD_MINUTES = 10;
    static final int ACCEPTED_DELAY_THRESHOLD_MINUTES = 20;
    private static final int MAX_RECENT_TRANSITIONS = 20;
    private static final int MAX_LAST_ERROR_LENGTH = 120;
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final RestaurantRepository restaurantRepository;
    private final DispatchJobRepository dispatchJobRepository;
    private final DispatchOfferRepository dispatchOfferRepository;
    private final TrackingService trackingService;
    private final GroundedSupportResponder groundedResponder;
    private final SupportLlmClient llmClient;
    private final Clock clock;

    @Autowired
    public SupportService(
            OrderRepository orderRepository,
            OrderStatusHistoryRepository historyRepository,
            RestaurantRepository restaurantRepository,
            DispatchJobRepository dispatchJobRepository,
            DispatchOfferRepository dispatchOfferRepository,
            TrackingService trackingService,
            GroundedSupportResponder groundedResponder,
            SupportLlmClient llmClient) {
        this(orderRepository, historyRepository, restaurantRepository, dispatchJobRepository,
                dispatchOfferRepository, trackingService, groundedResponder, llmClient,
                Clock.systemUTC());
    }

    SupportService(
            OrderRepository orderRepository,
            OrderStatusHistoryRepository historyRepository,
            RestaurantRepository restaurantRepository,
            DispatchJobRepository dispatchJobRepository,
            DispatchOfferRepository dispatchOfferRepository,
            TrackingService trackingService,
            GroundedSupportResponder groundedResponder,
            SupportLlmClient llmClient,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.historyRepository = historyRepository;
        this.restaurantRepository = restaurantRepository;
        this.dispatchJobRepository = dispatchJobRepository;
        this.dispatchOfferRepository = dispatchOfferRepository;
        this.trackingService = trackingService;
        this.groundedResponder = groundedResponder;
        this.llmClient = llmClient;
        this.clock = clock;
    }

    /**
     * Answers a customer support question strictly from verified single-order backend facts.
     */
    @Transactional(readOnly = true)
    public SupportAskResponse ask(SupportAskRequest request, TomatoUserDetails caller) {
        // Step 1: Verify existence & ownership BEFORE touching any other repository or Redis
        Order order = orderRepository.findById(request.orderId())
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
        assertAuthorizedForSupport(order, caller);

        // Step 2: Gather privacy-safe facts for THIS order only
        SupportFactsResponse facts = buildFacts(order);

        // Step 3: Classify intent deterministically
        String intent = groundedResponder.classifyIntent(request.question());

        // Step 4: Only invoke optional LLM for safe, supported intents when enabled
        boolean restricted = groundedResponder.isPromptInjectionOrRestricted(request.question());
        if (!restricted
                && !GroundedSupportResponder.INTENT_UNSUPPORTED.equals(intent)
                && llmClient.isEnabled()) {
            Optional<String> llmAnswer = llmClient.generateGroundedAnswer(request.question(), intent, facts);
            if (llmAnswer.isPresent()) {
                return new SupportAskResponse(
                        llmAnswer.get(),
                        true,
                        SupportAskResponse.MODE_LLM,
                        intent,
                        facts
                );
            }
        }

        // Step 5: Deterministic grounded fallback (guaranteed zero hallucination)
        String fallbackAnswer = groundedResponder.buildAnswer(request.question(), intent, facts);
        return new SupportAskResponse(
                fallbackAnswer,
                true,
                SupportAskResponse.MODE_FALLBACK,
                intent,
                facts
        );
    }

    private SupportFactsResponse buildFacts(Order order) {
        Instant now = clock.instant();

        Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        String restaurantName = restaurant == null ? null : restaurant.getName();

        boolean riderAssigned = order.getAssignedRiderId() != null;
        RiderLocationDto riderLocation = null;
        Boolean riderOnline = null;
        boolean trackingAvailable = false;
        Integer estimatedArrivalMinutes = null;
        Instant estimatedArrivalAt = null;
        String trackingMessage;
        Instant trackingUpdatedAt = null;
        boolean trackingUnavailable = false;

        try {
            TrackingSnapshotResponse snapshot = trackingService.buildSnapshot(order, restaurant);
            riderAssigned = snapshot.riderAssigned();
            riderLocation = snapshot.riderLocation();
            riderOnline = snapshot.riderOnline();
            trackingAvailable = snapshot.trackingAvailable();
            estimatedArrivalMinutes = snapshot.estimatedArrivalMinutes();
            estimatedArrivalAt = snapshot.estimatedArrivalAt();
            trackingMessage = snapshot.message();
            trackingUpdatedAt = snapshot.lastUpdatedAt();
        } catch (RuntimeException ex) {
            trackingUnavailable = true;
            trackingMessage = "Live tracking is temporarily unavailable; showing stored order facts";
            log.warn("Tracking unavailable while assembling support facts for order {}: {}",
                    order.getId(), ex.getClass().getSimpleName());
        }

        DispatchJob dispatchJob = dispatchJobRepository.findByOrderId(order.getId()).orElse(null);
        DispatchJobStatus dispatchStatus = dispatchJob == null ? null : dispatchJob.getStatus();
        int dispatchAttempts = dispatchJob == null ? 0 : dispatchJob.getAttemptCount();

        List<DispatchOffer> offers = dispatchOfferRepository.findByOrderIdOrderByOfferedAtAsc(order.getId());
        int pendingOffers = 0;
        int rejectedOffers = 0;
        int expiredOffers = 0;
        if (offers != null) {
            for (DispatchOffer offer : offers) {
                if (offer.getStatus() == DispatchOfferStatus.PENDING) {
                    pendingOffers++;
                } else if (offer.getStatus() == DispatchOfferStatus.REJECTED) {
                    rejectedOffers++;
                } else if (offer.getStatus() == DispatchOfferStatus.EXPIRED) {
                    expiredOffers++;
                }
            }
        }

        List<OrderStatusHistory> historyRows = historyRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
        List<SupportFactsResponse.TransitionFact> recentTransitions = toRecentTransitionFacts(historyRows);

        List<String> delayReasons = computeDelayReasons(
                order,
                riderAssigned,
                riderOnline,
                trackingUnavailable,
                dispatchJob,
                pendingOffers,
                rejectedOffers,
                expiredOffers,
                historyRows,
                now
        );

        Instant lastUpdatedAt = latestInstant(
                trackingUpdatedAt,
                order.getUpdatedAt(),
                dispatchJob == null ? null : dispatchJob.getUpdatedAt(),
                order.getCreatedAt()
        );
        if (lastUpdatedAt == null) {
            lastUpdatedAt = now;
        }

        return new SupportFactsResponse(
                order.getId(),
                restaurantName,
                order.getStatus(),
                order.getPaymentStatus(),
                order.getTotalAmount(),
                order.getCreatedAt(),
                riderAssigned,
                riderLocation,
                riderOnline,
                trackingAvailable,
                estimatedArrivalMinutes,
                estimatedArrivalAt,
                trackingMessage,
                dispatchStatus,
                dispatchAttempts,
                pendingOffers,
                rejectedOffers,
                expiredOffers,
                order.getCancellationReason(),
                order.getCancelledByRole(),
                List.copyOf(delayReasons),
                List.copyOf(recentTransitions),
                lastUpdatedAt
        );
    }

    private List<SupportFactsResponse.TransitionFact> toRecentTransitionFacts(
            List<OrderStatusHistory> historyRows) {
        if (historyRows == null || historyRows.isEmpty()) {
            return List.of();
        }
        int start = Math.max(0, historyRows.size() - MAX_RECENT_TRANSITIONS);
        List<SupportFactsResponse.TransitionFact> result = new ArrayList<>(historyRows.size() - start);
        for (int i = start; i < historyRows.size(); i++) {
            OrderStatusHistory row = historyRows.get(i);
            // Intentionally omit changedByUserId to preserve privacy
            result.add(new SupportFactsResponse.TransitionFact(
                    row.getFromStatus(),
                    row.getToStatus(),
                    row.getChangedByRole(),
                    row.getReason(),
                    row.getCreatedAt()
            ));
        }
        return result;
    }

    private List<String> computeDelayReasons(
            Order order,
            boolean riderAssigned,
            Boolean riderOnline,
            boolean trackingUnavailable,
            DispatchJob dispatchJob,
            int pendingOffers,
            int rejectedOffers,
            int expiredOffers,
            List<OrderStatusHistory> historyRows,
            Instant now) {
        OrderStatus status = order.getStatus();
        if (status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED) {
            return List.of();
        }

        List<String> reasons = new ArrayList<>();

        if (order.getPaymentStatus() == PaymentStatus.PENDING && status == OrderStatus.PLACED) {
            reasons.add("Payment is still PENDING");
        } else if (order.getPaymentStatus() == PaymentStatus.FAILED) {
            reasons.add("Payment status is FAILED");
        }

        if (status == OrderStatus.PLACED) {
            Instant placedAt = findTransitionTimestamp(historyRows, OrderStatus.PLACED)
                    .orElse(order.getCreatedAt());
            long minutesWaiting = minutesBetween(placedAt, now);
            if (minutesWaiting >= PLACED_DELAY_THRESHOLD_MINUTES) {
                reasons.add("Restaurant has not yet accepted the order (placed "
                        + minutesWaiting + " minutes ago)");
            }
        } else if (status == OrderStatus.ACCEPTED) {
            Instant acceptedAt = findTransitionTimestamp(historyRows, OrderStatus.ACCEPTED)
                    .orElse(order.getUpdatedAt());
            long minutesPreparing = minutesBetween(acceptedAt, now);
            if (minutesPreparing >= ACCEPTED_DELAY_THRESHOLD_MINUTES) {
                reasons.add("Restaurant has not yet marked the order READY (accepted "
                        + minutesPreparing + " minutes ago)");
            }
        }

        if (status == OrderStatus.READY && !riderAssigned) {
            reasons.add("Order is READY and waiting for rider assignment");
        }

        if (rejectedOffers > 0) {
            reasons.add(rejectedOffers + " dispatch offer(s) were rejected by riders");
        }
        if (expiredOffers > 0) {
            reasons.add(expiredOffers + " dispatch offer(s) expired before a rider responded");
        }
        if (pendingOffers > 0 && !riderAssigned) {
            reasons.add(pendingOffers + " dispatch offer(s) are currently awaiting a rider response");
        }

        if (dispatchJob != null) {
            if (dispatchJob.getStatus() == DispatchJobStatus.WAITING_FOR_RIDER) {
                String sanitized = sanitizeError(dispatchJob.getLastError());
                if (sanitized != null) {
                    reasons.add("Dispatch is retrying to find an available rider (" + sanitized + ")");
                } else {
                    reasons.add("Dispatch is retrying to find an available rider");
                }
            } else if (dispatchJob.getStatus() == DispatchJobStatus.FAILED) {
                reasons.add("Automatic dispatch status is FAILED");
            }
        }

        if (riderAssigned && Boolean.FALSE.equals(riderOnline)) {
            reasons.add("Assigned rider is currently offline");
        }

        if (trackingUnavailable) {
            reasons.add("Live tracking is temporarily unavailable");
        }

        return reasons;
    }

    private static Optional<Instant> findTransitionTimestamp(
            List<OrderStatusHistory> historyRows, OrderStatus targetStatus) {
        if (historyRows == null) {
            return Optional.empty();
        }
        Instant found = null;
        for (OrderStatusHistory row : historyRows) {
            if (row.getToStatus() == targetStatus && row.getCreatedAt() != null) {
                found = row.getCreatedAt();
            }
        }
        return Optional.ofNullable(found);
    }

    private static long minutesBetween(Instant start, Instant end) {
        if (start == null || end == null || !end.isAfter(start)) {
            return 0;
        }
        return Duration.between(start, end).toMinutes();
    }

    private static Instant latestInstant(Instant... candidates) {
        Instant latest = null;
        for (Instant candidate : candidates) {
            if (candidate != null && (latest == null || candidate.isAfter(latest))) {
                latest = candidate;
            }
        }
        return latest;
    }

    private static String sanitizeError(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String withoutUuids = UUID_PATTERN.matcher(raw.trim()).replaceAll("[redacted]");
        if (withoutUuids.length() > MAX_LAST_ERROR_LENGTH) {
            return withoutUuids.substring(0, MAX_LAST_ERROR_LENGTH);
        }
        return withoutUuids;
    }

    private void assertAuthorizedForSupport(Order order, TomatoUserDetails caller) {
        if (SecurityUtils.isAdmin(caller)) {
            return;
        }
        if (caller.getRole() == UserRole.CUSTOMER && order.getCustomerId().equals(caller.getUserId())) {
            return;
        }
        throw new ForbiddenException("You do not have permission to ask support about this order");
    }
}

