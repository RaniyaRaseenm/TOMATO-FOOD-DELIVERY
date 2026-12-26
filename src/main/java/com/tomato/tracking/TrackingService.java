package com.tomato.tracking;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.common.exception.ServiceUnavailableException;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderLocationRedisRepository;
import com.tomato.rider.RiderRepository;
import com.tomato.tracking.dto.RiderLocationDto;
import com.tomato.tracking.dto.TrackingEventPayload;
import com.tomato.tracking.dto.TrackingSnapshotResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Builds authoritative real-time order tracking snapshots from PostgreSQL and Redis GEO,
 * enforces customer ownership / ADMIN authorization, and opens secure SSE tracking streams.
 */
@Service
public class TrackingService {

    private static final Logger log = LoggerFactory.getLogger(TrackingService.class);

    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;
    private final RiderLocationRedisRepository riderLocationRedisRepository;
    private final EtaCalculator etaCalculator;
    private final SseEmitterRegistry emitterRegistry;
    private final AtomicLong eventSequence = new AtomicLong(1);
    private final Clock clock;

    @Autowired
    public TrackingService(
            OrderRepository orderRepository,
            RestaurantRepository restaurantRepository,
            RiderRepository riderRepository,
            RiderLocationRedisRepository riderLocationRedisRepository,
            EtaCalculator etaCalculator,
            SseEmitterRegistry emitterRegistry) {
        this(orderRepository, restaurantRepository, riderRepository,
                riderLocationRedisRepository, etaCalculator, emitterRegistry, Clock.systemUTC());
    }

    TrackingService(
            OrderRepository orderRepository,
            RestaurantRepository restaurantRepository,
            RiderRepository riderRepository,
            RiderLocationRedisRepository riderLocationRedisRepository,
            EtaCalculator etaCalculator,
            SseEmitterRegistry emitterRegistry,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.riderRepository = riderRepository;
        this.riderLocationRedisRepository = riderLocationRedisRepository;
        this.etaCalculator = etaCalculator;
        this.emitterRegistry = emitterRegistry;
        this.clock = clock;
    }

    /**
     * Returns an authoritative JSON tracking snapshot for the owning {@code CUSTOMER} or {@code ADMIN}.
     */
    @Transactional(readOnly = true)
    public TrackingSnapshotResponse getTrackingSnapshot(UUID orderId, TomatoUserDetails caller) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
        assertAuthorizedToTrack(order, caller);
        return buildSnapshot(order, null);
    }

    /**
     * Opens a Server-Sent Events tracking stream for the owning {@code CUSTOMER} or {@code ADMIN},
     * emitting an immediate fresh snapshot built from authoritative database/Redis state.
     */
    @Transactional(readOnly = true)
    public SseEmitter subscribe(UUID orderId, TomatoUserDetails caller) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
        assertAuthorizedToTrack(order, caller);

        TrackingSnapshotResponse snapshot = buildSnapshot(order, null);
        TrackingEventPayload initialPayload = createEventPayload(
                SseEmitterRegistry.EVENT_SNAPSHOT, orderId, snapshot);
        return emitterRegistry.openStream(orderId, initialPayload);
    }

    /**
     * Builds a tracking snapshot from authoritative PostgreSQL + Redis data without fabricating values.
     *
     * @param preloadedRestaurant optional pre-fetched restaurant to avoid N+1 queries in batch pushes.
     */
    public TrackingSnapshotResponse buildSnapshot(Order order, Restaurant preloadedRestaurant) {
        Instant now = clock.instant();
        OrderStatus status = order.getStatus();
        boolean riderAssigned = order.getAssignedRiderId() != null;

        if (status == OrderStatus.DELIVERED) {
            Instant updatedAt = order.getUpdatedAt() == null ? now : order.getUpdatedAt();
            EtaCalculator.EtaEstimate eta = etaCalculator.estimate(
                    status, riderAssigned, false, null, null, null, null, null, null, updatedAt);
            return new TrackingSnapshotResponse(
                    order.getId(),
                    status,
                    riderAssigned,
                    null,
                    null,
                    null,
                    eta.minutes(),
                    eta.estimatedArrivalAt(),
                    false,
                    updatedAt,
                    "Order delivered"
            );
        }

        if (status == OrderStatus.CANCELLED) {
            Instant updatedAt = order.getUpdatedAt() == null ? now : order.getUpdatedAt();
            return new TrackingSnapshotResponse(
                    order.getId(),
                    status,
                    riderAssigned,
                    null,
                    null,
                    null,
                    null,
                    null,
                    false,
                    updatedAt,
                    "Order cancelled"
            );
        }

        if (!riderAssigned) {
            String message = switch (status) {
                case PLACED -> "Order placed; waiting for restaurant confirmation";
                case ACCEPTED -> "Order is being prepared by the restaurant";
                case READY -> "Order is ready; waiting for rider assignment";
                default -> "Waiting for rider assignment";
            };
            return new TrackingSnapshotResponse(
                    order.getId(),
                    status,
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    false,
                    order.getUpdatedAt() == null ? now : order.getUpdatedAt(),
                    message
            );
        }

        // Rider assigned: resolve authoritative DB state + best-effort Redis live location
        Optional<Rider> maybeRider = riderRepository.findById(order.getAssignedRiderId());
        if (maybeRider.isEmpty()) {
            return new TrackingSnapshotResponse(
                    order.getId(), status, true, null, null, false, null, null, false,
                    now, "Assigned rider location is currently unavailable"
            );
        }

        Rider rider = maybeRider.get();
        Double lat = rider.getLastLat();
        Double lng = rider.getLastLng();
        Instant locationUpdatedAt = rider.getLastPingAt();
        boolean riderLive = rider.isOnline();
        boolean redisUnavailable = false;

        try {
            Optional<RiderLocationRedisRepository.RiderGeoLocation> liveGeo =
                    riderLocationRedisRepository.getLocation(rider.getId());
            if (liveGeo.isPresent()) {
                RiderLocationRedisRepository.RiderGeoLocation geo = liveGeo.get();
                lat = geo.latitude();
                lng = geo.longitude();
                if (geo.lastPingAt() != null) {
                    locationUpdatedAt = geo.lastPingAt();
                }
                riderLive = rider.isOnline() && geo.heartbeatAlive();
            } else if (rider.isOnline()) {
                // Rider is flagged online in DB but has no active Redis GEO entry / heartbeat
                riderLive = false;
            }
        } catch (ServiceUnavailableException ex) {
            redisUnavailable = true;
            log.warn("Redis unavailable while reading live location for rider {} (order {}): {}",
                    rider.getId(), order.getId(), ex.getMessage());
        }

        boolean hasValidCoords = EtaCalculator.isValidCoordinate(lat, lng);
        RiderLocationDto locationDto = hasValidCoords ? new RiderLocationDto(lat, lng) : null;
        boolean trackingAvailable = riderLive && hasValidCoords
                && (status == OrderStatus.READY || status == OrderStatus.PICKED_UP);

        Restaurant restaurant = preloadedRestaurant;
        if (restaurant == null && status == OrderStatus.READY) {
            restaurant = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        }

        EtaCalculator.EtaEstimate eta = etaCalculator.estimate(
                status,
                true,
                riderLive,
                lat,
                lng,
                restaurant == null ? null : restaurant.getLatitude(),
                restaurant == null ? null : restaurant.getLongitude(),
                order.getDeliveryLat(),
                order.getDeliveryLng(),
                now
        );

        String message;
        if (!rider.isOnline() || !riderLive) {
            message = hasValidCoords
                    ? "Rider is currently offline; showing last known location"
                    : "Rider is currently offline; location unavailable";
        } else if (!hasValidCoords) {
            message = "Waiting for rider GPS location";
        } else if (redisUnavailable) {
            message = "Live location cache temporarily unavailable; showing last saved snapshot";
        } else if (status == OrderStatus.PICKED_UP) {
            message = "Rider is on the way (ETA is an estimate)";
        } else {
            message = "Rider assigned and heading to pickup (ETA is an estimate)";
        }

        Instant lastUpdatedAt = locationUpdatedAt != null
                ? locationUpdatedAt
                : (order.getUpdatedAt() == null ? now : order.getUpdatedAt());

        return new TrackingSnapshotResponse(
                order.getId(),
                status,
                true,
                locationDto,
                locationUpdatedAt,
                riderLive,
                eta.minutes(),
                eta.estimatedArrivalAt(),
                trackingAvailable,
                lastUpdatedAt,
                message
        );
    }

    public TrackingEventPayload createEventPayload(
            String eventType, UUID orderId, TrackingSnapshotResponse snapshot) {
        String eventId = orderId + "-" + eventSequence.getAndIncrement();
        return new TrackingEventPayload(eventId, eventType, orderId, snapshot, clock.instant());
    }

    private void assertAuthorizedToTrack(Order order, TomatoUserDetails caller) {
        if (SecurityUtils.isAdmin(caller)) {
            return;
        }
        if (caller.getRole() == UserRole.CUSTOMER && order.getCustomerId().equals(caller.getUserId())) {
            return;
        }
        throw new ForbiddenException("You do not have permission to track this order");
    }
}

