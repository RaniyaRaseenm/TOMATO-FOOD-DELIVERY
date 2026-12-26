package com.tomato.dispatch;

import com.tomato.auth.UserRole;
import com.tomato.order.OrderStatus;
import com.tomato.order.OrderStatusChangedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link DispatchOrderEventListener}.
 */
@ExtendWith(MockitoExtension.class)
class DispatchOrderEventListenerTest {

    @Mock private DispatchEngine dispatchEngine;
    @Mock private DispatchOfferRepository offerRepository;
    @Mock private DispatchJobRepository jobRepository;
    @Mock private DispatchStreamService streamService;

    private DispatchOrderEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new DispatchOrderEventListener(dispatchEngine, offerRepository, jobRepository, streamService);
    }

    @Test
    void readyTransitionCreatesDurableJobAndPublishesToStreamAfterCommit() {
        UUID orderId = UUID.randomUUID();
        OrderStatusChangedEvent event = new OrderStatusChangedEvent(
                orderId, UUID.randomUUID(), UUID.randomUUID(), null,
                OrderStatus.ACCEPTED, OrderStatus.READY,
                UUID.randomUUID(), UserRole.RESTAURANT, "Food ready", Instant.now());

        listener.onOrderStatusChangedInTransaction(event);
        verify(dispatchEngine).ensureJobExists(orderId);

        listener.onOrderReadyAfterCommit(event);
        verify(streamService).publishDispatchRequest(orderId, "ORDER_READY");
    }

    @Test
    void cancelledTransitionCancelsPendingOffersAndJob() {
        UUID orderId = UUID.randomUUID();
        Instant now = Instant.now();
        DispatchJob job = new DispatchJob(orderId, 5.0, now);
        when(jobRepository.findByOrderIdForUpdate(orderId)).thenReturn(Optional.of(job));

        OrderStatusChangedEvent event = new OrderStatusChangedEvent(
                orderId, UUID.randomUUID(), UUID.randomUUID(), null,
                OrderStatus.READY, OrderStatus.CANCELLED,
                UUID.randomUUID(), UserRole.RESTAURANT, "Out of ingredients", now);

        listener.onOrderStatusChangedInTransaction(event);

        verify(offerRepository).cancelPendingOffersForOrder(orderId, now);
        assertThat(job.getStatus()).isEqualTo(DispatchJobStatus.CANCELLED);
    }

    @Test
    void ignoresNonDispatchTransitionsAndReadyToReadyAssignmentEvent() {
        OrderStatusChangedEvent readyToReady = new OrderStatusChangedEvent(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                OrderStatus.READY, OrderStatus.READY,
                UUID.randomUUID(), UserRole.RIDER, "Rider assigned", Instant.now());

        listener.onOrderStatusChangedInTransaction(readyToReady);
        listener.onOrderReadyAfterCommit(readyToReady);
        verifyNoInteractions(dispatchEngine, offerRepository, jobRepository, streamService);
    }
}

