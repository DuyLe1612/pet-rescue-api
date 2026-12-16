package com.uit.petrescueapi.application.dto.analysis;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.uit.petrescueapi.domain.valueobject.PostCategory;
import com.uit.petrescueapi.domain.valueobject.RescuePriority;
import com.uit.petrescueapi.domain.valueobject.ScamSignal;

import java.util.List;

/**
 * Structured data extracted from a free-text post. Every field may be null except
 * {@code category}; unknown values are null rather than guessed.
 *
 * @param species canonical (English) pet species name from the taxonomy, e.g. "Dog"
 * @param urgency only meaningful when {@code needsRescue}
 * @param scamSignals why the AI thinks the post may be a scam; never shown to the author, who could learn to
 *                    word around it. Empty: the AI read the post and saw none. Null: it was not asked
 *                    (prompt v2 and earlier).
 */
public record PostAnalysisSuggestion(
        PostCategory category,
        String species,
        String locationText,
        String district,
        String province,
        boolean needsRescue,
        String rescueSummary,
        RescuePriority urgency,
        List<String> tags,
        Double categoryConfidence,
        Double speciesConfidence,
        Double locationConfidence,
        @JsonIgnore List<ScamSignal> scamSignals) {

    public PostAnalysisSuggestion {
        tags = tags == null ? List.of() : List.copyOf(tags);
        scamSignals = scamSignals == null ? null : List.copyOf(scamSignals);
    }

    /** A suggestion without scam signals (prompt v2 and earlier). */
    public PostAnalysisSuggestion(PostCategory category, String species, String locationText, String district,
                                  String province, boolean needsRescue, String rescueSummary, RescuePriority urgency,
                                  List<String> tags, Double categoryConfidence, Double speciesConfidence,
                                  Double locationConfidence) {
        this(category, species, locationText, district, province, needsRescue, rescueSummary, urgency, tags,
                categoryConfidence, speciesConfidence, locationConfidence, null);
    }
}
