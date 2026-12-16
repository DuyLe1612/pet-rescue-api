package com.uit.petrescueapi.domain.valueobject;

/** An admin's decision on a post flagged as a possible scam. Unreviewed posts have none. */
public enum ScamReviewStatus {
    /** Not a scam: the reader notice is hidden and the post leaves the queue. */
    CLEARED,
    /** A scam: the post is removed and the author told why. */
    CONFIRMED
}
