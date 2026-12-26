package com.tomato.rider;

/**
 * Availability state stored in {@code riders.availability_status} (matches Flyway CHECK constraint).
 */
public enum RiderAvailabilityStatus {
    AVAILABLE,
    BUSY,
    OFFLINE
}

