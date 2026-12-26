package com.tomato.dispatch;

import com.tomato.order.OrderStatus;
import com.tomato.order.OrderStatusChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;

/**
 * Decouples M2 ({@code OrderService}) from M4 dispatch by reacting to {@link OrderStatusChangedEvent}.
 *
 * <ul>
 *   <li>Inside the order transaction ({@code @EventListener}): creates the durable
 *       {@code dispatch_jobs} row on {@code READY}, and cancels pending offers + job on {@code CANCELLED}.</li>
 *   <li>After commit ({@code @TransactionalEventListener}): publishes to Redis Stream
 *       ({@code dispatch:stream}) as a best-effort async trigger.</li>
 * </ul>
 */
@Component
public class DispatchOrderEventListener {

    private static final Logger log = LoggerFactory.getLogger(DispatchOrderEventListener.class);

    private final DispatchEngine dispatchEngine;
    private final DispatchOfferRepository offerRepository;
    private final DispatchJobRepository jobRepository;
    private final DispatchStreamService streamService;

    public DispatchOrderEventListener(
            DispatchEngine dispatchEngine,
            DispatchOfferRepository offerRepository,
            DispatchJobRepository jobRepository,
            DispatchStreamService streamService) {
        this.dispatchEngine = dispatchEngine;
        this.offerRepository = offerRepository;
        this.jobRepository = jobRepository;
        this.streamService = streamService;
    }

    @EventListener
    public void onOrderStatusChangedInTransaction(OrderStatusChangedEvent event) {
        if (event.toStatus() == OrderStatus.READY && event.fromStatus() != OrderStatus.READY) {
            dispatchEngine.ensureJobExists(event.orderId());
            return;
        }
        if (event.toStatus() == OrderStatus.CANCELLED) {
            Instant now = event.occurredAt() == null ? Instant.now() : event.occurredAt();
            int cancelledOffers = offerRepository.cancelPendingOffersForOrder(event.orderId(), now);
            jobRepository.findByOrderIdForUpdate(event.orderId()).ifPresent(job -> {
                if (!job.isTerminal()) {
                    job.markCancelled(now, "Order cancelled");
                    jobRepository.save(job);
                }
            });
            if (cancelledOffers > 0) {
                log.info("Cancelled {} pending dispatch offer(s) for cancelled order {}",
                        cancelledOffers, event.orderId());
            }
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderReadyAfterCommit(OrderStatusChangedEvent event) {
        if (event.toStatus() == OrderStatus.READY && event.fromStatus() != OrderStatus.READY) {
            streamService.publishDispatchRequest(event.orderId(), "ORDER_READY");
        }
    }
}

