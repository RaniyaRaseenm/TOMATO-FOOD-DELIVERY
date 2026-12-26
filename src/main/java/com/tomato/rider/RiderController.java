package com.tomato.rider;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.rider.dto.AvailabilityUpdateRequest;
import com.tomato.rider.dto.LocationUpdateRequest;
import com.tomato.rider.dto.NearbyRiderResponse;
import com.tomato.rider.dto.RiderProfileResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST endpoints for M3: Rider Location Management.
 *
 * <p>All rider self-service endpoints derive the rider profile strictly from the JWT user ID,
 * never trusting a caller-supplied {@code riderId}.
 */
@RestController
@RequestMapping("/api/riders")
public class RiderController {

    private final RiderService riderService;

    public RiderController(RiderService riderService) {
        this.riderService = riderService;
    }

    @PostMapping("/location")
    @PreAuthorize("hasRole('RIDER')")
    public RiderProfileResponse updateLocation(@Valid @RequestBody LocationUpdateRequest request) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return riderService.updateLocation(request.latitude(), request.longitude(), caller);
    }

    @PatchMapping("/availability")
    @PreAuthorize("hasRole('RIDER')")
    public RiderProfileResponse updateAvailability(@Valid @RequestBody AvailabilityUpdateRequest request) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return riderService.updateAvailability(request.online(), caller);
    }

    @GetMapping("/me")
    @PreAuthorize("hasRole('RIDER')")
    public RiderProfileResponse getMyProfile() {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return riderService.getMyProfile(caller);
    }

    @GetMapping("/nearby")
    @PreAuthorize("hasRole('ADMIN')")
    public List<NearbyRiderResponse> findNearbyRiders(
            @RequestParam double latitude,
            @RequestParam double longitude,
            @RequestParam(defaultValue = "5.0") double radiusKm,
            @RequestParam(defaultValue = "10") int limit,
            @RequestParam(defaultValue = "true") boolean availableOnly) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return riderService.findNearbyRiders(latitude, longitude, radiusKm, limit, availableOnly, caller);
    }
}
