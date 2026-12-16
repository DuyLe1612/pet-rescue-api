package com.uit.petrescueapi.domain.valueobject;

import java.util.Set;

/**
 * Why a post may be a scam. Content signals come from rules or the AI reading of the post, image
 * reuse from perceptual hashes, account signals from the author's history (they only amplify a
 * content signal, never flag a post on their own).
 */
public enum ScamSignalType {
    /** A bank or e-wallet account number next to a bank, wallet or transfer word. */
    BANK_ACCOUNT,
    /** A deposit, shipping or "keeping" fee asked before the pet is handed over. */
    UPFRONT_FEE,
    /** A price on a pet offered for adoption, or a pet sold. */
    PET_PRICE,
    /** Donations or vet bills paid into a personal account. */
    DONATION_TO_PERSONAL,
    /** Moving the talk to Zalo, inbox or another app to arrange a payment. */
    OFF_PLATFORM_PAYMENT,
    /** Pressure to pay now ("chuyển gấp", "kẻo bé chết"). AI only. */
    URGENT_MONEY_PRESSURE,
    /** An offer too generous to be true (purebred puppy free, only pay the fee). AI only. */
    TOO_GOOD_TO_BE_TRUE,
    /** A photo of the post was uploaded earlier by someone else. */
    IMAGE_REUSED,
    /** Account created less than a week ago. */
    NEW_ACCOUNT,
    /** Email never verified. */
    UNVERIFIED_EMAIL,
    /** No finished rescue and no finished adoption yet. */
    NO_TRACK_RECORD;

    /** Signals that make the post ask readers for money: these show the reader notice. */
    public static final Set<ScamSignalType> PAYMENT = Set.of(
            BANK_ACCOUNT, UPFRONT_FEE, PET_PRICE, DONATION_TO_PERSONAL, OFF_PLATFORM_PAYMENT);

    /** Signals about the author rather than the post. */
    public static final Set<ScamSignalType> ACCOUNT = Set.of(NEW_ACCOUNT, UNVERIFIED_EMAIL, NO_TRACK_RECORD);

    /** The kinds the AI may report (the rest come from rules, hashes or the account). */
    public static final Set<ScamSignalType> AI_REPORTABLE = Set.of(
            UPFRONT_FEE, PET_PRICE, DONATION_TO_PERSONAL, OFF_PLATFORM_PAYMENT, URGENT_MONEY_PRESSURE, TOO_GOOD_TO_BE_TRUE);
}
