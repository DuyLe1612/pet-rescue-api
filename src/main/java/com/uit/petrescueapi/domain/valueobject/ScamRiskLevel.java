package com.uit.petrescueapi.domain.valueobject;

/** How likely a post is a scam, from the combined score. MEDIUM and HIGH go to the admin queue. */
public enum ScamRiskLevel {
    LOW, MEDIUM, HIGH;

    public static final double MEDIUM_FROM = 0.40;
    public static final double HIGH_FROM = 0.70;

    public static ScamRiskLevel of(double score) {
        if (score >= HIGH_FROM) return HIGH;
        if (score >= MEDIUM_FROM) return MEDIUM;
        return LOW;
    }
}
