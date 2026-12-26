package com.tomato.dispatch;

/**
 * Durable workflow state of automatic rider dispatch for a single order
 * (matches {@code dispatch_jobs.status} CHECK constraint in {@code V3__dispatch_tracking.sql}).
 */
public enum DispatchJobStatus {
    PENDING,
    OFFERED,
    ASSIGNED,
    WAITING_FOR_RIDER,
    CANCELLED,
    FAILED
}

