package com.uit.petrescueapi.application.dto.scam;

import com.uit.petrescueapi.domain.valueobject.ScamReviewStatus;
import com.uit.petrescueapi.domain.valueobject.ScamRiskLevel;
import com.uit.petrescueapi.domain.valueobject.ScamSignal;
import com.uit.petrescueapi.domain.valueobject.ScamSignalType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** A post's scam risk as an admin reviews it: the post, the score, and every reason with its evidence. */
public record PostRiskDto(
        UUID postId,
        UUID authorId,
        String authorName,
        String content,
        List<String> imageUrls,
        LocalDateTime postCreatedAt,
        boolean postDeleted,
        ScamRiskLevel level,
        double score,
        boolean paymentNotice,
        List<Signal> signals,
        LocalDateTime assessedAt,
        ScamReviewStatus reviewStatus,
        UUID reviewedBy,
        LocalDateTime reviewedAt,
        String reviewNote) {

    public record Signal(ScamSignalType type, ScamSignal.Source source, double weight, String evidence) {

        public static Signal of(ScamSignal s) {
            return new Signal(s.type(), s.source(), s.weight(), s.evidence());
        }
    }
}
