package com.uit.petrescueapi.domain.entity;

import lombok.*;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Refresh-token entity stored in the database for token rotation.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RefreshToken {

    private UUID id;
    private UUID userId;
    private String token;
    private LocalDateTime expiresAt;
    private boolean revoked;
    /** When this token was exchanged for a new one; null if it never was, or if the user signed out since. */
    private LocalDateTime rotatedAt;
    private LocalDateTime createdAt;

    public boolean isExpired() {
        return expiresAt.isBefore(LocalDateTime.now());
    }

    /** Retire this token because a new one takes its place. */
    public void rotate() {
        this.revoked = true;
        this.rotatedAt = LocalDateTime.now();
    }

    /** True for a token exchanged moments ago: another tab or a retried request, not a stolen token. */
    public boolean wasRotatedWithin(Duration window) {
        return rotatedAt != null && rotatedAt.isAfter(LocalDateTime.now().minus(window));
    }
}
