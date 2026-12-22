package com.uit.petrescueapi.application.dto.followup;

import com.uit.petrescueapi.domain.valueobject.FollowupAnswers;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/** The five questions, plus an optional note and photos (the adopter's own uploads). If the pet is gone the others may be left out. */
public record FollowupAnswersRequestDto(
        @NotNull Boolean stillHasPet,
        FollowupAnswers.Wellbeing wellbeing,
        FollowupAnswers.Fear fear,
        FollowupAnswers.Incident incident,
        FollowupAnswers.Support support,
        @Size(max = 500) String note,
        @Size(max = 5) List<UUID> mediaIds) {

    public FollowupAnswers toDomain() {
        return new FollowupAnswers(stillHasPet, wellbeing, fear, incident, support, note);
    }
}
