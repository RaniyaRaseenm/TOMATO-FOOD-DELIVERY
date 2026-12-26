package com.tomato.dispatch.dto;

import com.tomato.dispatch.DispatchJob;
import com.tomato.dispatch.DispatchJobStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Summary of an order's durable dispatch workflow state ({@code dispatch_jobs}).
 */
public record DispatchJobResponse(
        UUID jobId,
        UUID orderId,
        DispatchJobStatus status,
        int attemptCount,
        double currentRadiusKm,
        String lastError,
        Instant nextAttemptAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static DispatchJobResponse from(DispatchJob job) {
        return new DispatchJobResponse(
                job.getId(),
                job.getOrderId(),
                job.getStatus(),
                job.getAttemptCount(),
                job.getCurrentRadiusKm(),
                job.getLastError(),
                job.getNextAttemptAt(),
                job.getCreatedAt(),
                job.getUpdatedAt()
        );
    }
}

