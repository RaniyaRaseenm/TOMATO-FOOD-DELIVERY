package com.tomato.dispatch;

import com.tomato.auth.TomatoUserDetails;
import com.tomato.auth.UserRole;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.dispatch.dto.DispatchOfferResponse;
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
import com.tomato.rider.RiderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link DispatchOfferService} covering acceptance guards, ownership,
 * rejection re-dispatch, and expiry transitions.
 */
@ExtendWith(MockitoExtension.class)
class DispatchOfferServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T04:30:00Z");

    @Mock private DispatchOfferRepository offerRepository;
    @Mock private DispatchJobRepository jobRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private OrderStatusHistoryRepository historyRepository;
    @Mock private RiderRepository riderRepository;
    @Mock private RestaurantRepository restaurantRepository;
    @Mock private DispatchStreamService streamService;
    @Mock private ApplicationEventPublisher eventPublisher;

    private DispatchOfferService service;

    @BeforeEach
    void setUp() {
        service = new DispatchOfferService(
                offerRepository, jobRepository, orderRepository, historyRepository,
                riderRepository, restaurantRepository, streamService, eventPublisher,
                true, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private TomatoUserDetails user(UUID userId, UserRole role) {
        return new TomatoUserDetails(userId, "u@tomato.local", "Test User", role);
    }

    private Rider rider(UUID riderId, UUID userId, int activeOrders, int maxCapacity, boolean online) {
        Rider r = new Rider(userId, maxCapacity);
        ReflectionTestUtils.setField(r, "id", riderId);
        ReflectionTestUtils.setField(r, "activeOrderCount", activeOrders);
        if (online) {
            r.recordLocationPing(12.97, 77.59, NOW);
        }
        return r;
    }

    private Order order(UUID orderId, UUID restId, OrderStatus status, PaymentStatus paymentStatus, UUID assignedRiderId) {
        Order o = new Order(UUID.randomUUID(), restId, "MG Rd", 12.97, 77.59, new BigDecimal("250.00"));
        ReflectionTestUtils.setField(o, "id", orderId);
        ReflectionTestUtils.setField(o, "status", status);
        ReflectionTestUtils.setField(o, "paymentStatus", paymentStatus);
        ReflectionTestUtils.setField(o, "assignedRiderId", assignedRiderId);
        return o;
    }

    private DispatchOffer offer(UUID offerId, UUID orderId, UUID riderId, Instant expiresAt, DispatchOfferStatus status) {
        DispatchOffer o = new DispatchOffer(orderId, riderId, 1.0, NOW.minusSeconds(5), expiresAt);
        ReflectionTestUtils.setField(o, "id", offerId);
        ReflectionTestUtils.setField(o, "status", status);
        return o;
    }

    @Test
    void acceptOfferSucceedsAtomicallyAndRecordsHistoryAndEvent() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();

        Rider r = rider(riderId, userId, 0, 2, true);
        Order o = order(orderId, restId, OrderStatus.READY, PaymentStatus.SUCCEEDED, null);
        DispatchOffer off = offer(offerId, orderId, riderId, NOW.plusSeconds(25), DispatchOfferStatus.PENDING);
        DispatchJob job = new DispatchJob(orderId, 5.0, NOW);
        Restaurant rest = new Restaurant(UUID.randomUUID(), "ABC Restaurant", "MG Rd", 12.97, 77.59, true);

        when(riderRepository.findIdByUserId(userId)).thenReturn(Optional.of(riderId));
        when(offerRepository.findOfferTargetById(offerId))
                .thenReturn(Optional.of(new DispatchOfferRepository.OfferTarget(orderId, riderId)));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(o));
        when(offerRepository.findByIdForUpdate(offerId)).thenReturn(Optional.of(off));
        when(riderRepository.findByIdForUpdate(riderId)).thenReturn(Optional.of(r));
        when(offerRepository.acceptIfPendingAndNotExpired(offerId, riderId, NOW)).thenReturn(1);
        when(orderRepository.assignRiderIfReadyAndUnassigned(orderId, riderId)).thenReturn(1);
        when(riderRepository.incrementActiveOrdersIfAvailable(riderId)).thenReturn(1);
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));
        when(restaurantRepository.findById(restId)).thenReturn(Optional.of(rest));

        DispatchOfferResponse resp = service.acceptOffer(offerId, user(userId, UserRole.RIDER));

        assertThat(resp.status()).isEqualTo(DispatchOfferStatus.ACCEPTED);
        assertThat(resp.restaurantName()).isEqualTo("ABC Restaurant");
        assertThat(job.getStatus()).isEqualTo(DispatchJobStatus.ASSIGNED);
        verify(historyRepository).save(any(OrderStatusHistory.class));
        verify(eventPublisher).publishEvent(any(OrderStatusChangedEvent.class));
    }

    @Test
    void anotherRiderCannotAcceptRejectOrViewOffer() {
        UUID riderAId = UUID.randomUUID();
        UUID riderBUserId = UUID.randomUUID();
        UUID riderBId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();

        Rider riderB = rider(riderBId, riderBUserId, 0, 2, true);
        UUID orderId = UUID.randomUUID();
        DispatchOffer offerForA = offer(offerId, orderId, riderAId, NOW.plusSeconds(25), DispatchOfferStatus.PENDING);

        when(riderRepository.findIdByUserId(riderBUserId)).thenReturn(Optional.of(riderBId));
        when(riderRepository.findByUserId(riderBUserId)).thenReturn(Optional.of(riderB));
        when(offerRepository.findOfferTargetById(offerId))
                .thenReturn(Optional.of(new DispatchOfferRepository.OfferTarget(orderId, riderAId)));
        when(offerRepository.findById(offerId)).thenReturn(Optional.of(offerForA));

        assertThatThrownBy(() -> service.acceptOffer(offerId, user(riderBUserId, UserRole.RIDER)))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.rejectOffer(offerId, user(riderBUserId, UserRole.RIDER)))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.getOffer(offerId, user(riderBUserId, UserRole.RIDER)))
                .isInstanceOf(ForbiddenException.class);

        verify(orderRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void acceptOfferRejectsExpiredOrFullOrAlreadyAssignedWith409() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();

        Rider availableRider = rider(riderId, userId, 0, 2, true);
        Order readyOrder = order(orderId, restId, OrderStatus.READY, PaymentStatus.SUCCEEDED, null);

        // Expired
        DispatchOffer expired = offer(offerId, orderId, riderId, NOW.minusSeconds(1), DispatchOfferStatus.PENDING);
        when(riderRepository.findIdByUserId(userId)).thenReturn(Optional.of(riderId));
        when(offerRepository.findOfferTargetById(offerId))
                .thenReturn(Optional.of(new DispatchOfferRepository.OfferTarget(orderId, riderId)));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(readyOrder));
        when(offerRepository.findByIdForUpdate(offerId)).thenReturn(Optional.of(expired));
        when(riderRepository.findByIdForUpdate(riderId)).thenReturn(Optional.of(availableRider));

        assertThatThrownBy(() -> service.acceptOffer(offerId, user(userId, UserRole.RIDER)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("expired");

        // Full capacity
        DispatchOffer pending = offer(offerId, orderId, riderId, NOW.plusSeconds(20), DispatchOfferStatus.PENDING);
        Rider fullRider = rider(riderId, userId, 2, 2, true);
        when(offerRepository.findByIdForUpdate(offerId)).thenReturn(Optional.of(pending));
        when(riderRepository.findByIdForUpdate(riderId)).thenReturn(Optional.of(fullRider));

        assertThatThrownBy(() -> service.acceptOffer(offerId, user(userId, UserRole.RIDER)))
                .isInstanceOf(ConflictException.class);

        // Order already assigned
        Order assignedOrder = order(orderId, restId, OrderStatus.READY, PaymentStatus.SUCCEEDED, UUID.randomUUID());
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(assignedOrder));
        when(riderRepository.findByIdForUpdate(riderId)).thenReturn(Optional.of(availableRider));

        assertThatThrownBy(() -> service.acceptOffer(offerId, user(userId, UserRole.RIDER)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already been assigned");
    }

    @Test
    void rejectOfferExcludesRiderAndTriggersRedispatch() {
        UUID userId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID restId = UUID.randomUUID();

        Rider r = rider(riderId, userId, 0, 2, true);
        Order o = order(orderId, restId, OrderStatus.READY, PaymentStatus.SUCCEEDED, null);
        DispatchOffer off = offer(offerId, orderId, riderId, NOW.plusSeconds(20), DispatchOfferStatus.PENDING);
        DispatchJob job = new DispatchJob(orderId, 5.0, NOW);

        when(riderRepository.findIdByUserId(userId)).thenReturn(Optional.of(riderId));
        when(offerRepository.findOfferTargetById(offerId))
                .thenReturn(Optional.of(new DispatchOfferRepository.OfferTarget(orderId, riderId)));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(o));
        when(offerRepository.findByIdForUpdate(offerId)).thenReturn(Optional.of(off));
        when(offerRepository.rejectIfPendingAndNotExpired(offerId, riderId, NOW)).thenReturn(1);
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));
        when(restaurantRepository.findById(restId)).thenReturn(Optional.empty());

        DispatchOfferResponse resp = service.rejectOffer(offerId, user(userId, UserRole.RIDER));

        assertThat(resp.status()).isEqualTo(DispatchOfferStatus.REJECTED);
        assertThat(job.getStatus()).isEqualTo(DispatchJobStatus.PENDING);
        verify(streamService).recordExcludedRider(orderId, riderId);
        verify(streamService).publishDispatchRequest(orderId, "OFFER_REJECTED");
    }

    @Test
    void expireOfferIfPastDeadlineTransitionsAndQueuesRedispatch() {
        UUID orderId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();

        Order o = order(orderId, UUID.randomUUID(), OrderStatus.READY, PaymentStatus.SUCCEEDED, null);
        DispatchOffer expired = offer(offerId, orderId, riderId, NOW.minusSeconds(2), DispatchOfferStatus.PENDING);
        DispatchJob job = new DispatchJob(orderId, 5.0, NOW);

        when(offerRepository.findOfferTargetById(offerId))
                .thenReturn(Optional.of(new DispatchOfferRepository.OfferTarget(orderId, riderId)));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(o));
        when(offerRepository.findByIdForUpdate(offerId)).thenReturn(Optional.of(expired));
        when(offerRepository.expireIfPendingAndPastDeadline(offerId, NOW)).thenReturn(1);
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));

        assertThat(service.expireOfferIfPastDeadline(offerId, NOW)).isTrue();
        assertThat(job.getStatus()).isEqualTo(DispatchJobStatus.PENDING);
        verify(streamService).recordExcludedRider(orderId, riderId);
        verify(streamService).publishDispatchRequest(orderId, "OFFER_EXPIRED");
    }
}

