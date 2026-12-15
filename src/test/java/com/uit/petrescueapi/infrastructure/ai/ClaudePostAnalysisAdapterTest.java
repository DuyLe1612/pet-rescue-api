package com.uit.petrescueapi.infrastructure.ai;

import com.uit.petrescueapi.application.dto.analysis.PostAnalysisSuggestion;
import com.uit.petrescueapi.application.port.out.PostAnalysisPort.Catalog;
import com.uit.petrescueapi.domain.valueobject.PostCategory;
import com.uit.petrescueapi.domain.valueobject.RescuePriority;
import com.uit.petrescueapi.domain.valueobject.ScamSignal;
import com.uit.petrescueapi.domain.valueobject.ScamSignalType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** Pure parts of the Claude adapter — no network, no API cost. */
class ClaudePostAnalysisAdapterTest {

    final Catalog catalog = new Catalog(List.of("Cat", "Dog"), List.of("injured", "rescue"));

    @Test
    void outputSchemaPassesTheSdkStructuredOutputValidation() {
        // class initialisation runs the SDK's local schema validation for ModelOutput
        assertThatCode(() -> PostAnalysisContract.OUTPUT_FORMAT.validate()).doesNotThrowAnyException();
        assertThat(PostAnalysisContract.OUTPUT_FORMAT.schema().toString())
                .contains("category").contains("needsRescue").contains("RESCUE");
    }

    @Test
    void requestUsesTheChosenModel() {
        assertThat(ClaudePostAnalysisAdapter.requestParams("x", catalog, "claude-sonnet-5-5").model().asString())
                .isEqualTo("claude-sonnet-5-5");
    }

    @Test
    void serverFallbackIsSentOnlyForModelsThatHaveIt() {
        assertThat(ClaudePostAnalysisAdapter.requestParams("x", catalog, "claude-opus-5-5")._additionalBodyProperties())
                .containsKey("fallbacks");
        assertThat(ClaudePostAnalysisAdapter.requestParams("x", catalog, "claude-haiku-5-5")._additionalBodyProperties())
                .doesNotContainKey("fallbacks");
    }

    @Test
    void systemPromptIsDeterministicAndListsTheCatalog() {
        String a = PostAnalysisContract.systemPrompt(catalog);
        String b = PostAnalysisContract.systemPrompt(new Catalog(List.of("Cat", "Dog"), List.of("injured", "rescue")));

        assertThat(a).isEqualTo(b);                     // byte-stable → cacheable prefix
        assertThat(a).contains("Cat, Dog").contains("injured, rescue");
        assertThat(a).contains("RESCUE").contains("Quận 9").contains("Teencode");
    }

    @Test
    void parsesModelJsonIntoSuggestion() {
        String json = """
                {"category":"RESCUE","species":"Dog","locationText":"Q7","district":"Quận 7","province":"",
                 "needsRescue":true,"rescueSummary":"Possible leg injury","urgency":"HIGH",
                 "tags":["injured"],"categoryConfidence":0.95,"speciesConfidence":0.9,"locationConfidence":0.8}
                """;

        PostAnalysisSuggestion s = PostAnalysisContract.toSuggestion(PostAnalysisContract.parse(json));

        assertThat(s.category()).isEqualTo(PostCategory.RESCUE);
        assertThat(s.species()).isEqualTo("Dog");
        assertThat(s.district()).isEqualTo("Quận 7");
        assertThat(s.urgency()).isEqualTo(RescuePriority.HIGH);
        assertThat(s.tags()).containsExactly("injured");
        assertThat(s.categoryConfidence()).isEqualTo(0.95);
    }

    @Test
    void scamSignalsBecomeAiSignals() {
        var out = new PostAnalysisContract.ModelOutput(PostCategory.ADOPTION, "", "", "", "", false, "",
                PostAnalysisContract.Urgency.NONE, List.of(), 0.9, 0.0, 0.0,
                List.of(new PostAnalysisContract.ScamSignalOutput(PostAnalysisContract.ScamKind.UPFRONT_FEE, " phí ship 300k "),
                        new PostAnalysisContract.ScamSignalOutput(null, "x")));

        var signals = PostAnalysisContract.toSuggestion(out).scamSignals();

        assertThat(signals).singleElement().satisfies(s -> {
            assertThat(s.type()).isEqualTo(com.uit.petrescueapi.domain.valueobject.ScamSignalType.UPFRONT_FEE);
            assertThat(s.source()).isEqualTo(com.uit.petrescueapi.domain.valueobject.ScamSignal.Source.AI);
            assertThat(s.evidence()).isEqualTo("phí ship 300k");
        });
    }

    @Test
    void malformedScamSignalsDoNotCostTheRestOfTheAnswer() {
        String base = """
                {"category":"ADOPTION","species":"Cat","locationText":"","district":"","province":"",
                 "needsRescue":false,"rescueSummary":"","urgency":"NONE","tags":[],
                 "categoryConfidence":0.9,"speciesConfidence":0.9,"locationConfidence":0,
                 "scamSignals":%s}
                """;

        // bare type names (seen from gpt-oss): kept without evidence, so the validator drops them
        var names = PostAnalysisContract.toSuggestion(PostAnalysisContract.parse(base.formatted("[\"PET_PRICE\", \"NOT_A_KIND\"]")));
        // one object instead of a list
        var single = PostAnalysisContract.toSuggestion(PostAnalysisContract.parse(
                base.formatted("{\"type\":\"upfront_fee\",\"evidence\":\"chuyển trước 500k\"}")));
        // something else entirely
        var junk = PostAnalysisContract.toSuggestion(PostAnalysisContract.parse(base.formatted("42")));

        assertThat(names.category()).isEqualTo(PostCategory.ADOPTION);
        assertThat(names.scamSignals()).extracting(ScamSignal::type).containsExactly(ScamSignalType.PET_PRICE);
        assertThat(names.scamSignals().get(0).evidence()).isEmpty();
        assertThat(single.scamSignals()).singleElement()
                .satisfies(s -> assertThat(s.evidence()).isEqualTo("chuyển trước 500k"))
                .extracting(ScamSignal::type).isEqualTo(ScamSignalType.UPFRONT_FEE);
        assertThat(junk.species()).isEqualTo("Cat");
        assertThat(junk.scamSignals()).isEmpty();
    }

    @Test
    void schemaAsksForScamSignals() {
        assertThat(PostAnalysisContract.OUTPUT_FORMAT.schema().toString()).contains("scamSignals", "UPFRONT_FEE");
        assertThat(PostAnalysisContract.PROMPT_VERSION).isEqualTo(3);
    }

    @Test
    void emptyStringsMeanUnknown() {
        var out = new PostAnalysisContract.ModelOutput(PostCategory.GENERAL, "", "", "", "", false, "",
                PostAnalysisContract.Urgency.NONE, List.of(), 0.6, 0.0, 0.0, null);

        PostAnalysisSuggestion s = PostAnalysisContract.toSuggestion(out);

        assertThat(s.scamSignals()).isEmpty();
        assertThat(s.species()).isNull();
        assertThat(s.district()).isNull();
        assertThat(s.urgency()).isNull();
        assertThat(s.speciesConfidence()).isNull();     // no species → no species confidence
    }
}
