package com.uit.petrescueapi.application.service.scam;

import com.uit.petrescueapi.domain.valueobject.ScamRiskLevel;
import com.uit.petrescueapi.domain.valueobject.ScamSignal;
import com.uit.petrescueapi.domain.valueobject.ScamSignalType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Combines the signals of one post into a risk score with noisy-OR: each signal is read as "the
 * chance this post is a scam if this were the only clue", and the clues add up the way independent
 * chances do, so one strong clue counts for more than several weak ones and the score never passes 1.
 *
 * <pre>
 * content = 1 - Π(1 - w)                  over rule, AI and image signals, one per type
 * risk    = 1 - (1 - content) Π(1 - a)    over account signals, only when content &gt; 0
 * risk    = risk × 0.5                     when the author is a member of an approved centre
 * </pre>
 *
 * The weights are set before measuring (docs/scam-detection-plan-2026-12-15.md §4) and tuned on
 * the dev half of the gold set only.
 */
public final class ScamRiskScorer {

    /** Weight of each kind of signal. AI signals of any kind weigh {@link #AI_WEIGHT}. */
    public static final Map<ScamSignalType, Double> WEIGHTS;
    public static final double AI_WEIGHT = 0.45;
    /**
     * Factor for a rule signal the AI read the post and did not confirm: rules cannot tell a scam from a
     * post warning about one ("đừng chuyển phí ship 300k cho ai"), the AI can. Tuned on the dev split.
     */
    public static final double AI_DISAGREEMENT_FACTOR = 0.5;
    /** Factor for posts by members of an approved centre: they raise money legitimately. */
    public static final double TRUSTED_ORGANIZATION_FACTOR = 0.5;

    static {
        EnumMap<ScamSignalType, Double> w = new EnumMap<>(ScamSignalType.class);
        w.put(ScamSignalType.UPFRONT_FEE, 0.50);
        w.put(ScamSignalType.PET_PRICE, 0.40);
        w.put(ScamSignalType.DONATION_TO_PERSONAL, 0.40);
        w.put(ScamSignalType.BANK_ACCOUNT, 0.30);
        w.put(ScamSignalType.OFF_PLATFORM_PAYMENT, 0.25);
        w.put(ScamSignalType.URGENT_MONEY_PRESSURE, AI_WEIGHT);
        w.put(ScamSignalType.TOO_GOOD_TO_BE_TRUE, AI_WEIGHT);
        w.put(ScamSignalType.IMAGE_REUSED, 0.50);
        w.put(ScamSignalType.NEW_ACCOUNT, 0.15);
        w.put(ScamSignalType.UNVERIFIED_EMAIL, 0.10);
        w.put(ScamSignalType.NO_TRACK_RECORD, 0.10);
        WEIGHTS = Map.copyOf(w);
    }

    private ScamRiskScorer() {
    }

    public static double weight(ScamSignalType type) {
        return WEIGHTS.getOrDefault(type, 0.0);
    }

    /** The scored result: the signals kept (one per type), their combined score and level. */
    public record Result(ScamRiskLevel level, double score, boolean paymentNotice, List<ScamSignal> signals) {

        public static final Result NONE = new Result(ScamRiskLevel.LOW, 0.0, false, List.of());
    }

    /**
     * @param signals        every signal found (rules, AI, image, account); duplicates of a type keep the strongest
     * @param trustedCentre  the author is a member of an approved centre
     */
    public static Result score(List<ScamSignal> signals, boolean trustedCentre) {
        return score(signals, trustedCentre, false);
    }

    /**
     * @param aiAssessed the AI read this version of the post for scam signs; a rule signal of a kind the
     *                   AI may report but did not is weakened by {@link #AI_DISAGREEMENT_FACTOR}
     */
    public static Result score(List<ScamSignal> signals, boolean trustedCentre, boolean aiAssessed) {
        if (aiAssessed) {
            java.util.Set<ScamSignalType> confirmed = signals.stream()
                    .filter(s -> s.source() == ScamSignal.Source.AI).map(ScamSignal::type)
                    .collect(java.util.stream.Collectors.toSet());
            signals = signals.stream()
                    .map(s -> s.source() == ScamSignal.Source.RULE && ScamSignalType.AI_REPORTABLE.contains(s.type())
                            && !confirmed.contains(s.type())
                            ? new ScamSignal(s.type(), s.source(), Math.round(s.weight() * AI_DISAGREEMENT_FACTOR * 1000) / 1000.0, s.evidence())
                            : s)
                    .toList();
        }
        Map<ScamSignalType, ScamSignal> strongest = new LinkedHashMap<>();
        for (ScamSignal s : signals) {
            strongest.merge(s.type(), s, (a, b) -> b.weight() > a.weight() ? b : a);
        }
        List<ScamSignal> content = new ArrayList<>();
        List<ScamSignal> account = new ArrayList<>();
        for (ScamSignal s : strongest.values()) {
            (ScamSignalType.ACCOUNT.contains(s.type()) ? account : content).add(s);
        }
        if (content.isEmpty()) {
            // the author alone is never a reason
            return Result.NONE;
        }
        double clear = 1.0;
        for (ScamSignal s : content) clear *= 1 - s.weight();
        for (ScamSignal s : account) clear *= 1 - s.weight();
        double score = 1 - clear;
        if (trustedCentre) score *= TRUSTED_ORGANIZATION_FACTOR;
        score = Math.round(score * 1000) / 1000.0;

        List<ScamSignal> kept = new ArrayList<>(content);
        kept.addAll(account);
        kept.sort(Comparator.comparingDouble(ScamSignal::weight).reversed());
        boolean notice = content.stream().anyMatch(s -> ScamSignalType.PAYMENT.contains(s.type()));
        return new Result(ScamRiskLevel.of(score), score, notice, List.copyOf(kept));
    }
}
