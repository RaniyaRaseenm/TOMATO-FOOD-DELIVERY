package com.tomato.dispatch;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.dispatch.dto.DispatchJobResponse;
import com.tomato.dispatch.dto.DispatchOfferResponse;
import com.tomato.dispatch.dto.OrderDispatchSummaryResponse;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.order.OrderStatusChangedEvent;
import com.tomato.order.OrderStatusHistory;
import com.tomato.order.OrderStatusHistoryRepository;
import com.tomato.order.PaymentStatus;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.rider.Rider;
import com.tomato.rider.RiderAvailabilityStatus;
import com.tomato.rider.RiderRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Handles rider offer queries, atomic offer acceptance, rejection fallback, expiry transitions,
 * and order dispatch audit summaries (M4).
 */
@Service
public class DispatchOfferService {

    private static final Logger log = LoggerFactory.getLogger(DispatchOfferService.class);

    private final DispatchOfferRepository offerRepository;
    private final DispatchJobRepository jobRepository;
    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final RiderRepository riderRepository;
    private final RestaurantRepository restaurantRepository;
    private final DispatchStreamService streamService;
    private final ApplicationEventPublisher eventPublisher;
    private final boolean requirePaymentBeforeAccept;
    private final Clock clock;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    public DispatchOfferService(
            DispatchOfferRepository offerRepository,
            DispatchJobRepository jobRepository,
            OrderRepository orderRepository,
            OrderStatusHistoryRepository historyRepository,
            RiderRepository riderRepository,
            RestaurantRepository restaurantRepository,
            DispatchStreamService streamService,
            ApplicationEventPublisher eventPublisher,
            @Value("${tomato.order.require-payment-before-accept:true}") boolean requirePaymentBeforeAccept) {
        this(offerRepository, jobRepository, orderRepository, historyRepository,
                riderRepository, restaurantRepository, streamService, eventPublisher,
                requirePaymentBeforeAccept, Clock.systemUTC());
    }

    DispatchOfferService(
            DispatchOfferRepository offerRepository,
            DispatchJobRepository jobRepository,
            OrderRepository orderRepository,
            OrderStatusHistoryRepository historyRepository,
            RiderRepository riderRepository,
            RestaurantRepository restaurantRepository,
            DispatchStreamService streamService,
            ApplicationEventPublisher eventPublisher,
            boolean requirePaymentBeforeAccept,
            Clock clock) {
        this.offerRepository = offerRepository;
        this.jobRepository = jobRepository;
        this.orderRepository = orderRepository;
        this.historyRepository = historyRepository;
        this.riderRepository = riderRepository;
        this.restaurantRepository = restaurantRepository;
        this.streamService = streamService;
        this.eventPublisher = eventPublisher;
        this.requirePaymentBeforeAccept = requirePaymentBeforeAccept;
        this.clock = clock;
    }

    /**
     * Lists dispatch offers belonging strictly to the authenticated {@code RIDER}.
     */
    @Transactional(readOnly = true)
    public List<DispatchOfferResponse> listMyOffers(DispatchOfferStatus status, TomatoUserDetails caller) {
        if (caller.getRole() != UserRole.RIDER) {
            throw new ForbiddenException("Only RIDER accounts can list their dispatch offers");
        }
        Rider rider = findRiderByUserIdOrThrow(caller.getUserId());
        List<DispatchOffer> offers = (status == null)
                ? offerRepository.findByRiderIdOrderByOfferedAtDesc(rider.getId())
                : offerRepository.findByRiderIdAndStatusOrderByOfferedAtDesc(rider.getId(), status);
        return toOfferResponses(offers);
    }

    /**
     * Returns a single offer if the caller is the target {@code RIDER} or {@code ADMIN}.
     */
    @Transactional(readOnly = true)
    public DispatchOfferResponse getOffer(UUID offerId, TomatoUserDetails caller) {
        DispatchOffer offer = offerRepository.findById(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Dispatch offer not found"));

        if (!SecurityUtils.isAdmin(caller)) {
            if (caller.getRole() != UserRole.RIDER) {
                throw new ForbiddenException("You do not have permission to view this dispatch offer");
            }
            Rider rider = findRiderByUserIdOrThrow(caller.getUserId());
            if (!offer.getRiderId().equals(rider.getId())) {
                throw new ForbiddenException("You do not have permission to view another rider's offer");
            }
        }
        return toOfferResponses(List.of(offer)).get(0);
    }

    /**
     * Returns the durable dispatch job state and all offer attempts for an order
     * (owning {@code RESTAURANT} or {@code ADMIN} only).
     */
    @Transactional(readOnly = true)
    public OrderDispatchSummaryResponse getOrderDispatchSummary(UUID orderId, TomatoUserDetails caller) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        if (!SecurityUtils.isAdmin(caller)) {
            if (caller.getRole() != UserRole.RESTAURANT) {
                throw new ForbiddenException("Only the owning restaurant or ADMIN can view dispatch details");
            }
            Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId())
                    .orElseThrow(() -> new ResourceNotFoundException("Restaurant not found"));
            if (!restaurant.getOwnerUserId().equals(caller.getUserId())) {
                throw new ForbiddenException("You do not have permission to view dispatch details for this order");
            }
        }

        DispatchJobResponse jobResponse = jobRepository.findByOrderId(orderId)
                .map(DispatchJobResponse::from)
                .orElse(null);
        List<DispatchOfferResponse> offerResponses = toOfferResponses(
                offerRepository.findByOrderIdOrderByOfferedAtAsc(orderId));

        return new OrderDispatchSummaryResponse(
                order.getId(),
                order.getStatus(),
                order.getAssignedRiderId(),
                jobResponse,
                offerResponses
        );
    }

    /**
     * Atomically accepts a {@code PENDING} dispatch offer using 3 layers of protection:
     * <ol>
     *   <li>Canonical pessimistic row locking ({@code orders -> dispatch_offers -> riders}) to prevent deadlocks.</li>
     *   <li>Conditional SQL updates verifying {@code rowsUpdated == 1} for offer, order, and rider capacity.</li>
     *   <li>PostgreSQL partial unique indexes and {@code chk_rider_capacity} constraint.</li>
     * </ol>
     */
    @Transactional
    public DispatchOfferResponse acceptOffer(UUID offerId, TomatoUserDetails caller) {
        if (caller.getRole() != UserRole.RIDER) {
            throw new ForbiddenException("Only RIDER accounts can accept dispatch offers");
        }
        // Scalar lookups keep Hibernate's L1 cache empty before acquiring PESSIMISTIC_WRITE locks
        UUID callerRiderId = findRiderIdByUserIdOrThrow(caller.getUserId());
        DispatchOfferRepository.OfferTarget target = offerRepository.findOfferTargetById(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Dispatch offer not found"));
        if (!target.riderId().equals(callerRiderId)) {
            throw new ForbiddenException("You can only accept your own dispatch offers");
        }

        UUID orderId = target.orderId();
        UUID riderId = target.riderId();
        Instant now = clock.instant();

        // Canonical lock order: orders -> dispatch_offers -> riders
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
        DispatchOffer offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Dispatch offer not found"));
        Rider rider = riderRepository.findByIdForUpdate(riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider profile not found"));

        if (!offer.getRiderId().equals(callerRiderId)) {
            throw new ForbiddenException("You can only accept your own dispatch offers");
        }
        if (offer.getStatus() != DispatchOfferStatus.PENDING) {
            throw new ConflictException("Dispatch offer is no longer pending (status: " + offer.getStatus() + ")");
        }
        if (offer.isExpiredAt(now)) {
            throw new ConflictException("Dispatch offer has expired");
        }
        if (order.getStatus() != OrderStatus.READY) {
            throw new ConflictException("Order is not eligible for assignment (status: " + order.getStatus() + ")");
        }
        if (order.getAssignedRiderId() != null) {
            throw new ConflictException("Order has already been assigned to another rider");
        }
        if (requirePaymentBeforeAccept && order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            throw new ConflictException("Order cannot be dispatched before payment succeeds");
        }
        if (!rider.isOnline() || rider.getAvailabilityStatus() != RiderAvailabilityStatus.AVAILABLE) {
            throw new ConflictException("Rider must be online and AVAILABLE to accept an offer");
        }
        if (rider.getActiveOrderCount() >= rider.getMaxCapacity()) {
            throw new ConflictException("Rider has reached maximum carrying capacity");
        }

        // Layer 2: Atomic conditional SQL updates (any 0 rolls back the entire transaction)
        int offerUpdated = offerRepository.acceptIfPendingAndNotExpired(offerId, riderId, now);
        if (offerUpdated != 1) {
            throw new ConflictException("Dispatch offer could not be accepted (expired or already responded)");
        }
        int orderUpdated = orderRepository.assignRiderIfReadyAndUnassigned(orderId, riderId);
        if (orderUpdated != 1) {
            throw new ConflictException("Order has already been assigned or is no longer READY");
        }
        // Bulk JPQL UPDATE bypasses Hibernate's L1 cache, which remains open during AFTER_COMMIT listeners.
        // Refresh the managed Order so TrackingEventListener immediately sees assignedRiderId.
        if (entityManager != null) {
            entityManager.refresh(order);
        }
        int riderUpdated = riderRepository.incrementActiveOrdersIfAvailable(riderId);
        if (riderUpdated != 1) {
            throw new ConflictException("Rider is no longer available or has reached maximum capacity");
        }

        // Cancel any stray pending offer for this order and mark durable job ASSIGNED
        jobRepository.findByOrderIdForUpdate(orderId).ifPresent(job -> {
            job.markAssigned(now);
            jobRepository.save(job);
        });

        historyRepository.save(new OrderStatusHistory(
                orderId,
                OrderStatus.READY,
                OrderStatus.READY,
                caller.getUserId(),
                UserRole.RIDER,
                "Rider assigned via dispatch offer " + offerId
        ));

        eventPublisher.publishEvent(new OrderStatusChangedEvent(
                order.getId(),
                order.getRestaurantId(),
                order.getCustomerId(),
                riderId,
                OrderStatus.READY,
                OrderStatus.READY,
                caller.getUserId(),
                UserRole.RIDER,
                "Rider assigned via dispatch offer",
                now
        ));

        Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        String restaurantName = restaurant == null ? null : restaurant.getName();

        log.info("Rider {} ACCEPTED offer {} for order {} ({} km)",
                riderId, offerId, orderId, offer.getDistanceKm());

        return new DispatchOfferResponse(
                offer.getId(),
                orderId,
                riderId,
                order.getRestaurantId(),
                restaurantName,
                offer.getDistanceKm(),
                DispatchOfferStatus.ACCEPTED,
                offer.getOfferedAt(),
                offer.getExpiresAt(),
                now
        );
    }

    /**
     * Rejects a {@code PENDING} dispatch offer belonging to the authenticated {@code RIDER},
     * excludes that rider from future offers on this order, and schedules immediate re-dispatch.
     */
    @Transactional
    public DispatchOfferResponse rejectOffer(UUID offerId, TomatoUserDetails caller) {
        if (caller.getRole() != UserRole.RIDER) {
            throw new ForbiddenException("Only RIDER accounts can reject dispatch offers");
        }
        // Scalar lookups keep Hibernate's L1 cache empty before acquiring PESSIMISTIC_WRITE locks
        UUID callerRiderId = findRiderIdByUserIdOrThrow(caller.getUserId());
        DispatchOfferRepository.OfferTarget target = offerRepository.findOfferTargetById(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Dispatch offer not found"));
        if (!target.riderId().equals(callerRiderId)) {
            throw new ForbiddenException("You can only reject your own dispatch offers");
        }

        UUID orderId = target.orderId();
        UUID riderId = target.riderId();
        Instant now = clock.instant();

        // Canonical lock order: orders -> dispatch_offers
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
        DispatchOffer offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Dispatch offer not found"));

        if (offer.getStatus() != DispatchOfferStatus.PENDING) {
            throw new ConflictException("Dispatch offer is no longer pending (status: " + offer.getStatus() + ")");
        }
        if (offer.isExpiredAt(now)) {
            throw new ConflictException("Dispatch offer has already expired");
        }

        int updated = offerRepository.rejectIfPendingAndNotExpired(offerId, riderId, now);
        if (updated != 1) {
            throw new ConflictException("Dispatch offer could not be rejected (expired or already responded)");
        }

        if (order.getStatus() == OrderStatus.READY && order.getAssignedRiderId() == null) {
            jobRepository.findByOrderIdForUpdate(orderId).ifPresent(job -> {
                job.scheduleImmediateRedispatch(now, "Offer rejected by rider " + riderId);
                jobRepository.save(job);
            });
            runAfterCommit(() -> {
                streamService.recordExcludedRider(orderId, riderId);
                streamService.publishDispatchRequest(orderId, "OFFER_REJECTED");
            });
        }

        Restaurant restaurant = restaurantRepository.findById(order.getRestaurantId()).orElse(null);
        String restaurantName = restaurant == null ? null : restaurant.getName();

        log.info("Rider {} REJECTED offer {} for order {}; re-dispatch queued", riderId, offerId, orderId);

        return new DispatchOfferResponse(
                offer.getId(),
                orderId,
                riderId,
                order.getRestaurantId(),
                restaurantName,
                offer.getDistanceKm(),
                DispatchOfferStatus.REJECTED,
                offer.getOfferedAt(),
                offer.getExpiresAt(),
                now
        );
    }

    /**
     * Expires a single overdue {@code PENDING} offer inside its own transaction and queues
     * immediate re-dispatch if the order is still {@code READY} and unassigned.
     *
     * @return {@code true} if the offer transitioned to {@code EXPIRED}.
     */
    @Transactional
    public boolean expireOfferIfPastDeadline(UUID offerId, Instant now) {
        Optional<DispatchOfferRepository.OfferTarget> targetOpt = offerRepository.findOfferTargetById(offerId);
        if (targetOpt.isEmpty()) {
            return false;
        }
        UUID orderId = targetOpt.get().orderId();
        UUID riderId = targetOpt.get().riderId();

        // Canonical lock order: orders -> dispatch_offers
        Optional<Order> orderOpt = orderRepository.findByIdForUpdate(orderId);
        Optional<DispatchOffer> lockedOfferOpt = offerRepository.findByIdForUpdate(offerId);
        if (lockedOfferOpt.isEmpty()) {
            return false;
        }

        int expired = offerRepository.expireIfPendingAndPastDeadline(offerId, now);
        if (expired != 1) {
            return false;
        }

        if (orderOpt.isPresent()) {
            Order order = orderOpt.get();
            if (order.getStatus() == OrderStatus.READY && order.getAssignedRiderId() == null) {
                jobRepository.findByOrderIdForUpdate(orderId).ifPresent(job -> {
                    job.scheduleImmediateRedispatch(now, "Offer expired for rider " + riderId);
                    jobRepository.save(job);
                });
                runAfterCommit(() -> {
                    streamService.recordExcludedRider(orderId, riderId);
                    streamService.publishDispatchRequest(orderId, "OFFER_EXPIRED");
                });
            }
        }
        log.info("Expired overdue dispatch offer {} for order {} (rider {})", offerId, orderId, riderId);
        return true;
    }

    private Rider findRiderByUserIdOrThrow(UUID userId) {
        return riderRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider profile not found for authenticated user"));
    }

    private UUID findRiderIdByUserIdOrThrow(UUID userId) {
        return riderRepository.findIdByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider profile not found for authenticated user"));
    }

    private List<DispatchOfferResponse> toOfferResponses(List<DispatchOffer> offers) {
        if (offers.isEmpty()) {
            return List.of();
        }
        Set<UUID> orderIds = offers.stream().map(DispatchOffer::getOrderId).collect(Collectors.toSet());
        Map<UUID, Order> ordersById = orderRepository.findAllById(orderIds).stream()
                .collect(Collectors.toMap(Order::getId, Function.identity()));

        Set<UUID> restaurantIds = ordersById.values().stream()
                .map(Order::getRestaurantId)
                .collect(Collectors.toSet());
        Map<UUID, Restaurant> restaurantsById = restaurantRepository.findAllById(restaurantIds).stream()
                .collect(Collectors.toMap(Restaurant::getId, Function.identity()));

        return offers.stream().map(offer -> {
            Order order = ordersById.get(offer.getOrderId());
            UUID restaurantId = order == null ? null : order.getRestaurantId();
            Restaurant restaurant = restaurantId == null ? null : restaurantsById.get(restaurantId);
            String restaurantName = restaurant == null ? null : restaurant.getName();
            return DispatchOfferResponse.from(offer, restaurantId, restaurantName);
        }).toList();
    }

    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}

