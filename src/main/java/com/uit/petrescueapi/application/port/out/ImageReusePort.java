package com.uit.petrescueapi.application.port.out;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Finds photos that were uploaded earlier by someone else, by perceptual hash (dHash): a scammer's
 * "injured dog" is often a photo taken from another post. Hashes are computed on first use.
 */
public interface ImageReusePort {

    /** Largest Hamming distance (of 64 bits) still counted as the same photo. */
    int MAX_DISTANCE = 6;

    /** For each of the post's photos, the closest earlier copy uploaded by someone other than {@code authorId}. */
    List<ImageMatch> findEarlierCopies(List<UUID> mediaIds, UUID authorId);

    /** Hashes up to {@code limit} photos that have none yet; returns how many were tried. */
    int hashMissing(int limit);

    record ImageMatch(UUID mediaId, UUID originalMediaId, LocalDateTime originalUploadedAt, int distance) {
    }
}
