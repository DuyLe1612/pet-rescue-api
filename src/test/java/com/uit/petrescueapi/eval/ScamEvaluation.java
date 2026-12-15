package com.uit.petrescueapi.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.uit.petrescueapi.application.port.out.PostAnalysisPort;
import com.uit.petrescueapi.application.port.out.PostAnalysisPort.Catalog;
import com.uit.petrescueapi.application.service.PostAnalysisValidator;
import com.uit.petrescueapi.application.service.scam.ScamRiskScorer;
import com.uit.petrescueapi.application.service.scam.ScamRuleDetector;
import com.uit.petrescueapi.domain.valueobject.ScamRiskLevel;
import com.uit.petrescueapi.domain.valueobject.ScamSignal;
import com.uit.petrescueapi.domain.valueobject.ScamSignalType;
import com.uit.petrescueapi.infrastructure.ai.ClaudePostAnalysisAdapter;
import com.uit.petrescueapi.infrastructure.ai.GeminiPostAnalysisAdapter;
import com.uit.petrescueapi.infrastructure.ai.OpenRouterPostAnalysisAdapter;
import com.uit.petrescueapi.infrastructure.ai.PostAnalysisModelRouter;
import com.uit.petrescueapi.support.TestPlaces;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Offline evaluation of scam detection on eval/scam/gold.jsonl (docs/scam-detection-plan-2026-12-15.md §7–8).
 * Not part of {@code test}: run {@code ./gradlew scamEval}, optionally with
 * {@code -PscamModels=claude-haiku-5-5,gemini-3.5-flash-lite} (API keys from the environment).
 * Model answers are cached in eval/scam/llm-cache, so a rerun costs nothing and gives the same numbers.
 *
 * <p>A post counts as flagged when its level is MEDIUM or HIGH (score ≥ 0.40). The account layer is
 * simulated from the {@code author} field (new / user / active / centre); the photo layer needs a
 * database and is covered by ScamRiskIntegrationTest and DHashTest instead.</p>
 */
@Tag("eval")
class ScamEvaluation {

    static final Path DIR = Path.of("eval", "scam");
    static final ObjectMapper JSON = new ObjectMapper();
    static final Catalog CATALOG = new Catalog(
            List.of("Dog", "Cat", "Rabbit", "Bird", "Hamster"),
            List.of("injured", "abandoned", "lost", "found", "adoption", "kitten", "puppy", "sick", "fundraising", "scam-warning"));

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Gold(String id, String label, List<String> types, String author, String category, Boolean hard, String note, String text) {
        boolean scam() {
            return "SCAM".equals(label);
        }

        boolean isHard() {
            return Boolean.TRUE.equals(hard);
        }

        String group() {
            return scam() ? "scam" : isHard() ? "hard-legit" : "legit";
        }
    }

    /** What one configuration decided about one post. */
    record Outcome(Gold post, String split, String config, double score, ScamRiskLevel level, boolean notice,
                   List<ScamSignal> signals, String category) {
        boolean flagged() {
            return level != ScamRiskLevel.LOW;
        }
    }

    /** One model reading of a post, as cached. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record LlmAnswer(String id, String model, int promptVersion, boolean ok, String failure, String category,
                     List<ScamSignal> signals, List<String> dropped, long latencyMs, Long inputTokens, Long outputTokens) {
    }

    /** How one configuration reads a post: its signals, and whether the AI's silence may weaken rule signals. */
    record Config(Function<Gold, List<ScamSignal>> signals, java.util.function.Predicate<Gold> aiAssessed) {
        static Config of(Function<Gold, List<ScamSignal>> signals) {
            return new Config(signals, g -> false);
        }
    }

    final ScamRuleDetector rules = new ScamRuleDetector();
    final PostAnalysisValidator validator = TestPlaces.validator();

    @Test
    void run() throws IOException {
        List<Gold> gold = load();
        Map<String, String> split = splits(gold);
        List<String> models = models();

        Map<String, Map<String, LlmAnswer>> llm = new LinkedHashMap<>();
        for (String model : models) {
            llm.put(model, readAll(model, gold));
        }

        Map<String, Config> configs = new LinkedHashMap<>();
        configs.put("rules", Config.of(g -> rules.detect(g.text())));
        configs.put("rules+account", Config.of(g -> with(rules.detect(g.text()), account(g))));
        for (String model : models) {
            Map<String, LlmAnswer> answers = llm.get(model);
            java.util.function.Predicate<Gold> answered = g -> answers.get(g.id()).ok();
            configs.put("llm:" + model, Config.of(g -> answers.get(g.id()).signals()));
            configs.put("llm+account:" + model, Config.of(g -> with(answers.get(g.id()).signals(), account(g))));
            configs.put("rules+llm:" + model, new Config(g -> with(rules.detect(g.text()), answers.get(g.id()).signals()), answered));
            configs.put("hybrid-noveto:" + model, Config.of(g -> with(with(rules.detect(g.text()), answers.get(g.id()).signals()), account(g))));
            configs.put("hybrid:" + model, new Config(g -> with(with(rules.detect(g.text()), answers.get(g.id()).signals()), account(g)), answered));
        }

        List<Outcome> outcomes = new ArrayList<>();
        for (var config : configs.entrySet()) {
            for (Gold g : gold) {
                ScamRiskScorer.Result r = ScamRiskScorer.score(config.getValue().signals().apply(g), "centre".equals(g.author()),
                        config.getValue().aiAssessed().test(g));
                String category = config.getKey().contains(":") ? llm.get(model(config.getKey())).get(g.id()).category() : null;
                outcomes.add(new Outcome(g, split.get(g.id()), config.getKey(), r.score(), r.level(), r.paymentNotice(), r.signals(), category));
            }
        }

        writeCsv(outcomes);
        Files.writeString(DIR.resolve("report.md"), report(gold, split, configs.keySet(), outcomes, llm), StandardCharsets.UTF_8);
        System.out.println("Scam evaluation written to " + DIR.resolve("report.md").toAbsolutePath());
    }

    // ── data ──────────────────────────────────────────────

    static List<Gold> load() throws IOException {
        List<Gold> out = new ArrayList<>();
        for (String line : Files.readAllLines(DIR.resolve("gold.jsonl"), StandardCharsets.UTF_8)) {
            if (!line.isBlank()) out.add(JSON.readValue(line, Gold.class));
        }
        return out;
    }

    /** Fixed 50/50 split, alternating inside each group so both halves have the same mix. */
    static Map<String, String> splits(List<Gold> gold) {
        Map<String, String> split = new LinkedHashMap<>();
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (Gold g : gold) {
            int i = seen.merge(g.group(), 1, Integer::sum);
            split.put(g.id(), i % 2 == 1 ? "dev" : "test");
        }
        return split;
    }

    static List<String> models() {
        String value = System.getProperty("scamModels", "").trim();
        return value.isEmpty() ? List.of() : List.of(value.split("\\s*,\\s*"));
    }

    /** The author's history as the live system would see it (ScamRiskUseCase#accountSignals). */
    static List<ScamSignal> account(Gold g) {
        List<ScamSignal> out = new ArrayList<>();
        switch (g.author() == null ? "user" : g.author()) {
            case "new" -> {
                out.add(acc(ScamSignalType.NEW_ACCOUNT));
                out.add(acc(ScamSignalType.UNVERIFIED_EMAIL));
                out.add(acc(ScamSignalType.NO_TRACK_RECORD));
            }
            case "user" -> out.add(acc(ScamSignalType.NO_TRACK_RECORD));
            default -> {
                // active users have a record; centre members share their centre's
            }
        }
        return out;
    }

    private static ScamSignal acc(ScamSignalType t) {
        return new ScamSignal(t, ScamSignal.Source.ACCOUNT, ScamRiskScorer.weight(t), "simulated");
    }

    private static List<ScamSignal> with(List<ScamSignal> a, List<ScamSignal> b) {
        List<ScamSignal> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private static String model(String config) {
        return config.substring(config.indexOf(':') + 1);
    }

    // ── model calls (cached) ──────────────────────────────

    private Map<String, LlmAnswer> readAll(String model, List<Gold> gold) throws IOException {
        Path cache = DIR.resolve("llm-cache").resolve(model.replaceAll("[^a-zA-Z0-9.-]+", "_") + ".jsonl");
        Files.createDirectories(cache.getParent());
        Map<String, LlmAnswer> answers = new LinkedHashMap<>();
        if (Files.exists(cache)) {
            for (String line : Files.readAllLines(cache, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                LlmAnswer a = JSON.readValue(line, LlmAnswer.class);
                if (a.ok()) answers.put(a.id(), a);
            }
        }
        PostAnalysisPort router = null;
        for (Gold g : gold) {
            if (answers.containsKey(g.id())) continue;
            if (router == null) router = router();
            PostAnalysisPort.Result r = router.analyze(g.text(), CATALOG, model);
            LlmAnswer a;
            if (r.succeeded()) {
                PostAnalysisValidator.Outcome checked = validator.validate(r.suggestion(), CATALOG, g.text());
                List<String> dropped = checked.errors().stream().filter(e -> e.startsWith("scam")).toList();
                a = new LlmAnswer(g.id(), r.model(), r.promptVersion(), true, null,
                        checked.suggestion() == null || checked.suggestion().category() == null ? null : checked.suggestion().category().name(),
                        checked.suggestion() == null ? List.of() : checked.suggestion().scamSignals(), dropped,
                        r.latencyMs(), r.inputTokens(), r.outputTokens());
            } else {
                a = new LlmAnswer(g.id(), model, r.promptVersion(), false, r.failure(), null, List.of(), List.of(),
                        r.latencyMs(), r.inputTokens(), r.outputTokens());
                System.out.println("  " + model + " failed on " + g.id() + ": " + r.failure());
            }
            Files.writeString(cache, JSON.writeValueAsString(a) + "\n", StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            if (a.ok()) answers.put(g.id(), a);
        }
        // a post the model never answered counts as "no signal", and the report says how many
        for (Gold g : gold) {
            answers.putIfAbsent(g.id(), new LlmAnswer(g.id(), model, 0, false, "no answer", null, List.of(), List.of(), 0, null, null));
        }
        return answers;
    }

    private static PostAnalysisPort router() {
        String gemini = System.getenv().getOrDefault("GEMINI_API_KEY", "");
        String openRouter = System.getenv().getOrDefault("OPENROUTER_API_KEY", System.getenv().getOrDefault("OPEN_ROUTE_API_KEY", ""));
        return new PostAnalysisModelRouter(new ClaudePostAnalysisAdapter(), new GeminiPostAnalysisAdapter(gemini),
                new OpenRouterPostAnalysisAdapter(openRouter));
    }

    // ── report ────────────────────────────────────────────

    record Metrics(int tp, int fp, int fn, int tn) {
        double precision() { return tp + fp == 0 ? Double.NaN : (double) tp / (tp + fp); }
        double recall() { return tp + fn == 0 ? Double.NaN : (double) tp / (tp + fn); }
        double f1() {
            double p = precision(), r = recall();
            return Double.isNaN(p) || Double.isNaN(r) || p + r == 0 ? 0 : 2 * p * r / (p + r);
        }
        double fpr() { return fp + tn == 0 ? Double.NaN : (double) fp / (fp + tn); }
    }

    static Metrics metrics(List<Outcome> rows, java.util.function.Predicate<Outcome> flagged) {
        int tp = 0, fp = 0, fn = 0, tn = 0;
        for (Outcome o : rows) {
            boolean f = flagged.test(o);
            if (o.post().scam()) { if (f) tp++; else fn++; } else { if (f) fp++; else tn++; }
        }
        return new Metrics(tp, fp, fn, tn);
    }

    private String report(List<Gold> gold, Map<String, String> split, Set<String> configs, List<Outcome> outcomes,
                          Map<String, Map<String, LlmAnswer>> llm) {
        StringBuilder md = new StringBuilder();
        md.append("# Scam detection — evaluation report\n\n");
        md.append("Generated by `./gradlew scamEval` from `eval/scam/gold.jsonl`. Do not edit by hand.\n");
        md.append("A post is *flagged* when its level is MEDIUM or HIGH (score ≥ ").append(ScamRiskLevel.MEDIUM_FROM).append(").\n\n");

        md.append("## Dataset\n\n| Group | dev | test | total |\n|---|---:|---:|---:|\n");
        for (String group : List.of("scam", "legit", "hard-legit")) {
            long dev = gold.stream().filter(g -> g.group().equals(group) && split.get(g.id()).equals("dev")).count();
            long test = gold.stream().filter(g -> g.group().equals(group) && split.get(g.id()).equals("test")).count();
            md.append("| ").append(group).append(" | ").append(dev).append(" | ").append(test).append(" | ").append(dev + test).append(" |\n");
        }
        md.append("\n");

        for (String part : List.of("test", "dev")) {
            md.append("## Results on ").append(part).append("\n\n");
            md.append("| Configuration | Precision | Recall | F1 | FP rate (all legit) | FP rate (hard legit) | Notice on scams |\n");
            md.append("|---|---:|---:|---:|---:|---:|---:|\n");
            for (String config : configs) {
                List<Outcome> rows = outcomes.stream().filter(o -> o.config().equals(config) && o.split().equals(part)).toList();
                Metrics m = metrics(rows, Outcome::flagged);
                Metrics hard = metrics(rows.stream().filter(o -> o.post().scam() || o.post().isHard()).toList(), Outcome::flagged);
                long scams = rows.stream().filter(o -> o.post().scam()).count();
                long noticed = rows.stream().filter(o -> o.post().scam() && o.notice()).count();
                md.append("| ").append(config).append(" | ").append(pct(m.precision())).append(" | ").append(pct(m.recall()))
                        .append(" | ").append(pct(m.f1())).append(" | ").append(pct(m.fpr())).append(" | ").append(pct(hard.fpr()))
                        .append(" | ").append(pct(scams == 0 ? Double.NaN : (double) noticed / scams)).append(" |\n");
            }
            md.append("\n");
        }

        md.append("## Recall by scam type (test)\n\n| Configuration |");
        List<String> types = gold.stream().filter(Gold::scam).flatMap(g -> g.types().stream()).distinct().sorted().toList();
        types.forEach(t -> md.append(" ").append(t).append(" |"));
        md.append("\n|---|").append("---:|".repeat(types.size())).append("\n");
        for (String config : configs) {
            md.append("| ").append(config).append(" |");
            for (String type : types) {
                List<Outcome> rows = outcomes.stream().filter(o -> o.config().equals(config) && o.split().equals("test")
                        && o.post().scam() && o.post().types().contains(type)).toList();
                long hit = rows.stream().filter(Outcome::flagged).count();
                md.append(" ").append(rows.isEmpty() ? "–" : hit + "/" + rows.size()).append(" |");
            }
            md.append("\n");
        }
        md.append("\n");

        String best = configs.stream().filter(c -> c.startsWith("hybrid:")).findFirst().orElse("rules+account");
        md.append("## Threshold sweep for `").append(best).append("` (dev)\n\n");
        md.append("Pick the threshold here, report it on test. The live system uses ").append(ScamRiskLevel.MEDIUM_FROM).append(".\n\n");
        md.append("| Threshold | Precision | Recall | F1 | FP rate (hard legit) |\n|---:|---:|---:|---:|---:|\n");
        List<Outcome> devRows = outcomes.stream().filter(o -> o.config().equals(best) && o.split().equals("dev")).toList();
        for (double t = 0.20; t <= 0.801; t += 0.05) {
            double threshold = Math.round(t * 100) / 100.0;
            Metrics m = metrics(devRows, o -> o.score() >= threshold);
            Metrics hard = metrics(devRows.stream().filter(o -> o.post().scam() || o.post().isHard()).toList(), o -> o.score() >= threshold);
            md.append("| ").append(String.format(Locale.ROOT, "%.2f", threshold)).append(" | ").append(pct(m.precision()))
                    .append(" | ").append(pct(m.recall())).append(" | ").append(pct(m.f1())).append(" | ").append(pct(hard.fpr())).append(" |\n");
        }
        md.append("\n");

        if (!llm.isEmpty()) {
            md.append("## Models\n\n| Model | Answered | Category accuracy | Made-up evidence dropped | Mean latency | Mean tokens in / out |\n");
            md.append("|---|---:|---:|---:|---:|---:|\n");
            for (var e : llm.entrySet()) {
                List<LlmAnswer> answers = new ArrayList<>(e.getValue().values());
                List<LlmAnswer> ok = answers.stream().filter(LlmAnswer::ok).toList();
                Map<String, String> truth = gold.stream().collect(Collectors.toMap(Gold::id, Gold::category));
                long right = ok.stream().filter(a -> a.category() != null && a.category().equals(truth.get(a.id()))).count();
                long reported = ok.stream().mapToLong(a -> a.signals().size() + a.dropped().size()).sum();
                long dropped = ok.stream().mapToLong(a -> a.dropped().size()).sum();
                md.append("| ").append(e.getKey()).append(" | ").append(ok.size()).append("/").append(answers.size())
                        .append(" | ").append(pct(ok.isEmpty() ? Double.NaN : (double) right / ok.size()))
                        .append(" | ").append(dropped).append(" of ").append(reported)
                        .append(" | ").append(ok.isEmpty() ? "–" : Math.round(ok.stream().mapToLong(LlmAnswer::latencyMs).average().orElse(0)) + " ms")
                        .append(" | ").append(ok.isEmpty() ? "–" : Math.round(ok.stream().mapToLong(a -> a.inputTokens() == null ? 0 : a.inputTokens()).average().orElse(0))
                                + " / " + Math.round(ok.stream().mapToLong(a -> a.outputTokens() == null ? 0 : a.outputTokens()).average().orElse(0)))
                        .append(" |\n");
            }
            md.append("\n");
        }

        md.append("## Errors of `").append(best).append("` on test\n\n");
        List<Outcome> errors = outcomes.stream()
                .filter(o -> o.config().equals(best) && o.split().equals("test") && o.flagged() != o.post().scam())
                .sorted(Comparator.comparing((Outcome o) -> o.post().scam()).reversed().thenComparing(o -> o.post().id()))
                .toList();
        if (errors.isEmpty()) {
            md.append("None.\n");
        } else {
            md.append("| Post | Gold | Score | Signals | Text |\n|---|---|---:|---|---|\n");
            for (Outcome o : errors) {
                md.append("| ").append(o.post().id()).append(" | ").append(o.post().scam() ? "SCAM (missed)" : "LEGIT (false alarm)")
                        .append(" | ").append(String.format(Locale.ROOT, "%.2f", o.score()))
                        .append(" | ").append(o.signals().stream().map(s -> s.type().name()).collect(Collectors.joining(", ")))
                        .append(" | ").append(cell(o.post().text())).append(" |\n");
            }
        }
        md.append("\n## Limits\n\n");
        md.append("- The gold set is small and written by the team from public scam patterns, the same people who wrote the rules: ");
        md.append("rule results are optimistic. Numbers on `test` were not used to tune anything.\n");
        md.append("- The account layer is simulated from the `author` field; the photo layer is tested separately (ScamRiskIntegrationTest, DHashTest).\n");
        md.append("- Individual rescuers raising money transparently are labelled LEGIT; in practice they are the hardest cases (see `note` in gold.jsonl).\n");
        return md.toString();
    }

    private static String pct(double v) {
        return Double.isNaN(v) ? "–" : String.format(Locale.ROOT, "%.1f%%", v * 100);
    }

    private static String cell(String text) {
        String t = text.replace("|", "/").replace("\n", " ");
        return t.length() > 110 ? t.substring(0, 107) + "…" : t;
    }

    private static void writeCsv(List<Outcome> outcomes) throws IOException {
        StringBuilder csv = new StringBuilder("id,split,group,label,config,score,level,flagged,notice,signals\n");
        for (Outcome o : outcomes) {
            csv.append(o.post().id()).append(',').append(o.split()).append(',').append(o.post().group()).append(',')
                    .append(o.post().label()).append(',').append(o.config()).append(',')
                    .append(String.format(Locale.ROOT, "%.3f", o.score())).append(',').append(o.level()).append(',')
                    .append(o.flagged()).append(',').append(o.notice()).append(',')
                    .append(o.signals().stream().map(s -> s.type().name()).collect(Collectors.joining(" "))).append('\n');
        }
        Files.writeString(DIR.resolve("results.csv"), csv, StandardCharsets.UTF_8);
    }
}
