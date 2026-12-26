package com.tomato.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Scheduled workers driving M4 reliability:
 * <ol>
 *   <li>Initializes and polls the Redis Stream ({@code dispatch:stream}) consumer group for fast async dispatch.</li>
 *   <li>Expires overdue {@code PENDING} offers past their 30-second deadline and queues re-dispatch.</li>
 *   <li>Recovers and retries due PostgreSQL {@code dispatch_jobs} after Redis outages, no-rider waits, or restarts.</li>
 * </ol>
 */
@Component
public class DispatchRecoveryJob {

    private static final Logger log = LoggerFactory.getLogger(DispatchRecoveryJob.class);
    private static final int STREAM_BATCH_SIZE = 20;

    private final DispatchOfferRepository offerRepository;
    private final DispatchJobRepository jobRepository;
    private final DispatchOfferService offerService;
    private final DispatchEngine dispatchEngine;
    private final DispatchStreamService streamService;
    private final Clock clock;

    @Autowired
    public DispatchRecoveryJob(
            DispatchOfferRepository offerRepository,
            DispatchJobRepository jobRepository,
            DispatchOfferService offerService,
            DispatchEngine dispatchEngine,
            DispatchStreamService streamService) {
        this(offerRepository, jobRepository, offerService, dispatchEngine, streamService, Clock.systemUTC());
    }

    DispatchRecoveryJob(
            DispatchOfferRepository offerRepository,
            DispatchJobRepository jobRepository,
            DispatchOfferService offerService,
            DispatchEngine dispatchEngine,
            DispatchStreamService streamService,
            Clock clock) {
        this.offerRepository = offerRepository;
        this.jobRepository = jobRepository;
        this.offerService = offerService;
        this.dispatchEngine = dispatchEngine;
        this.streamService = streamService;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initStreamConsumerGroup() {
        streamService.ensureConsumerGroup();
    }

    @Scheduled(fixedDelayString = "${tomato.dispatch.stream-poll-interval-ms:1000}")
    public void pollStream() {
        List<DispatchStreamService.StreamDispatchMessage> messages =
                streamService.readPendingMessages(STREAM_BATCH_SIZE);
        for (DispatchStreamService.StreamDispatchMessage message : messages) {
            try {
                dispatchEngine.attemptDispatch(message.orderId());
                streamService.acknowledge(message.recordId());
            } catch (RuntimeException ex) {
                log.warn("Failed processing dispatch stream message {} for order {}: {}",
                        message.recordId(), message.orderId(), ex.getMessage());
            }
        }
    }

    @Scheduled(fixedDelayString = "${tomato.dispatch.recovery-interval-ms:2000}")
    public void runRecoverySweep() {
        expireOverdueOffers();
        dispatchDueJobs();
    }

    public int expireOverdueOffers() {
        Instant now = clock.instant();
        List<UUID> expiredOfferIds = offerRepository.findExpiredPendingOfferIds(now);
        int expiredCount = 0;
        for (UUID offerId : expiredOfferIds) {
            try {
                if (offerService.expireOfferIfPastDeadline(offerId, now)) {
                    expiredCount++;
                }
            } catch (RuntimeException ex) {
                log.warn("Failed expiring dispatch offer {}: {}", offerId, ex.getMessage());
            }
        }
        return expiredCount;
    }

    public int dispatchDueJobs() {
        Instant now = clock.instant();
        List<UUID> dueOrderIds = jobRepository.findDueOrderIds(now);
        int processed = 0;
        for (UUID orderId : dueOrderIds) {
            try {
                dispatchEngine.attemptDispatch(orderId);
                processed++;
            } catch (RuntimeException ex) {
                log.warn("Failed recovery dispatch attempt for order {}: {}", orderId, ex.getMessage());
            }
        }
        return processed;
    }
}

