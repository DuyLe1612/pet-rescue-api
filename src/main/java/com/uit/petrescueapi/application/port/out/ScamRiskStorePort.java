package com.uit.petrescueapi.application.port.out;

import com.uit.petrescueapi.application.dto.scam.PostRiskDto;
import com.uit.petrescueapi.application.dto.scam.ScamRiskMetricsDto;
import com.uit.petrescueapi.domain.valueobject.ScamReviewStatus;
import com.uit.petrescueapi.domain.valueobject.ScamRiskLevel;
import com.uit.petrescueapi.domain.valueobject.ScamSignal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Scam risk of posts, stored on the post document (MongoDB). */
public interface ScamRiskStorePort {

    /** What the assessment needs to know about a post; empty when it does not exist or was deleted. */
    Optional<Subject> findSubject(UUID postId);

    void save(UUID postId, Assessment assessment);

    void review(UUID postId, Review review);

    Optional<PostRiskDto> find(UUID postId);

    /**
     * Posts at one of {@code levels}, newest assessment first. {@code reviewed} false: only posts no
     * admin has decided on yet (the queue); true: only decided ones (the history).
     */
    Page<PostRiskDto> findByLevel(Set<ScamRiskLevel> levels, boolean reviewed, Pageable pageable);

    /** Live posts never assessed (made before this feature, or loaded straight into the database). */
    List<UUID> findUnassessed(int limit);

    ScamRiskMetricsDto metrics();

    /**
     * @param aiSignals   scam signals from the latest AI reading; empty if it saw none, null if the AI has not
     *                    read the post for scam signs
     * @param review      the admin decision, if any
     * @param contentHash the hash the risk was last computed for: a decision only holds for that content
     */
    record Subject(UUID postId, UUID authorId, String content, List<UUID> mediaIds, List<ScamSignal> aiSignals,
                   Review review, String contentHash) {
    }

    record Review(ScamReviewStatus status, UUID by, LocalDateTime at, String note) {
    }

    /** {@code review} is kept from before when the content did not change, else null. */
    record Assessment(ScamRiskLevel level, double score, boolean paymentNotice, List<ScamSignal> signals,
                      String contentHash, LocalDateTime assessedAt, Review review) {
    }
}
