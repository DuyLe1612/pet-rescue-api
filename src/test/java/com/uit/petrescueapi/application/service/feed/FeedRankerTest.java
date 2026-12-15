package com.uit.petrescueapi.application.service.feed;

import com.uit.petrescueapi.application.service.feed.FeedRanker.Candidate;
import com.uit.petrescueapi.application.service.feed.FeedRanker.Reason;
import com.uit.petrescueapi.application.service.feed.FeedRanker.Viewer;
import com.uit.petrescueapi.application.service.feed.FeedRanker.Weights;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class FeedRankerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 15, 12, 0);
    private static final String HCM = "Thành phố Hồ Chí Minh";
    private static final String HN = "Thành phố Hà Nội";

    private static int seq;

    private static Candidate post(int hoursAgo, String category, String species, String province, boolean help,
                                  int likes, double risk) {
        return new Candidate(new UUID(0, ++seq), UUID.randomUUID(), NOW.minusHours(hoursAgo), category, species,
                province, help, likes, 0, risk);
    }

    private static List<Candidate> order(List<FeedRanker.Ranked> ranked) {
        return ranked.stream().map(FeedRanker.Ranked::post).toList();
    }

    @Test
    void anAnonymousViewerSeesActiveAndNewPostsFirst() {
        Candidate old = post(200, "GENERAL", "Dog", HCM, false, 0, 0);
        Candidate fresh = post(2, "GENERAL", "Cat", HN, false, 0, 0);
        Candidate popular = post(30, "ADOPTION", "Dog", HN, false, 40, 0);

        var ranked = new FeedRanker().rank(List.of(old, fresh, popular), Viewer.ANONYMOUS, NOW, 3);

        assertThat(order(ranked)).containsExactly(popular, fresh, old);
        assertThat(ranked.get(0).reasons()).containsExactly(Reason.POPULAR);
        assertThat(ranked.get(1).reasons()).containsExactly(Reason.NEW);
        assertThat(ranked.get(2).reasons()).isEmpty();
    }

    @Test
    void placeAndLikesLiftWhatTheViewerCaresAbout() {
        Candidate farDog = post(5, "GENERAL", "Dog", HN, false, 3, 0);
        Candidate nearCatAdoption = post(10, "ADOPTION", "Cat", HCM, false, 3, 0);
        Viewer viewer = new Viewer(HCM, Map.of("ADOPTION", 4, "GENERAL", 1), Map.of("Cat", 5));

        var ranked = new FeedRanker().rank(List.of(farDog, nearCatAdoption), viewer, NOW, 2);

        assertThat(order(ranked)).containsExactly(nearCatAdoption, farDog);
        assertThat(ranked.get(0).reasons()).containsExactly(Reason.LIKE_YOUR_LIKES, Reason.NEAR_YOU);
    }

    @Test
    void anOpenRescueCaseOutranksAnEqualPost() {
        Candidate plain = post(6, "RESCUE", "Dog", HCM, false, 2, 0);
        Candidate needsHelp = post(6, "RESCUE", "Dog", HCM, true, 2, 0);

        var ranked = new FeedRanker().rank(List.of(plain, needsHelp), new Viewer(HCM, null, null), NOW, 2);

        assertThat(order(ranked)).containsExactly(needsHelp, plain);
        assertThat(ranked.get(0).reasons().get(0)).isEqualTo(Reason.NEEDS_HELP);
    }

    @Test
    void aFlaggedPostIsDemotedByItsRisk() {
        Candidate scam = post(1, "ADOPTION", "Dog", HCM, false, 10, 0.8);
        Candidate honest = post(20, "ADOPTION", "Dog", HCM, false, 2, 0);
        Viewer viewer = new Viewer(HCM, Map.of("ADOPTION", 1), Map.of("Dog", 1));

        var demoted = new FeedRanker().rank(List.of(scam, honest), viewer, NOW, 2);
        var plain = new FeedRanker(Weights.DEFAULT.withoutScamDemotion()).rank(List.of(scam, honest), viewer, NOW, 2);

        assertThat(order(demoted)).containsExactly(honest, scam);
        assertThat(order(plain)).containsExactly(scam, honest);
    }

    @Test
    void diversitySpreadsOneAuthorsPosts() {
        UUID author = UUID.randomUUID();
        Candidate a1 = new Candidate(new UUID(1, 1), author, NOW.minusHours(1), "ADOPTION", "Cat", HCM, false, 5, 0, 0);
        Candidate a2 = new Candidate(new UUID(1, 2), author, NOW.minusHours(2), "ADOPTION", "Cat", HCM, false, 5, 0, 0);
        Candidate other = new Candidate(new UUID(1, 3), UUID.randomUUID(), NOW.minusHours(4), "LOST", "Dog", HCM, false, 5, 0, 0);
        Viewer viewer = new Viewer(HCM, null, null);

        var mixed = new FeedRanker().rank(List.of(a1, a2, other), viewer, NOW, 3);
        var pure = new FeedRanker(Weights.DEFAULT.withDiversity(0)).rank(List.of(a1, a2, other), viewer, NOW, 3);

        assertThat(order(pure)).containsExactly(a1, a2, other);
        assertThat(order(mixed)).containsExactly(a1, other, a2);
    }

    @Test
    void theSamePoolAlwaysGivesTheSameOrder() {
        List<Candidate> pool = List.of(post(3, "GENERAL", null, null, false, 0, 0), post(3, "GENERAL", null, null, false, 0, 0),
                post(3, "GENERAL", null, null, false, 0, 0));

        var first = new FeedRanker().rank(pool, Viewer.ANONYMOUS, NOW, 3);
        var second = new FeedRanker().rank(List.of(pool.get(2), pool.get(0), pool.get(1)), Viewer.ANONYMOUS, NOW, 3);

        assertThat(order(first)).isEqualTo(order(second));
        assertThat(new FeedRanker().rank(pool, Viewer.ANONYMOUS, NOW, 2)).hasSize(2);
        assertThat(new FeedRanker().rank(List.of(), Viewer.ANONYMOUS, NOW, 5)).isEmpty();
    }
}
