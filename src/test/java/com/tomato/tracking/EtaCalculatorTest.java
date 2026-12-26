package com.tomato.tracking;

import com.tomato.order.OrderStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.OptionalDouble;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link EtaCalculator} covering Haversine distance, coordinate validation,
 * status-aware ETA rules, offline riders, and missing/invalid inputs.
 */
class EtaCalculatorTest {

    private static final Instant NOW = Instant.parse("2026-12-24T05:00:00Z");
    private final EtaCalculator calculator = new EtaCalculator(25.0, 1.3, 3);

    @Test
    void haversineComputesKnownBangaloreDistanceAndRejectsInvalidCoordinates() {
        // MG Road (12.9716, 77.5946) -> Indiranagar (12.9784, 77.6408) ≈ 5.06 km
        OptionalDouble dist = EtaCalculator.haversineDistanceKm(12.9716, 77.5946, 12.9784, 77.6408);
        assertThat(dist).isPresent();
        assertThat(dist.getAsDouble()).isBetween(4.9, 5.2);

        // Zero distance for identical points
        OptionalDouble same = EtaCalculator.haversineDistanceKm(12.97, 77.59, 12.97, 77.59);
        assertThat(same.orElse(-1)).isEqualTo(0.0);

        // Invalid / missing / non-finite coordinates
        assertThat(EtaCalculator.haversineDistanceKm(null, 77.59, 12.97, 77.59)).isEmpty();
        assertThat(EtaCalculator.haversineDistanceKm(Double.NaN, 77.59, 12.97, 77.59)).isEmpty();
        assertThat(EtaCalculator.haversineDistanceKm(Double.POSITIVE_INFINITY, 77.59, 12.97, 77.59)).isEmpty();
        assertThat(EtaCalculator.haversineDistanceKm(95.0, 77.59, 12.97, 77.59)).isEmpty();
        assertThat(EtaCalculator.haversineDistanceKm(12.97, 181.0, 12.97, 77.59)).isEmpty();
    }

    @Test
    void computesPickedUpAndReadyEtasUsingRoadFactorSpeedAndPickupBuffer() {
        // ~5.06 km * 1.3 = 6.58 km / (25/60 km/min = 0.4167) = 15.79 -> ceil = 16 min
        EtaCalculator.EtaEstimate pickedUp = calculator.estimate(
                OrderStatus.PICKED_UP, true, true,
                12.9716, 77.5946,
                12.9716, 77.5946,
                12.9784, 77.6408, NOW);
        assertThat(pickedUp.minutes()).isEqualTo(16);
        assertThat(pickedUp.estimatedArrivalAt()).isEqualTo(NOW.plusSeconds(16 * 60L));

        // READY includes rider->restaurant + restaurant->customer + 3 min pickup buffer
        EtaCalculator.EtaEstimate ready = calculator.estimate(
                OrderStatus.READY, true, true,
                12.9750, 77.5980,
                12.9716, 77.5946,
                12.9784, 77.6408, NOW);
        assertThat(ready.minutes()).isGreaterThan(pickedUp.minutes() + 3);
        assertThat(ready.estimatedArrivalAt()).isEqualTo(NOW.plusSeconds(ready.minutes() * 60L));
    }

    @Test
    void returnsZeroForDeliveredAndNullForCancelledUnassignedOfflineOrEarlyStates() {
        EtaCalculator.EtaEstimate delivered = calculator.estimate(
                OrderStatus.DELIVERED, true, false, null, null, null, null, null, null, NOW);
        assertThat(delivered.minutes()).isZero();
        assertThat(delivered.estimatedArrivalAt()).isEqualTo(NOW);

        assertThat(calculator.estimate(OrderStatus.CANCELLED, true, true, 12.97, 77.59, 12.97, 77.59, 12.98, 77.60, NOW)
                .minutes()).isNull();
        assertThat(calculator.estimate(OrderStatus.PLACED, false, false, null, null, 12.97, 77.59, 12.98, 77.60, NOW)
                .minutes()).isNull();
        assertThat(calculator.estimate(OrderStatus.ACCEPTED, false, false, null, null, 12.97, 77.59, 12.98, 77.60, NOW)
                .minutes()).isNull();
        assertThat(calculator.estimate(OrderStatus.READY, false, false, null, null, 12.97, 77.59, 12.98, 77.60, NOW)
                .minutes()).isNull();
        // Offline rider never produces fabricated ETA
        assertThat(calculator.estimate(OrderStatus.PICKED_UP, true, false, 12.97, 77.59, 12.97, 77.59, 12.98, 77.60, NOW)
                .minutes()).isNull();
        // Missing rider coordinates never produce fabricated ETA
        assertThat(calculator.estimate(OrderStatus.PICKED_UP, true, true, null, 77.59, 12.97, 77.59, 12.98, 77.60, NOW)
                .minutes()).isNull();
    }
}

