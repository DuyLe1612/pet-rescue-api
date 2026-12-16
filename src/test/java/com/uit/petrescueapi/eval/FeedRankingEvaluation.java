package com.uit.petrescueapi.eval;

import com.uit.petrescueapi.application.service.feed.FeedRanker;
import com.uit.petrescueapi.application.service.feed.FeedRanker.Candidate;
import com.uit.petrescueapi.application.service.feed.FeedRanker.Viewer;
import com.uit.petrescueapi.application.service.feed.FeedRanker.Weights;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Offline evaluation of the "for you" feed (docs/scam-detection-plan-2026-12-15.md §10) on simulated
 * personas. Run with {@code ./gradlew feedEval}; writes eval/feed/report.md.
 *
 * <p>Each persona has hidden tastes (topics, species, home province, taste for quality, whether they
 * help with rescues). The ranker only sees what the API sees: confirmed labels (70% of posts), likes and
 * comments, age, the scam risk the detector gave (with its misses and false alarms), the profile
 * province (80% of users) and noisy past likes. Relevance is judged on the hidden tastes.
 */
@Tag("eval")
class FeedRankingEvaluation {

    private static final Path DIR = Path.of("eval", "feed");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 15, 12, 0);
    private static final String[] PROVINCES = {"Thành phố Hồ Chí Minh", "Thành phố Hà Nội", "Thành phố Đà Nẵng"};
    private static final double[] PROVINCE_SHARE = {0.5, 0.3, 0.2};
    private static final String[] CATEGORIES = {"RESCUE", "ADOPTION", "LOST", "FOUND", "GENERAL"};
    private static final String[] SPECIES = {"Dog", "Cat"};
    private static final int K = 10;
    private static final int SEEDS = 5;
    private static final int POSTS = 400;
    private static final int HISTORY_POSTS = 300;
    private static final int PERSONAS = 80;
    private static final int AUTHORS = 120;

    // ── the simulated world ──────────────────────────────

    record Post(Candidate seen, String category, String species, String province, boolean needsHelp, double quality,
                boolean scam, double ageHours) {
    }

    record Persona(String province, boolean showsProvince, Map<String, Double> topic, String species, double qualityTaste,
                   boolean helper) {
    }

    record World(List<Post> posts, List<Persona> personas, List<Viewer> viewers) {
    }

    /** Hidden utility of a post for a persona, 0..1. A scam is worth nothing to anyone. */
    static double utility(Persona u, Post p) {
        if (p.scam()) {
            return 0;
        }
        boolean near = u.province().equals(p.province());
        double v = 0.32 * u.topic().get(p.category())
                + 0.18 * (p.species() == null ? 0.3 : p.species().equals(u.species()) || u.species() == null ? 1 : 0)
                + 0.22 * (near ? 1 : 0)
                + 0.14 * p.quality() * u.qualityTaste()
                + 0.14 * Math.pow(0.5, p.ageHours() / 96);
        if (u.helper() && p.needsHelp() && near) v += 0.2;
        if (p.category().equals("LOST") && !near) v *= 0.4;     // a lost pet far away is of little use
        return Math.min(1, v);
    }

    /** Graded relevance for NDCG: 0..3. */
    static int gain(double utility) {
        return utility >= 0.70 ? 3 : utility >= 0.55 ? 2 : utility >= 0.40 ? 1 : 0;
    }

    static World world(long seed) {
        Random r = new Random(seed);
        List<UUID> authors = new ArrayList<>();
        for (int i = 0; i < AUTHORS; i++) authors.add(new UUID(seed, i));

        List<Post> posts = new ArrayList<>();
        for (int i = 0; i < POSTS; i++) posts.add(post(r, authors, new UUID(seed + 1000, i), r.nextDouble() * 30 * 24));
        List<Post> history = new ArrayList<>();
        for (int i = 0; i < HISTORY_POSTS; i++) history.add(post(r, authors, new UUID(seed + 2000, i), 30 * 24 + r.nextDouble() * 30 * 24));

        List<Persona> personas = new ArrayList<>();
        List<Viewer> viewers = new ArrayList<>();
        for (int i = 0; i < PERSONAS; i++) {
            Map<String, Double> topic = new HashMap<>();
            double max = 0;
            for (String c : CATEGORIES) {
                double w = Math.pow(r.nextDouble(), 2.5);         // most people care about one or two topics
                topic.put(c, w);
                max = Math.max(max, w);
            }
            for (String c : CATEGORIES) topic.put(c, topic.get(c) / max);
            double s = r.nextDouble();
            Persona u = new Persona(pick(r, PROVINCES, PROVINCE_SHARE), r.nextDouble() < 0.8, topic,
                    s < 0.45 ? "Dog" : s < 0.85 ? "Cat" : null, r.nextDouble(), r.nextDouble() < 0.4);
            personas.add(u);
            viewers.add(viewer(r, u, history));
        }
        return new World(posts, personas, viewers);
    }

    private static Post post(Random r, List<UUID> authors, UUID id, double ageHours) {
        String category = pick(r, CATEGORIES, new double[]{0.30, 0.25, 0.12, 0.08, 0.25});
        String species = r.nextDouble() < 0.9 ? SPECIES[r.nextInt(2)] : null;
        String province = pick(r, PROVINCES, PROVINCE_SHARE);
        boolean needsHelp = category.equals("RESCUE") && r.nextDouble() < 0.6;
        double quality = Math.pow(r.nextDouble(), 1.5);
        // 5% scams, posing as adoptions or appeals; prolific authors are a few accounts (Zipf-like)
        boolean scam = (category.equals("ADOPTION") || category.equals("GENERAL")) && r.nextDouble() < 0.10;
        UUID author = authors.get((int) Math.min(authors.size() - 1, Math.floor(Math.pow(r.nextDouble(), 2) * authors.size())));
        // engagement grows with quality and with time online, then levels off
        double exposure = 1 - Math.exp(-ageHours / 48);
        int likes = poisson(r, (scam ? 4 : 12 * quality + 1) * exposure);
        int comments = poisson(r, (scam ? 1 : 3 * quality) * exposure);
        // the detector's output: most scams flagged, a few honest money posts flagged by mistake
        double risk = scam ? (r.nextDouble() < 0.75 ? 0.45 + 0.45 * r.nextDouble() : 0)
                : (category.equals("GENERAL") || category.equals("ADOPTION")) && r.nextDouble() < 0.04 ? 0.40 + 0.2 * r.nextDouble() : 0;
        boolean confirmed = r.nextDouble() < 0.7;                 // only confirmed labels are visible
        Candidate seen = new Candidate(id, author, NOW.minusMinutes((long) (ageHours * 60)),
                confirmed ? category : null, confirmed ? species : null, confirmed ? province : null,
                needsHelp, likes, comments, risk);
        return new Post(seen, category, species, province, needsHelp, quality, scam, ageHours);
    }

    /** What the API knows of a persona: the profile province (if given) and the labels of posts they liked. */
    private static Viewer viewer(Random r, Persona u, List<Post> history) {
        Map<String, Integer> categories = new HashMap<>();
        Map<String, Integer> species = new HashMap<>();
        boolean coldStart = r.nextDouble() < 0.25;
        if (!coldStart) {
            for (Post p : history) {
                double chance = 0.12 * Math.pow(utility(u, p), 2) + 0.005;    // likes follow taste, with noise
                if (r.nextDouble() >= chance) continue;
                if (p.seen().category() != null) categories.merge(p.seen().category(), 1, Integer::sum);
                if (p.seen().species() != null) species.merge(p.seen().species(), 1, Integer::sum);
            }
        }
        return new Viewer(u.showsProvince() ? u.province() : null, categories, species);
    }

    // ── strategies ───────────────────────────────────────

    interface Strategy {
        List<Candidate> top(List<Candidate> pool, Viewer viewer);
    }

    static Map<String, Strategy> strategies() {
        Map<String, Strategy> s = new LinkedHashMap<>();
        s.put("chronological", (pool, v) -> pool.stream()
                .sorted(Comparator.comparing(Candidate::createdAt).reversed()).limit(K).toList());
        s.put("popular", (pool, v) -> pool.stream()
                .sorted(Comparator.comparingDouble((Candidate c) -> c.likes() + 2.0 * c.comments()).reversed()
                        .thenComparing(Candidate::createdAt, Comparator.reverseOrder()))
                .limit(K).toList());
        s.put("ranker (no diversity)", ranker(Weights.DEFAULT.withDiversity(0)));
        s.put("ranker (no scam demotion)", ranker(Weights.DEFAULT.withoutScamDemotion()));
        s.put("ranker (production)", ranker(Weights.DEFAULT));
        return s;
    }

    /** Ablations: production weights with one feature switched off. */
    static Map<String, Strategy> ablations() {
        Weights d = Weights.DEFAULT;
        Map<String, Strategy> s = new LinkedHashMap<>();
        s.put("production", ranker(d));
        s.put("− recency", ranker(new Weights(0, d.engagement(), d.nearby(), d.interest(), d.needsHelp(), d.halfLifeHours(), d.diversity(), true)));
        s.put("− engagement", ranker(new Weights(d.recency(), 0, d.nearby(), d.interest(), d.needsHelp(), d.halfLifeHours(), d.diversity(), true)));
        s.put("− nearby", ranker(new Weights(d.recency(), d.engagement(), 0, d.interest(), d.needsHelp(), d.halfLifeHours(), d.diversity(), true)));
        s.put("− interest", ranker(new Weights(d.recency(), d.engagement(), d.nearby(), 0, d.needsHelp(), d.halfLifeHours(), d.diversity(), true)));
        s.put("− needs help", ranker(new Weights(d.recency(), d.engagement(), d.nearby(), d.interest(), 0, d.halfLifeHours(), d.diversity(), true)));
        return s;
    }

    private static Strategy ranker(Weights weights) {
        FeedRanker ranker = new FeedRanker(weights);
        return (pool, v) -> ranker.rank(pool, v, NOW, K).stream().map(FeedRanker.Ranked::post).toList();
    }

    // ── metrics ──────────────────────────────────────────

    record Metrics(double ndcg, double precision, double scamShare, double topics, double authorRepeats, double coverage,
                   double coldNdcg) {
    }

    static Metrics measure(World w, Strategy strategy) {
        Map<UUID, Post> byId = new HashMap<>();
        w.posts().forEach(p -> byId.put(p.seen().postId(), p));
        List<Candidate> pool = w.posts().stream().map(Post::seen).toList();
        double ndcg = 0, precision = 0, scam = 0, topics = 0, repeats = 0, coldNdcg = 0;
        int cold = 0;
        Set<UUID> shown = new HashSet<>();
        for (int i = 0; i < w.personas().size(); i++) {
            Persona u = w.personas().get(i);
            Viewer v = w.viewers().get(i);
            List<Post> top = strategy.top(pool, v).stream().map(c -> byId.get(c.postId())).toList();
            List<Integer> gains = top.stream().map(p -> gain(utility(u, p))).toList();
            List<Integer> ideal = w.posts().stream().map(p -> gain(utility(u, p)))
                    .sorted(Comparator.reverseOrder()).limit(K).toList();
            double n = dcg(gains) / Math.max(1e-9, dcg(ideal));
            ndcg += n;
            precision += gains.stream().filter(g -> g >= 2).count() / (double) K;
            scam += top.stream().filter(Post::scam).count() / (double) K;
            topics += top.stream().map(Post::category).distinct().count();
            repeats += top.size() - top.stream().map(p -> p.seen().authorId()).distinct().count();
            top.forEach(p -> shown.add(p.seen().postId()));
            if (v.likedCategories().isEmpty()) {
                coldNdcg += n;
                cold++;
            }
        }
        int m = w.personas().size();
        return new Metrics(ndcg / m, precision / m, scam / m, topics / m, repeats / m, shown.size() / (double) w.posts().size(),
                cold == 0 ? Double.NaN : coldNdcg / cold);
    }

    private static double dcg(List<Integer> gains) {
        double s = 0;
        for (int i = 0; i < gains.size(); i++) s += (Math.pow(2, gains.get(i)) - 1) / (Math.log(i + 2) / Math.log(2));
        return s;
    }

    /** Mean and standard deviation of one metric over the seeds. */
    private static String stat(List<Metrics> runs, Function<Metrics, Double> f, boolean percent) {
        double mean = runs.stream().mapToDouble(f::apply).average().orElse(Double.NaN);
        double sd = Math.sqrt(runs.stream().mapToDouble(x -> Math.pow(f.apply(x) - mean, 2)).sum() / Math.max(1, runs.size() - 1));
        return percent ? String.format(Locale.ROOT, "%.1f%% ± %.1f", mean * 100, sd * 100)
                : String.format(Locale.ROOT, "%.3f ± %.3f", mean, sd);
    }

    // ── run ──────────────────────────────────────────────

    @Test
    void evaluate() throws IOException {
        List<World> worlds = new ArrayList<>();
        for (int s = 1; s <= SEEDS; s++) worlds.add(world(s));

        StringBuilder md = new StringBuilder();
        md.append("# \"For you\" feed — offline evaluation\n\n")
                .append("Generated by `./gradlew feedEval` (FeedRankingEvaluation). Do not edit by hand.\n")
                .append("Simulated: ").append(SEEDS).append(" worlds of ").append(POSTS).append(" posts (30 days) and ")
                .append(PERSONAS).append(" personas each; top ").append(K).append(" per persona; mean ± standard deviation over worlds.\n\n");

        md.append("## Strategies\n\n")
                .append("| Strategy | NDCG@10 | Precision@10 | Scams in top 10 | Topics in top 10 | Same-author repeats | Coverage | NDCG@10, no likes yet |\n")
                .append("|---|---:|---:|---:|---:|---:|---:|---:|\n");
        StringBuilder csv = new StringBuilder("table,strategy,ndcg,precision,scam_share,topics,author_repeats,coverage,cold_ndcg\n");
        for (var e : strategies().entrySet()) {
            List<Metrics> runs = worlds.stream().map(w -> measure(w, e.getValue())).toList();
            row(md, e.getKey(), runs);
            runs.forEach(x -> csv.append(csvRow("strategies", e.getKey(), x)));
        }

        md.append("\n## Ablation: production ranker without one feature\n\n")
                .append("| Variant | NDCG@10 | Precision@10 | Scams in top 10 | Topics in top 10 | Same-author repeats | Coverage | NDCG@10, no likes yet |\n")
                .append("|---|---:|---:|---:|---:|---:|---:|---:|\n");
        for (var e : ablations().entrySet()) {
            List<Metrics> runs = worlds.stream().map(w -> measure(w, e.getValue())).toList();
            row(md, e.getKey(), runs);
            runs.forEach(x -> csv.append(csvRow("ablation", e.getKey(), x)));
        }

        md.append("\n## How to read this\n\n")
                .append("- **NDCG@10 / Precision@10** (gain ≥ 2 of 3): relevance judged on each persona's hidden tastes, which the ranker never sees directly.\n")
                .append("- **Scams in top 10**: 10% of adoption and general posts are scams; the detector flags 75% of them (risk 0.45–0.90) and 4% of honest money posts (0.40–0.60). Scams get a few likes too.\n")
                .append("- **Topics, repeats, coverage**: diversity. Coverage is the share of all posts that reach anyone's top 10.\n")
                .append("- **No likes yet**: the quarter of personas with no like history (cold start).\n\n")
                .append("## Limits\n\n")
                .append("- The world and the relevance judgement are simulated, and both were written by the people who wrote the ranker: ")
                .append("they share assumptions (people prefer nearby, fresh, on-topic posts). The numbers compare strategies under those assumptions; ")
                .append("they do not measure real satisfaction. Real clicks, likes and hides on the live feed (interleaving or an A/B test) are the next step.\n")
                .append("- Weights were set by hand before this run and not tuned on it.\n");

        Files.createDirectories(DIR);
        Files.writeString(DIR.resolve("report.md"), md.toString(), StandardCharsets.UTF_8);
        Files.writeString(DIR.resolve("results.csv"), csv.toString(), StandardCharsets.UTF_8);
        System.out.println(md);
    }

    private static void row(StringBuilder md, String name, List<Metrics> runs) {
        md.append("| ").append(name)
                .append(" | ").append(stat(runs, Metrics::ndcg, false))
                .append(" | ").append(stat(runs, Metrics::precision, true))
                .append(" | ").append(stat(runs, Metrics::scamShare, true))
                .append(" | ").append(stat(runs, Metrics::topics, false))
                .append(" | ").append(stat(runs, Metrics::authorRepeats, false))
                .append(" | ").append(stat(runs, Metrics::coverage, true))
                .append(" | ").append(stat(runs, Metrics::coldNdcg, false))
                .append(" |\n");
    }

    private static String csvRow(String table, String name, Metrics x) {
        return String.format(Locale.ROOT, "%s,\"%s\",%.4f,%.4f,%.4f,%.3f,%.3f,%.4f,%.4f%n", table, name, x.ndcg(), x.precision(),
                x.scamShare(), x.topics(), x.authorRepeats(), x.coverage(), x.coldNdcg());
    }

    // ── helpers ──────────────────────────────────────────

    private static String pick(Random r, String[] values, double[] shares) {
        double x = r.nextDouble();
        for (int i = 0; i < values.length; i++) {
            x -= shares[i];
            if (x < 0) return values[i];
        }
        return values[values.length - 1];
    }

    private static int poisson(Random r, double mean) {
        double l = Math.exp(-mean), p = 1;
        int k = 0;
        do {
            k++;
            p *= r.nextDouble();
        } while (p > l);
        return k - 1;
    }
}
