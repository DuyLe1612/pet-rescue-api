package com.uit.petrescueapi.application.dto.followup;

import java.time.LocalDateTime;

/** What the organization did with an answer or a request, as the adopter may see it: staff notes are left out. */
public record FollowupHandlingDto(String status, LocalDateTime firstActionAt, LocalDateTime resolvedAt, String resolution) {
}
