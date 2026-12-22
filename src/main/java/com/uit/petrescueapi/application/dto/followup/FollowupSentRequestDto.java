package com.uit.petrescueapi.application.dto.followup;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** A support or return request the adopter sent on their own, outside a check-in. */
public record FollowupSentRequestDto(UUID requestId, List<String> reasons, String note, LocalDateTime createdAt,
                                     FollowupHandlingDto handling) {
}
