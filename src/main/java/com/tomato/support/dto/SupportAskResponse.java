package com.tomato.support.dto;

/**
 * Response body returned by {@code POST /api/support/ask}.
 *
 * <p>Includes {@code facts} so callers and evaluators can verify every claim in {@code answer}
 * against authoritative PostgreSQL and Redis state.
 */
public record SupportAskResponse(
        String answer,
        boolean grounded,
        String responseMode,
        String questionIntent,
        SupportFactsResponse facts
) {
    public static final String MODE_FALLBACK = "grounded-fallback";
    public static final String MODE_LLM = "llm";
}

