package com.uit.petrescueapi.application.service.feed;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Orders community posts by how relevant they are to one viewer, then spreads topics and authors (MMR).
 *
 * <p>Relevance is a weighted sum of five features in [0, 1]: recency (half-life decay), engagement
 * (log of likes and comments, relative to the pool), nearby (same province), interest (categories and
 * species of posts the viewer liked) and needs help (an open rescue case). A post an admin has not
 * cleared of scam risk is demoted: relevance × (1 − risk). Pure and deterministic: the offline
 * evaluation runs the same code as the API.
 */
public final class FeedRanker {

    /** One post as the ranker sees it. {@code scamRisk} is 0 unless the post is flagged and not cleared. */
    public record Candidate(UUID postId, UUID authorId, LocalDateTime createdAt, String category, String species,
                            String province, boolean needsHelp, int likes, int comments, double scamRisk) {
    }

    /**
     * The viewer: province from the profile, affinities from the posts they liked (counts per
     * category and species; any scale). Anonymous viewers have neither.
     */
    public record Viewer(String province, Map<String, Integer> likedCategories, Map<String, Integer> likedSpecies) {
        public static final Viewer ANONYMOUS = new Viewer(null, Map.of(), Map.of());

        public Viewer {
            likedCategories = likedCategories == null ? Map.of() : Map.copyOf(likedCategories);
            likedSpecies = likedSpecies == null ? Map.of() : Map.copyOf(likedSpecies);
        }
    }

    /** Why a post is shown, in this order of priority (personal reasons before generic ones); at most two. */
    public enum Reason { NEEDS_HELP, LIKE_YOUR_LIKES, NEAR_YOU, POPULAR, NEW }

    public record Ranked(Candidate post, double score, List<Reason> reasons) {
    }

    /**
     * @param halfLifeHours age at which recency is worth half
     * @param diversity     MMR weight of "not like the posts above" (0 = pure relevance)
     * @param scamDemotion  false only to measure what the demotion buys
     */
    public record Weights(double recency, double engagement, double nearby, double interest, double needsHelp,
                          double halfLifeHours, double diversity, boolean scamDemotion) {
        public static final Weights DEFAULT = new Weights(0.30, 0.15, 0.20, 0.25, 0.10, 72, 0.25, true);

        public Weights withDiversity(double value) {
            return new Weights(recency, engagement, nearby, interest, needsHelp, halfLifeHours, value, scamDemotion);
        }

        public Weights withoutScamDemotion() {
            return new Weights(recency, engagement, nearby, interest, needsHelp, halfLifeHours, diversity, false);
        }
    }

    private final Weights weights;

    public FeedRanker() {
        this(Weights.DEFAULT);
    }

    public FeedRanker(Weights weights) {
        this.weights = weights;
    }

    /** The best {@code limit} posts for the viewer, in display order. */
    public List<Ranked> rank(List<Candidate> pool, Viewer viewer, LocalDateTime now, int limit) {
        if (pool.isEmpty() || limit <= 0) {
            return List.of();
        }
        double maxEngagement = pool.stream().mapToDouble(FeedRanker::engagementRaw).max().orElse(0);
        int maxCategory = viewer.likedCategories().values().stream().mapToInt(Integer::intValue).max().orElse(0);
        int maxSpecies = viewer.likedSpecies().values().stream().mapToInt(Integer::intValue).max().orElse(0);

        List<Scored> scored = new ArrayList<>(pool.size());
        for (Candidate c : pool) {
            double ageHours = Math.max(0, Duration.between(c.createdAt(), now).toMinutes() / 60.0);
            double recency = Math.pow(0.5, ageHours / weights.halfLifeHours());
            double engagement = maxEngagement == 0 ? 0 : engagementRaw(c) / maxEngagement;
            double nearby = viewer.province() != null && viewer.province().equals(c.province()) ? 1 : 0;
            double interest = 0.6 * share(viewer.likedCategories(), c.category(), maxCategory)
                    + 0.4 * share(viewer.likedSpecies(), c.species(), maxSpecies);
            double help = c.needsHelp() ? 1 : 0;

            double relevance = weights.recency() * recency + weights.engagement() * engagement
                    + weights.nearby() * nearby + weights.interest() * interest + weights.needsHelp() * help;
            if (weights.scamDemotion()) {
                relevance *= 1 - clamp(c.scamRisk());
            }
            EnumSet<Reason> reasons = EnumSet.noneOf(Reason.class);
            if (help > 0) reasons.add(Reason.NEEDS_HELP);
            if (interest >= 0.5) reasons.add(Reason.LIKE_YOUR_LIKES);
            if (nearby > 0) reasons.add(Reason.NEAR_YOU);
            if (engagement >= 0.6) reasons.add(Reason.POPULAR);
            if (ageHours < 24) reasons.add(Reason.NEW);
            scored.add(new Scored(c, relevance, reasons.stream().limit(2).toList()));
        }
        // ties: newer first, then id, so a page never reorders between calls
        scored.sort(Comparator.comparingDouble(Scored::relevance).reversed()
                .thenComparing(s -> s.post().createdAt(), Comparator.reverseOrder())
                .thenComparing(s -> s.post().postId()));
        return diversify(scored, Math.min(limit, scored.size()));
    }

    /**
     * Greedy MMR: each slot takes the post with the best relevance × (1 − diversity × likeness), where
     * likeness is its closeness to the most similar post already placed above it.
     */
    private List<Ranked> diversify(List<Scored> sorted, int limit) {
        List<Ranked> out = new ArrayList<>(limit);
        List<Scored> left = new ArrayList<>(sorted);
        while (out.size() < limit && !left.isEmpty()) {
            int best = 0;
            double bestValue = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < left.size(); i++) {
                Scored s = left.get(i);
                double likeness = 0;
                for (Ranked r : out) {
                    likeness = Math.max(likeness, likeness(s.post(), r.post()));
                }
                double value = s.relevance() * (1 - weights.diversity() * likeness);
                if (value > bestValue) {
                    bestValue = value;
                    best = i;
                }
            }
            Scored pick = left.remove(best);
            out.add(new Ranked(pick.post(), round(pick.relevance()), pick.reasons()));
        }
        return out;
    }

    /** 0..1: same author counts most, then same topic, then same species. */
    static double likeness(Candidate a, Candidate b) {
        double v = 0;
        if (a.authorId() != null && a.authorId().equals(b.authorId())) v += 0.5;
        if (a.category() != null && a.category().equals(b.category())) v += 0.3;
        if (a.species() != null && a.species().equals(b.species())) v += 0.2;
        return v;
    }

    private static double engagementRaw(Candidate c) {
        return Math.log1p(Math.max(0, c.likes()) + 2.0 * Math.max(0, c.comments()));
    }

    private static double share(Map<String, Integer> counts, String key, int max) {
        if (key == null || max == 0) {
            return 0;
        }
        return Objects.requireNonNullElse(counts.get(key), 0) / (double) max;
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }

    private static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }

    private record Scored(Candidate post, double relevance, List<Reason> reasons) {
    }
}
