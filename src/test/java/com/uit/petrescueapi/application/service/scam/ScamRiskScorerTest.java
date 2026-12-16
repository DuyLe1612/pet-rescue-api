package com.uit.petrescueapi.application.service.scam;

import com.uit.petrescueapi.domain.valueobject.ScamRiskLevel;
import com.uit.petrescueapi.domain.valueobject.ScamSignal;
import com.uit.petrescueapi.domain.valueobject.ScamSignalType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.uit.petrescueapi.domain.valueobject.ScamSignalType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ScamRiskScorerTest {

    private static ScamSignal rule(ScamSignalType t) {
        return new ScamSignal(t, ScamSignal.Source.RULE, ScamRiskScorer.weight(t), "x");
    }

    private static ScamSignal ai(ScamSignalType t) {
        return new ScamSignal(t, ScamSignal.Source.AI, ScamRiskScorer.AI_WEIGHT, "x");
    }

    private static ScamSignal account(ScamSignalType t) {
        return new ScamSignal(t, ScamSignal.Source.ACCOUNT, ScamRiskScorer.weight(t), "x");
    }

    @Test
    void noSignalsIsLowWithoutNotice() {
        assertThat(ScamRiskScorer.score(List.of(), false)).isEqualTo(ScamRiskScorer.Result.NONE);
    }

    @Test
    void accountSignalsAloneNeverFlagAPost() {
        var r = ScamRiskScorer.score(List.of(account(NEW_ACCOUNT), account(UNVERIFIED_EMAIL), account(NO_TRACK_RECORD)), false);
        assertThat(r.score()).isZero();
        assertThat(r.level()).isEqualTo(ScamRiskLevel.LOW);
        assertThat(r.signals()).isEmpty();
    }

    @Test
    void signalsCombineWithNoisyOr() {
        // 1 - (1-0.5)(1-0.3) = 0.65
        var r = ScamRiskScorer.score(List.of(rule(UPFRONT_FEE), rule(BANK_ACCOUNT)), false);
        assertThat(r.score()).isCloseTo(0.65, within(1e-9));
        assertThat(r.level()).isEqualTo(ScamRiskLevel.MEDIUM);
        assertThat(r.paymentNotice()).isTrue();
    }

    @Test
    void accountSignalsAmplifyContent() {
        // 1 - 0.5 * 0.7 * 0.85 * 0.9 = 0.73225
        var r = ScamRiskScorer.score(List.of(rule(UPFRONT_FEE), rule(BANK_ACCOUNT), account(NEW_ACCOUNT), account(UNVERIFIED_EMAIL)), false);
        assertThat(r.score()).isCloseTo(0.732, within(1e-9));
        assertThat(r.level()).isEqualTo(ScamRiskLevel.HIGH);
    }

    @Test
    void ruleAndAiOnTheSameTypeCountOnce() {
        var both = ScamRiskScorer.score(List.of(rule(UPFRONT_FEE), ai(UPFRONT_FEE)), false);
        assertThat(both.score()).isCloseTo(0.5, within(1e-9));
        assertThat(both.signals()).hasSize(1);
        assertThat(both.signals().get(0).source()).isEqualTo(ScamSignal.Source.RULE);
    }

    @Test
    void trustedCentreHalvesTheRisk() {
        var r = ScamRiskScorer.score(List.of(rule(DONATION_TO_PERSONAL), rule(BANK_ACCOUNT)), true);
        // (1 - 0.6 * 0.7) * 0.5 = 0.29
        assertThat(r.score()).isCloseTo(0.29, within(1e-9));
        assertThat(r.level()).isEqualTo(ScamRiskLevel.LOW);
        assertThat(r.paymentNotice()).isTrue();
    }

    @Test
    void noticeOnlyForPaymentSignals() {
        assertThat(ScamRiskScorer.score(List.of(ai(URGENT_MONEY_PRESSURE)), false).paymentNotice()).isFalse();
        assertThat(ScamRiskScorer.score(List.of(new ScamSignal(IMAGE_REUSED, ScamSignal.Source.IMAGE, 0.5, "x")), false).paymentNotice()).isFalse();
        assertThat(ScamRiskScorer.score(List.of(rule(OFF_PLATFORM_PAYMENT)), false).paymentNotice()).isTrue();
    }

    @Test
    void aRuleSignalTheAiDidNotConfirmIsWeakened() {
        // a post warning about the "phí ship" scam: the rule fires, the AI read it and saw no scam
        var r = ScamRiskScorer.score(List.of(rule(UPFRONT_FEE), account(NO_TRACK_RECORD)), false, true);
        // 1 - (1 - 0.25)(1 - 0.1) = 0.325
        assertThat(r.score()).isCloseTo(0.325, within(1e-9));
        assertThat(r.level()).isEqualTo(ScamRiskLevel.LOW);
        assertThat(r.signals()).filteredOn(s -> s.type() == UPFRONT_FEE).singleElement()
                .satisfies(s -> assertThat(s.weight()).isEqualTo(0.25));
    }

    @Test
    void aRuleSignalTheAiConfirmedKeepsItsWeight() {
        var r = ScamRiskScorer.score(List.of(rule(UPFRONT_FEE), ai(UPFRONT_FEE)), false, true);
        assertThat(r.score()).isCloseTo(0.5, within(1e-9));
    }

    @Test
    void bankAccountsAreNotTheAisToConfirm() {
        var r = ScamRiskScorer.score(List.of(rule(BANK_ACCOUNT)), false, true);
        assertThat(r.score()).isCloseTo(0.3, within(1e-9));
    }

    @Test
    void withoutTheAiNothingIsWeakened() {
        var r = ScamRiskScorer.score(List.of(rule(UPFRONT_FEE)), false, false);
        assertThat(r.score()).isCloseTo(0.5, within(1e-9));
    }

    @Test
    void scoreNeverPassesOne() {
        var all = List.of(rule(UPFRONT_FEE), rule(PET_PRICE), rule(DONATION_TO_PERSONAL), rule(BANK_ACCOUNT),
                rule(OFF_PLATFORM_PAYMENT), ai(URGENT_MONEY_PRESSURE), ai(TOO_GOOD_TO_BE_TRUE),
                new ScamSignal(IMAGE_REUSED, ScamSignal.Source.IMAGE, 0.5, "x"),
                account(NEW_ACCOUNT), account(UNVERIFIED_EMAIL), account(NO_TRACK_RECORD));
        var r = ScamRiskScorer.score(all, false);
        assertThat(r.score()).isLessThanOrEqualTo(1.0).isGreaterThanOrEqualTo(0.99);
        assertThat(r.signals()).hasSize(11);
        assertThat(r.signals().get(0).weight()).isGreaterThanOrEqualTo(r.signals().get(10).weight());
    }
}
