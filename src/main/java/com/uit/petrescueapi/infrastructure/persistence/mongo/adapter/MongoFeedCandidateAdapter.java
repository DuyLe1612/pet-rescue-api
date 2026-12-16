package com.uit.petrescueapi.infrastructure.persistence.mongo.adapter;

import com.uit.petrescueapi.application.port.out.FeedCandidatePort;
import com.uit.petrescueapi.application.service.feed.FeedRanker.Candidate;
import com.uit.petrescueapi.infrastructure.persistence.mongo.document.LikeDocuments.PostLikeDocument;
import com.uit.petrescueapi.infrastructure.persistence.mongo.document.PostDocument;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

@Component
@RequiredArgsConstructor
public class MongoFeedCandidateAdapter implements FeedCandidatePort {

    private static final Set<String> OPEN_CASE = Set.of("REPORTED", "IN_PROGRESS");
    private static final Set<String> FLAGGED = Set.of("MEDIUM", "HIGH");

    private final MongoTemplate mongo;

    @Override
    public List<Candidate> recent(LocalDateTime since, int limit) {
        Query q = query(where("deleted").is(false).and("createdAt").gte(since))
                .with(Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("_id")))
                .limit(limit);
        q.fields().include("author.userId", "createdAt", "facets", "stats", "rescueCase.status", "risk.level",
                "risk.score", "risk.review.status");
        return mongo.find(q, PostDocument.class).stream().map(MongoFeedCandidateAdapter::candidate).toList();
    }

    private static Candidate candidate(PostDocument d) {
        PostDocument.FacetsDocument f = d.getFacets();
        boolean openCase = d.getRescueCase() != null && OPEN_CASE.contains(d.getRescueCase().getStatus());
        boolean needsHelp = openCase || (f != null && Boolean.TRUE.equals(f.getNeedsRescue()));
        return new Candidate(d.getId(), d.getAuthor() == null ? null : d.getAuthor().getUserId(), d.getCreatedAt(),
                f == null ? null : f.getCategory(), f == null ? null : f.getSpecies(), f == null ? null : f.getProvince(),
                needsHelp, d.getStats() == null ? 0 : d.getStats().getLikes(),
                d.getStats() == null ? 0 : d.getStats().getComments(), scamRisk(d.getRisk()));
    }

    /** Only an open flag demotes: a LOW post (e.g. a centre's fundraiser) or a cleared one does not. */
    private static double scamRisk(PostDocument.RiskDocument risk) {
        if (risk == null || !FLAGGED.contains(risk.getLevel()) || risk.getReview() != null) {
            return 0;
        }
        return risk.getScore();
    }

    @Override
    public LikedTopics likedTopics(UUID viewerId, int limit) {
        if (viewerId == null) {
            return LikedTopics.NONE;
        }
        Query likes = query(where("_id.userId").is(viewerId)).with(Sort.by(Sort.Order.desc("createdAt"))).limit(limit);
        List<UUID> postIds = mongo.find(likes, PostLikeDocument.class).stream().map(l -> l.getId().getPostId()).toList();
        if (postIds.isEmpty()) {
            return LikedTopics.NONE;
        }
        Query liked = query(where("_id").in(postIds));
        liked.fields().include("facets.category", "facets.species");
        Map<String, Integer> categories = new HashMap<>();
        Map<String, Integer> species = new HashMap<>();
        for (PostDocument d : mongo.find(liked, PostDocument.class)) {
            if (d.getFacets() == null) continue;
            if (d.getFacets().getCategory() != null) categories.merge(d.getFacets().getCategory(), 1, Integer::sum);
            if (d.getFacets().getSpecies() != null) species.merge(d.getFacets().getSpecies(), 1, Integer::sum);
        }
        return new LikedTopics(categories, species);
    }
}
