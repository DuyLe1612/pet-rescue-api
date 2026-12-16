package com.uit.petrescueapi.domain.valueobject;

/**
 * One reason a post may be a scam.
 *
 * @param type     what was seen
 * @param source   RULE, AI, IMAGE or ACCOUNT
 * @param weight   how likely a scam is if this were the only signal, in (0,1)
 * @param evidence the words of the post that triggered it (rules and AI), or a short description
 */
public record ScamSignal(ScamSignalType type, Source source, double weight, String evidence) {

    public enum Source { RULE, AI, IMAGE, ACCOUNT }
}
