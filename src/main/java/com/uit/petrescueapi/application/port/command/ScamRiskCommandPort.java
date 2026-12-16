package com.uit.petrescueapi.application.port.command;

import com.uit.petrescueapi.application.dto.scam.PostRiskDto;
import com.uit.petrescueapi.application.dto.scam.ScamReviewRequestDto;
import com.uit.petrescueapi.application.dto.scam.ScamRiskMetricsDto;
import com.uit.petrescueapi.domain.valueobject.ScamRiskLevel;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.Set;
import java.util.UUID;

/** Scam risk of posts: assessed automatically, decided by admins. Never removes a post on its own. */
public interface ScamRiskCommandPort {

    /** (Re)computes the risk of one post from its text, the AI reading, its photos and its author. */
    void assess(UUID postId);

    /** Assesses up to {@code limit} posts that never were and hashes photos that have no hash yet. */
    int backfill(int limit);

    PostRiskDto get(UUID postId);

    Page<PostRiskDto> list(Set<ScamRiskLevel> levels, boolean reviewed, Pageable pageable);

    /** CLEARED hides the reader notice; CONFIRMED removes the post and tells the author. */
    PostRiskDto review(UUID postId, ScamReviewRequestDto request, UUID adminId);

    ScamRiskMetricsDto metrics();
}
