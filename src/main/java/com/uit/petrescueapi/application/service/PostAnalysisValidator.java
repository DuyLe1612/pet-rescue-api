package com.uit.petrescueapi.application.service;

import com.uit.petrescueapi.application.dto.analysis.PostAnalysisSuggestion;
import com.uit.petrescueapi.application.port.out.PostAnalysisPort.Catalog;
import com.uit.petrescueapi.application.support.CanonicalText;
import com.uit.petrescueapi.domain.valueobject.ScamSignal;
import com.uit.petrescueapi.domain.valueobject.ScamSignalType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Backend check of the model's structured output before it enters the business workflow
 * (DA2 §3: "Kết quả AI sau đó được backend kiểm tra"). Values outside the catalog are cleared,
 * never trusted; every correction is reported so the evaluation can count invalid outputs.
 */
@Component
public class PostAnalysisValidator {

    static final int MAX_TAGS = 10;
    static final int MAX_EVIDENCE = 200;

    private final VietnamPlaceResolver places;

    public PostAnalysisValidator(VietnamPlaceResolver places) {
        this.places = places;
    }

    public record Outcome(PostAnalysisSuggestion suggestion, List<String> errors, boolean fatal) {
    }

    /** Where a province and area the author typed point to; unknown parts are null. */
    public VietnamPlaceResolver.Place place(String province, String area) {
        return places.resolve(province, area, null);
    }

    public Outcome validate(PostAnalysisSuggestion s, Catalog catalog) {
        return validate(s, catalog, null);
    }

    /**
     * @param postText the analysed post; scam signals whose evidence is not in it are dropped as made up.
     *                 {@code null} skips that check (callers that do not have the text).
     */
    public Outcome validate(PostAnalysisSuggestion s, Catalog catalog, String postText) {
        List<String> errors = new ArrayList<>();
        if (s == null || s.category() == null) {
            errors.add("category missing");
            return new Outcome(s, errors, true);
        }

        String species = canonicalSpecies(s.species(), catalog.speciesNames());
        Double speciesConfidence = s.speciesConfidence();
        if (s.species() != null && !s.species().isBlank() && species == null) {
            errors.add("unknown species: " + s.species());
            speciesConfidence = null;
        }

        // The province is stored as the catalogue names it, so filters match; the area is the ward
        // when the post names one, else the old district as a label ("Quận 9 (cũ)").
        VietnamPlaceResolver.Place place = places.resolve(s.province(), s.district(), s.locationText());
        if (blankToNull(s.province()) != null && place.provinceName() == null) {
            errors.add("unknown province: " + s.province());
        }
        boolean located = place.provinceName() != null || place.area() != null;

        PostAnalysisSuggestion clean = new PostAnalysisSuggestion(
                s.category(),
                species,
                blankToNull(s.locationText()),
                place.area(),
                place.provinceName(),
                s.needsRescue(),
                s.needsRescue() ? blankToNull(s.rescueSummary()) : null,
                s.needsRescue() ? s.urgency() : null,
                knownTags(s.tags(), catalog.tagCodes()),
                clamp("category confidence", s.categoryConfidence(), errors),
                species == null ? null : clamp("species confidence", speciesConfidence, errors),
                located ? clamp("location confidence", s.locationConfidence(), errors) : null,
                scamSignals(s.scamSignals(), postText, errors));
        return new Outcome(clean, errors, false);
    }

    /**
     * One signal per kind, only kinds the AI may report, and only with evidence found in the post
     * (compared without diacritics or punctuation, since models often restore accents).
     */
    private static List<ScamSignal> scamSignals(List<ScamSignal> signals, String postText, List<String> errors) {
        if (signals == null) {
            return null; // the model was not asked
        }
        String post = postText == null ? null : CanonicalText.key(postText);
        Map<ScamSignalType, ScamSignal> kept = new LinkedHashMap<>();
        for (ScamSignal signal : signals) {
            if (!ScamSignalType.AI_REPORTABLE.contains(signal.type())) {
                errors.add("scam signal the AI may not report: " + signal.type());
                continue;
            }
            String evidence = blankToNull(signal.evidence());
            String key = CanonicalText.key(evidence);
            if (key == null) {
                errors.add("scam signal without evidence: " + signal.type());
                continue;
            }
            if (post != null && (post.isEmpty() || !post.contains(key))) {
                errors.add("scam evidence not in post: " + signal.type());
                continue;
            }
            String quote = evidence.length() > MAX_EVIDENCE ? evidence.substring(0, MAX_EVIDENCE - 1) + "…" : evidence;
            kept.putIfAbsent(signal.type(), new ScamSignal(signal.type(), signal.source(), signal.weight(), quote));
        }
        return List.copyOf(kept.values());
    }

    private static String canonicalSpecies(String value, List<String> names) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return names.stream().filter(n -> n.equalsIgnoreCase(value.trim())).findFirst().orElse(null);
    }

    private static List<String> knownTags(List<String> tags, List<String> codes) {
        Set<String> allowed = Set.copyOf(codes);
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String tag : tags) {
            String t = tag == null ? "" : tag.trim().toLowerCase(Locale.ROOT);
            if (allowed.contains(t) && result.size() < MAX_TAGS) {
                result.add(t);
            }
        }
        return List.copyOf(result);
    }

    private static Double clamp(String field, Double value, List<String> errors) {
        if (value == null) {
            return null;
        }
        if (value < 0 || value > 1 || value.isNaN()) {
            errors.add(field + " out of [0,1]: " + value);
            return value.isNaN() ? null : Math.max(0, Math.min(1, value));
        }
        return value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
