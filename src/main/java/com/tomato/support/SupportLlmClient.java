package com.tomato.support;

import com.tomato.support.dto.SupportFactsResponse;

import java.util.Optional;

/**
 * Pluggable LLM seam for M7 AI Customer Support.
 *
 * <p>Implementations receive ONLY the privacy-safe, single-order {@link SupportFactsResponse}
 * fetched after ownership verification. Implementations must never execute SQL or mutate state,
 * and must return {@link Optional#empty()} on disabled config, timeouts, errors, or invalid output
 * so callers fall back cleanly to {@link GroundedSupportResponder}.
 */
public interface SupportLlmClient {

    boolean isEnabled();

    Optional<String> generateGroundedAnswer(String question, String intent, SupportFactsResponse facts);
}

