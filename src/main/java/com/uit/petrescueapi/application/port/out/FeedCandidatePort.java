package com.uit.petrescueapi.application.port.out;

import com.uit.petrescueapi.application.service.feed.FeedRanker.Candidate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What the "for you" feed ranks: recent live posts, and what a viewer has liked. */
public interface FeedCandidatePort {

    /**
     * Live posts created since {@code since}, newest first, at most {@code limit}. Topic, species and
     * province come from the author's confirmed labels only; scam risk is the score of a MEDIUM or HIGH
     * post no admin has cleared, else 0.
     */
    List<Candidate> recent(LocalDateTime since, int limit);

    /** Category and species counts over the viewer's latest {@code limit} likes. */
    LikedTopics likedTopics(UUID viewerId, int limit);

    record LikedTopics(Map<String, Integer> categories, Map<String, Integer> species) {
        public static final LikedTopics NONE = new LikedTopics(Map.of(), Map.of());
    }
}
