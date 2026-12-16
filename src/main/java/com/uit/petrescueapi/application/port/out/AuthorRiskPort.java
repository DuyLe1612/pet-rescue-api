package com.uit.petrescueapi.application.port.out;

import java.time.LocalDateTime;
import java.util.UUID;

/** What the author's history says about how far to trust a post that asks for money. */
public interface AuthorRiskPort {

    /** Facts about a user; an unknown user gives {@link AuthorFacts#UNKNOWN}. */
    AuthorFacts facts(UUID userId);

    /**
     * @param hasTrackRecord      finished a rescue (approved completion or own case rescued) or an adoption
     * @param trustedCentreMember active member of an approved (ACTIVE) centre
     */
    record AuthorFacts(LocalDateTime createdAt, boolean emailVerified, boolean hasTrackRecord, boolean trustedCentreMember) {

        public static final AuthorFacts UNKNOWN = new AuthorFacts(null, true, true, false);
    }
}
