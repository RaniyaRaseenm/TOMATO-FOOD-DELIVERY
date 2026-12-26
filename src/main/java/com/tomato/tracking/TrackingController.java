package com.tomato.tracking;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.tracking.dto.TrackingSnapshotResponse;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

/**
 * REST and SSE endpoints for M5: Real-Time Order Tracking & ETA.
 *
 * <p>Restricted to the owning {@code CUSTOMER} and {@code ADMIN}.
 */
@RestController
@RequestMapping("/api/orders")
public class TrackingController {

    private final TrackingService trackingService;

    public TrackingController(TrackingService trackingService) {
        this.trackingService = trackingService;
    }

    /**
     * Mandatory M5 endpoint: live Server-Sent Events stream for rider location, order status, and ETA.
     */
    @GetMapping(value = "/{orderId}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    public SseEmitter streamTracking(@PathVariable UUID orderId) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return trackingService.subscribe(orderId, caller);
    }

    /**
     * Companion JSON snapshot endpoint returning the latest authoritative tracking state.
     */
    @GetMapping("/{orderId}/track/snapshot")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    public TrackingSnapshotResponse getTrackingSnapshot(@PathVariable UUID orderId) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return trackingService.getTrackingSnapshot(orderId, caller);
    }
}

