package com.uit.petrescueapi.application.dto.scam;

import java.util.Map;

/**
 * How the scam check does in production: posts per level, and what admins decided on flagged posts.
 * {@code reviewedPrecision} = confirmed / (confirmed + cleared), the share of flags admins agreed with;
 * null until something was reviewed.
 */
public record ScamRiskMetricsDto(
        long assessed,
        Map<String, Long> byLevel,
        long withPaymentNotice,
        long awaitingReview,
        long cleared,
        long confirmed,
        Double reviewedPrecision,
        Map<String, Long> bySignal) {
}
