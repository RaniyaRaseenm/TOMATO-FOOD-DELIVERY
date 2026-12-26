package com.tomato.tracking;

import com.tomato.order.OrderStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.OptionalDouble;

/**
 * Configurable Haversine-based ETA estimator for M5 order tracking.
 *
 * <p><strong>Limitation:</strong> Haversine computes straight-line great-circle distance adjusted
 * by a configurable {@code roadDistanceFactor} and {@code averageSpeedKmh}. It does not model
 * turn-by-turn road networks or live traffic congestion. Never fabricates ETAs when coordinates
 * are missing/invalid or when the assigned rider is offline.
 */
@Component
public class EtaCalculator {

    private static final double EARTH_RADIUS_KM = 6371.0;

    private final double averageSpeedKmh;
    private final double roadDistanceFactor;
    private final int pickupBufferMinutes;

    @Autowired
    public EtaCalculator(
            @Value("${tomato.tracking.average-speed-kmh:25.0}") double averageSpeedKmh,
            @Value("${tomato.tracking.road-distance-factor:1.3}") double roadDistanceFactor,
            @Value("${tomato.tracking.pickup-buffer-minutes:3}") int pickupBufferMinutes) {
        this.averageSpeedKmh = averageSpeedKmh > 0 ? averageSpeedKmh : 25.0;
        this.roadDistanceFactor = roadDistanceFactor >= 1.0 ? roadDistanceFactor : 1.0;
        this.pickupBufferMinutes = Math.max(pickupBufferMinutes, 0);
    }

    /**
     * Computes great-circle distance in kilometers using the Haversine formula.
     * Returns empty if any coordinate is null, non-finite, or outside WGS84 bounds.
     */
    public static OptionalDouble haversineDistanceKm(Double lat1, Double lng1, Double lat2, Double lng2) {
        if (!isValidCoordinate(lat1, lng1) || !isValidCoordinate(lat2, lng2)) {
            return OptionalDouble.empty();
        }
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double rLat1 = Math.toRadians(lat1);
        double rLat2 = Math.toRadians(lat2);

        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(rLat1) * Math.cos(rLat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
        return OptionalDouble.of(EARTH_RADIUS_KM * c);
    }

    public static boolean isValidCoordinate(Double lat, Double lng) {
        return lat != null && lng != null
                && Double.isFinite(lat) && Double.isFinite(lng)
                && lat >= -90.0 && lat <= 90.0
                && lng >= -180.0 && lng <= 180.0;
    }

    /**
     * Estimates arrival minutes and timestamp based on authoritative order state and live rider position.
     */
    public EtaEstimate estimate(
            OrderStatus status,
            boolean riderAssigned,
            boolean riderLive,
            Double riderLat,
            Double riderLng,
            Double restaurantLat,
            Double restaurantLng,
            Double deliveryLat,
            Double deliveryLng,
            Instant referenceTime) {
        if (status == null || referenceTime == null) {
            return EtaEstimate.unavailable();
        }
        if (status == OrderStatus.DELIVERED) {
            return new EtaEstimate(0, referenceTime);
        }
        if (status == OrderStatus.CANCELLED || status == OrderStatus.PLACED || status == OrderStatus.ACCEPTED) {
            return EtaEstimate.unavailable();
        }
        if (!riderAssigned || !riderLive || !isValidCoordinate(riderLat, riderLng)) {
            return EtaEstimate.unavailable();
        }

        double speedKmPerMin = averageSpeedKmh / 60.0;

        if (status == OrderStatus.PICKED_UP) {
            OptionalDouble toCustomer = haversineDistanceKm(riderLat, riderLng, deliveryLat, deliveryLng);
            if (toCustomer.isEmpty()) {
                return EtaEstimate.unavailable();
            }
            double adjustedKm = toCustomer.getAsDouble() * roadDistanceFactor;
            int minutes = Math.max(1, (int) Math.ceil(adjustedKm / speedKmPerMin));
            return new EtaEstimate(minutes, referenceTime.plusSeconds(minutes * 60L));
        }

        if (status == OrderStatus.READY) {
            OptionalDouble toRestaurant = haversineDistanceKm(riderLat, riderLng, restaurantLat, restaurantLng);
            OptionalDouble toCustomer = haversineDistanceKm(restaurantLat, restaurantLng, deliveryLat, deliveryLng);
            if (toRestaurant.isEmpty() || toCustomer.isEmpty()) {
                return EtaEstimate.unavailable();
            }
            double adjustedKm = (toRestaurant.getAsDouble() + toCustomer.getAsDouble()) * roadDistanceFactor;
            int travelMinutes = Math.max(1, (int) Math.ceil(adjustedKm / speedKmPerMin));
            int totalMinutes = travelMinutes + pickupBufferMinutes;
            return new EtaEstimate(totalMinutes, referenceTime.plusSeconds(totalMinutes * 60L));
        }

        return EtaEstimate.unavailable();
    }

    public record EtaEstimate(Integer minutes, Instant estimatedArrivalAt) {
        public static EtaEstimate unavailable() {
            return new EtaEstimate(null, null);
        }
    }
}

