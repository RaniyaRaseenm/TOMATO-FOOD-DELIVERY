package com.tomato.dispatch;

import com.tomato.common.exception.ServiceUnavailableException;
import com.tomato.config.TomatoProperties;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.order.PaymentStatus;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderAvailabilityStatus;
import com.tomato.rider.RiderLocationRedisRepository;
import com.tomato.rider.RiderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Core M4 dispatch engine that finds the nearest eligible rider using Redis GEO + PostgreSQL
 * authority checks and creates a single durable 30-second {@link DispatchOffer} per order.
 */
@Service
public class DispatchEngine {

    static final Set<DispatchOfferStatus> PERMANENT_EXCLUDED_STATUSES = EnumSet.of(
            DispatchOfferStatus.PENDING,
            DispatchOfferStatus.ACCEPTED,
            DispatchOfferStatus.REJECTED
    );

    private static final long DEFAULT_EXPIRED_OFFER_COOLDOWN_SECONDS = 120L;
    private static final int DEFAULT_MAX_EXPIRED_OFFERS_PER_RIDER = 3;

    private static final Logger log = LoggerFactory.getLogger(DispatchEngine.class);

    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final RiderLocationRedisRepository riderLocationRedisRepository;
    private final DispatchOfferRepository offerRepository;
    private final DispatchJobRepository jobRepository;
    private final boolean requirePaymentBeforeAccept;
    private final long offerTimeoutSeconds;
    private final long offlineThresholdSeconds;
    private final double initialRadiusKm;
    private final double radiusStepKm;
    private final double maxRadiusKm;
    private final int geoCandidateLimit;
    private final long retryBackoffSeconds;
    private final long maxRetryBackoffSeconds;
    private final long expiredOfferCooldownSeconds;
    private final int maxExpiredOffersPerRider;
    private final Clock clock;

    @Autowired
    public DispatchEngine(
            OrderRepository orderRepository,
            RestaurantRepository restaurantRepository,
            RiderRepository riderRepository,
            RiderLocationRedisRepository riderLocationRedisRepository,
            DispatchOfferRepository offerRepository,
            DispatchJobRepository jobRepository,
            TomatoProperties properties,
            @Value("${tomato.order.require-payment-before-accept:true}") boolean requirePaymentBeforeAccept,
            @Value("${tomato.dispatch.initial-radius-km:5.0}") double initialRadiusKm,
            @Value("${tomato.dispatch.radius-step-km:5.0}") double radiusStepKm,
            @Value("${tomato.dispatch.max-radius-km:20.0}") double maxRadiusKm,
            @Value("${tomato.dispatch.geo-candidate-limit:50}") int geoCandidateLimit,
            @Value("${tomato.dispatch.retry-backoff-seconds:10}") long retryBackoffSeconds,
            @Value("${tomato.dispatch.max-retry-backoff-seconds:60}") long maxRetryBackoffSeconds,
            @Value("${tomato.dispatch.expired-offer-cooldown-seconds:120}") long expiredOfferCooldownSeconds,
            @Value("${tomato.dispatch.max-expired-offers-per-rider:3}") int maxExpiredOffersPerRider) {
        this(orderRepository, restaurantRepository, riderRepository, riderLocationRedisRepository,
                offerRepository, jobRepository, requirePaymentBeforeAccept,
                properties.dispatch().offerTimeoutSeconds(),
                properties.rider().offlineThresholdSeconds(),
                initialRadiusKm, radiusStepKm, maxRadiusKm, geoCandidateLimit,
                retryBackoffSeconds, maxRetryBackoffSeconds,
                expiredOfferCooldownSeconds, maxExpiredOffersPerRider, Clock.systemUTC());
    }

    DispatchEngine(
            OrderRepository orderRepository,
            RestaurantRepository restaurantRepository,
            RiderRepository riderRepository,
            RiderLocationRedisRepository riderLocationRedisRepository,
            DispatchOfferRepository offerRepository,
            DispatchJobRepository jobRepository,
            boolean requirePaymentBeforeAccept,
            long offerTimeoutSeconds,
            long offlineThresholdSeconds,
            double initialRadiusKm,
            double radiusStepKm,
            double maxRadiusKm,
            int geoCandidateLimit,
            long retryBackoffSeconds,
            long maxRetryBackoffSeconds,
            Clock clock) {
        this(orderRepository, restaurantRepository, riderRepository, riderLocationRedisRepository,
                offerRepository, jobRepository, requirePaymentBeforeAccept,
                offerTimeoutSeconds, offlineThresholdSeconds,
                initialRadiusKm, radiusStepKm, maxRadiusKm, geoCandidateLimit,
                retryBackoffSeconds, maxRetryBackoffSeconds,
                DEFAULT_EXPIRED_OFFER_COOLDOWN_SECONDS, DEFAULT_MAX_EXPIRED_OFFERS_PER_RIDER, clock);
    }

    DispatchEngine(
            OrderRepository orderRepository,
            RestaurantRepository restaurantRepository,
            RiderRepository riderRepository,
            RiderLocationRedisRepository riderLocationRedisRepository,
            DispatchOfferRepository offerRepository,
            DispatchJobRepository jobRepository,
            boolean requirePaymentBeforeAccept,
            long offerTimeoutSeconds,
            long offlineThresholdSeconds,
            double initialRadiusKm,
            double radiusStepKm,
            double maxRadiusKm,
            int geoCandidateLimit,
            long retryBackoffSeconds,
            long maxRetryBackoffSeconds,
            long expiredOfferCooldownSeconds,
            int maxExpiredOffersPerRider,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.riderRepository = riderRepository;
        this.riderLocationRedisRepository = riderLocationRedisRepository;
        this.offerRepository = offerRepository;
        this.jobRepository = jobRepository;
        this.requirePaymentBeforeAccept = requirePaymentBeforeAccept;
        this.offerTimeoutSeconds = offerTimeoutSeconds;
        this.offlineThresholdSeconds = offlineThresholdSeconds;
        this.initialRadiusKm = initialRadiusKm;
        this.radiusStepKm = radiusStepKm;
        this.maxRadiusKm = maxRadiusKm;
        this.geoCandidateLimit = geoCandidateLimit;
        this.retryBackoffSeconds = retryBackoffSeconds;
        this.maxRetryBackoffSeconds = maxRetryBackoffSeconds;
        this.expiredOfferCooldownSeconds = Math.max(0L, expiredOfferCooldownSeconds);
        this.maxExpiredOffersPerRider = Math.max(1, maxExpiredOffersPerRider);
        this.clock = clock;
    }

    /**
     * Ensures a durable {@link DispatchJob} exists for an order that just became {@code READY}.
     * Idempotent: duplicate {@code READY} events never create a second job.
     */
    @Transactional
    public DispatchJob ensureJobExists(UUID orderId) {
        return jobRepository.findByOrderId(orderId)
                .orElseGet(() -> {
                    Instant now = clock.instant();
                    return jobRepository.save(new DispatchJob(orderId, initialRadiusKm, now));
                });
    }

    /**
     * Attempts to find the nearest eligible rider for {@code orderId} and create one
     * {@code PENDING} offer with a configurable timeout (default 30 seconds).
     */
    @Transactional
    public DispatchOutcome attemptDispatch(UUID orderId) {
        Instant now = clock.instant();

        // Canonical lock order: lock orders row first
        Optional<Order> maybeOrder = orderRepository.findByIdForUpdate(orderId);
        if (maybeOrder.isEmpty()) {
            return DispatchOutcome.INELIGIBLE;
        }
        Order order = maybeOrder.get();
        DispatchJob job = jobRepository.findByOrderIdForUpdate(orderId)
                .orElseGet(() -> jobRepository.save(new DispatchJob(orderId, initialRadiusKm, now)));

        if (order.getAssignedRiderId() != null) {
            job.markAssigned(now);
            jobRepository.save(job);
            return DispatchOutcome.ALREADY_ASSIGNED;
        }

        if (order.getStatus() != OrderStatus.READY) {
            if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.DELIVERED) {
                offerRepository.cancelPendingOffersForOrder(orderId, now);
                job.markCancelled(now, "Order is " + order.getStatus());
                jobRepository.save(job);
            }
            return DispatchOutcome.INELIGIBLE;
        }

        if (requirePaymentBeforeAccept && order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            job.markCancelled(now, "Order payment not succeeded (" + order.getPaymentStatus() + ")");
            jobRepository.save(job);
            return DispatchOutcome.PAYMENT_NOT_SUCCEEDED;
        }

        Optional<DispatchOffer> existingPending = offerRepository.findByOrderIdAndStatus(
                orderId, DispatchOfferStatus.PENDING);
        if (existingPending.isPresent()) {
            DispatchOffer pending = existingPending.get();
            if (!pending.isExpiredAt(now)) {
                return DispatchOutcome.ALREADY_OFFERED;
            }
            // Expired pending offer will be handled by expiry job before re-dispatch
            return DispatchOutcome.ALREADY_OFFERED;
        }

        Optional<Restaurant> maybeRestaurant = restaurantRepository.findById(order.getRestaurantId());
        if (maybeRestaurant.isEmpty()) {
            job.markWaitingForRider(job.getCurrentRadiusKm(), nextRetryTime(now, job.getAttemptCount()),
                    "Restaurant record not found");
            jobRepository.save(job);
            return DispatchOutcome.WAITING_FOR_RIDER;
        }
        Restaurant restaurant = maybeRestaurant.get();

        double searchRadius = Math.min(Math.max(job.getCurrentRadiusKm(), initialRadiusKm), maxRadiusKm);
        List<RiderLocationRedisRepository.NearbyGeoMatch> geoMatches;
        try {
            geoMatches = riderLocationRedisRepository.findNearby(
                    restaurant.getLatitude(),
                    restaurant.getLongitude(),
                    searchRadius,
                    geoCandidateLimit
            );
        } catch (ServiceUnavailableException ex) {
            Instant retryAt = nextRetryTime(now, job.getAttemptCount());
            job.markWaitingForRider(searchRadius, retryAt, "Location service (Redis) unavailable");
            jobRepository.save(job);
            log.warn("Redis unavailable while dispatching order {}; scheduled retry at {}", orderId, retryAt);
            return DispatchOutcome.REDIS_UNAVAILABLE;
        }

        Set<UUID> excludedRiderIds = new HashSet<>(
                offerRepository.findRiderIdsByOrderIdAndStatusIn(orderId, PERMANENT_EXCLUDED_STATUSES));
        Instant expiredCooldownCutoff = now.minusSeconds(expiredOfferCooldownSeconds);
        excludedRiderIds.addAll(offerRepository.findExcludedExpiredRiderIds(
                orderId, expiredCooldownCutoff, maxExpiredOffersPerRider));

        List<UUID> candidateIds = geoMatches.stream()
                .filter(RiderLocationRedisRepository.NearbyGeoMatch::heartbeatAlive)
                .map(RiderLocationRedisRepository.NearbyGeoMatch::riderId)
                .filter(id -> !excludedRiderIds.contains(id))
                .toList();

        if (candidateIds.isEmpty()) {
            long staleHeartbeatCount = geoMatches.stream()
                    .filter(match -> !match.heartbeatAlive())
                    .count();
            long excludedInRangeCount = geoMatches.stream()
                    .filter(RiderLocationRedisRepository.NearbyGeoMatch::heartbeatAlive)
                    .filter(match -> excludedRiderIds.contains(match.riderId()))
                    .count();
            String reason = buildNoCandidateReason(
                    searchRadius, geoMatches.size(), staleHeartbeatCount, excludedInRangeCount);
            return scheduleNoRiderRetry(job, searchRadius, now, reason);
        }

        // Single batch PostgreSQL lookup to avoid N+1 queries
        Map<UUID, Rider> ridersById = riderRepository.findAllById(candidateIds).stream()
                .collect(Collectors.toMap(Rider::getId, Function.identity()));

        Instant pingCutoff = now.minusSeconds(offlineThresholdSeconds);
        SelectedCandidate selected = null;
        for (RiderLocationRedisRepository.NearbyGeoMatch match : geoMatches) {
            if (!match.heartbeatAlive() || excludedRiderIds.contains(match.riderId())) {
                continue;
            }
            Rider rider = ridersById.get(match.riderId());
            if (!isEligibleRider(rider, pingCutoff)) {
                continue;
            }
            // Re-lock candidate row to verify authoritative state immediately before creating offer
            Optional<Rider> lockedRiderOpt = riderRepository.findByIdForUpdate(rider.getId());
            if (lockedRiderOpt.isEmpty() || !isEligibleRider(lockedRiderOpt.get(), pingCutoff)) {
                continue;
            }
            selected = new SelectedCandidate(rider.getId(), match.distanceKm());
            break;
        }

        if (selected == null) {
            return scheduleNoRiderRetry(job, searchRadius, now,
                    "No eligible available riders with capacity within " + searchRadius + " km");
        }

        Instant expiresAt = now.plusSeconds(offerTimeoutSeconds);
        try {
            offerRepository.saveAndFlush(new DispatchOffer(
                    orderId, selected.riderId(), selected.distanceKm(), now, expiresAt));
        } catch (DataIntegrityViolationException ex) {
            // Partial unique index ux_dispatch_offers_one_pending_per_order blocked duplicate concurrent offer
            log.debug("Concurrent pending offer already exists for order {}", orderId);
            return DispatchOutcome.ALREADY_OFFERED;
        }

        job.markOffered(now);
        jobRepository.save(job);
        log.info("Created dispatch offer for order {} -> rider {} ({} km, expiresAt={})",
                orderId, selected.riderId(), selected.distanceKm(), expiresAt);
        return DispatchOutcome.OFFER_CREATED;
    }

    private boolean isEligibleRider(Rider rider, Instant pingCutoff) {
        return rider != null
                && rider.isOnline()
                && rider.getAvailabilityStatus() == RiderAvailabilityStatus.AVAILABLE
                && rider.hasAvailableCapacity()
                && rider.getLastPingAt() != null
                && !rider.getLastPingAt().isBefore(pingCutoff);
    }

    private String buildNoCandidateReason(
            double searchRadius,
            int totalInGeo,
            long staleHeartbeatCount,
            long excludedInRangeCount) {
        if (totalInGeo == 0) {
            return "No eligible riders found within " + searchRadius + " km (0 in Redis GEO)";
        }
        return "No eligible riders found within " + searchRadius + " km ("
                + totalInGeo + " in Redis GEO, "
                + staleHeartbeatCount + " stale heartbeat, "
                + excludedInRangeCount + " excluded by prior offers)";
    }

    private DispatchOutcome scheduleNoRiderRetry(
            DispatchJob job, double currentRadius, Instant now, String reason) {
        double nextRadius = Math.min(currentRadius + radiusStepKm, maxRadiusKm);
        Instant retryAt = nextRetryTime(now, job.getAttemptCount());
        job.markWaitingForRider(nextRadius, retryAt, reason);
        jobRepository.save(job);
        log.info("Order {} waiting for rider ({}); next radius={} km at {}",
                job.getOrderId(), reason, nextRadius, retryAt);
        return DispatchOutcome.WAITING_FOR_RIDER;
    }

    private Instant nextRetryTime(Instant now, int attemptCount) {
        long multiplier = Math.min((long) attemptCount + 1L, 6L);
        long delaySeconds = Math.min(retryBackoffSeconds * multiplier, maxRetryBackoffSeconds);
        return now.plusSeconds(delaySeconds);
    }

    private record SelectedCandidate(UUID riderId, double distanceKm) {
    }

    public enum DispatchOutcome {
        OFFER_CREATED,
        ALREADY_OFFERED,
        ALREADY_ASSIGNED,
        WAITING_FOR_RIDER,
        REDIS_UNAVAILABLE,
        PAYMENT_NOT_SUCCEEDED,
        INELIGIBLE
    }
}
