package com.uit.petrescueapi.domain.repository;

import com.uit.petrescueapi.domain.entity.RefreshToken;

import java.util.Optional;
import java.util.UUID;

/**
 * Domain repository contract for refresh tokens.
 */
public interface RefreshTokenRepository {

    RefreshToken save(RefreshToken token);

    Optional<RefreshToken> findByToken(String token);

    /** Ends every session of the user, including tokens rotated a moment ago. */
    void revokeAllByUserId(UUID userId);
}
