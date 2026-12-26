package com.tomato.support;

import com.tomato.auth.SecurityUtils;
import com.tomato.auth.TomatoUserDetails;
import com.tomato.support.dto.SupportAskRequest;
import com.tomato.support.dto.SupportAskResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoint for M7: AI-Powered Customer Support.
 *
 * <p>Strictly restricted to the owning {@code CUSTOMER} and {@code ADMIN}.
 */
@RestController
@RequestMapping("/api/support")
public class SupportController {

    private final SupportService supportService;

    public SupportController(SupportService supportService) {
        this.supportService = supportService;
    }

    /**
     * Mandatory M7 endpoint: answers natural-language questions about an authorized order
     * strictly using verified PostgreSQL and Redis backend facts.
     */
    @PostMapping("/ask")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    public SupportAskResponse ask(@Valid @RequestBody SupportAskRequest request) {
        TomatoUserDetails caller = SecurityUtils.getCurrentUser();
        return supportService.ask(request, caller);
    }
}

