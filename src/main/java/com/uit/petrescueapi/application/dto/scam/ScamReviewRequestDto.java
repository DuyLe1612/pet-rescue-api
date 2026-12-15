package com.uit.petrescueapi.application.dto.scam;

import com.uit.petrescueapi.domain.valueobject.ScamReviewStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** An admin's decision on a flagged post. */
public record ScamReviewRequestDto(@NotNull ScamReviewStatus status, @Size(max = 500) String note) {
}
