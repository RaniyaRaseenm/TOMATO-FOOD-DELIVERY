package com.tomato.dispatch;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.dispatch.dto.DispatchOfferResponse;
import com.tomato.dispatch.dto.OrderDispatchSummaryResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * REST endpoints for M4: Automatic Rider Dispatch.
 *
 * <p>All rider endpoints resolve identity strictly from the authenticated JWT user ID.
 */
@RestController
@RequestMapping("/api")
public class DispatchController {

    private final DispatchOfferService offerService;

    public DispatchController(DispatchOfferService offerService) {
        this.offerService = offerService;
    }

    @GetMapping("/riders/offers")
    @PreAuthorize("hasRole('RIDER')")
    public List<DispatchOfferResponse> listMyOffers(
            @RequestParam(required = false) DispatchOfferStatus status) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return offerService.listMyOffers(status, caller);
    }

    @GetMapping("/offers/{offerId}")
    @PreAuthorize("hasAnyRole('RIDER', 'ADMIN')")
    public DispatchOfferResponse getOffer(@PathVariable UUID offerId) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return offerService.getOffer(offerId, caller);
    }

    @PostMapping("/offers/{offerId}/accept")
    @PreAuthorize("hasRole('RIDER')")
    public DispatchOfferResponse acceptOffer(@PathVariable UUID offerId) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return offerService.acceptOffer(offerId, caller);
    }

    @PostMapping("/offers/{offerId}/reject")
    @PreAuthorize("hasRole('RIDER')")
    public DispatchOfferResponse rejectOffer(@PathVariable UUID offerId) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return offerService.rejectOffer(offerId, caller);
    }

    @GetMapping("/orders/{id}/dispatch-offers")
    @PreAuthorize("hasAnyRole('RESTAURANT', 'ADMIN')")
    public OrderDispatchSummaryResponse getOrderDispatchSummary(@PathVariable UUID id) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return offerService.getOrderDispatchSummary(id, caller);
    }
}

