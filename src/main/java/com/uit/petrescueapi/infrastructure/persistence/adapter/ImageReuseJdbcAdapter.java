package com.uit.petrescueapi.infrastructure.persistence.adapter;

import com.uit.petrescueapi.application.port.out.CloudStoragePort;
import com.uit.petrescueapi.application.port.out.ImageReusePort;
import com.uit.petrescueapi.infrastructure.image.DHash;
import com.uit.petrescueapi.infrastructure.image.PhotoDownloader;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Photo reuse by dHash in {@code media_files.phash}. Hashes are made on first use (the post's own
 * photos) and by the backfill (everything else). The comparison runs in PostgreSQL with
 * {@code bit_count(a # b)}; a full scan of hashed photos is fine at this size, and a BK-tree or
 * banded index would replace it if the table grew to millions of rows.
 */
@Component
@RequiredArgsConstructor
public class ImageReuseJdbcAdapter implements ImageReusePort {

    private final NamedParameterJdbcTemplate jdbc;
    private final PhotoDownloader downloader;
    private final CloudStoragePort cloudStorage;

    @Override
    public List<ImageMatch> findEarlierCopies(List<UUID> mediaIds, UUID authorId) {
        if (mediaIds.isEmpty()) {
            return List.of();
        }
        hash(jdbc.queryForList("""
                SELECT media_id, public_id FROM media_files
                WHERE media_id IN (:ids) AND phash_at IS NULL AND is_deleted = FALSE
                """, Map.of("ids", mediaIds)));

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("ids", mediaIds)
                .addValue("author", authorId)
                .addValue("max", MAX_DISTANCE);
        // one row per photo of the post: its closest earlier copy by someone else
        return jdbc.query("""
                SELECT DISTINCT ON (m.media_id)
                       m.media_id, o.media_id AS original_id, o.created_at AS original_at,
                       bit_count((m.phash # o.phash)::bit(64)) AS distance
                FROM media_files m
                JOIN media_files o
                  ON o.media_id <> m.media_id
                 AND o.phash IS NOT NULL
                 AND o.is_deleted = FALSE
                 AND o.created_at < m.created_at
                 AND o.uploader_id IS DISTINCT FROM CAST(:author AS uuid)
                 AND o.uploader_id IS DISTINCT FROM m.uploader_id
                 AND bit_count((m.phash # o.phash)::bit(64)) <= :max
                WHERE m.media_id IN (:ids) AND m.phash IS NOT NULL
                ORDER BY m.media_id, distance, o.created_at
                """, params, (rs, i) -> new ImageMatch(
                rs.getObject("media_id", UUID.class),
                rs.getObject("original_id", UUID.class),
                rs.getTimestamp("original_at") == null ? null : rs.getTimestamp("original_at").toLocalDateTime(),
                rs.getInt("distance")));
    }

    @Override
    public int hashMissing(int limit) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT media_id, public_id FROM media_files
                WHERE phash_at IS NULL AND is_deleted = FALSE
                  AND (resource_type IS NULL OR resource_type = 'image')
                ORDER BY created_at DESC
                LIMIT :limit
                """, Map.of("limit", limit));
        hash(rows);
        return rows.size();
    }

    private void hash(List<Map<String, Object>> rows) {
        for (Map<String, Object> row : rows) {
            UUID mediaId = (UUID) row.get("media_id");
            Long phash = downloader.fetch(cloudStorage.buildUrl((String) row.get("public_id"))).map(DHash::of).orElse(null);
            jdbc.update("UPDATE media_files SET phash = :phash, phash_at = :at WHERE media_id = :id",
                    new MapSqlParameterSource()
                            .addValue("phash", phash, java.sql.Types.BIGINT)
                            .addValue("at", new Timestamp(System.currentTimeMillis()))
                            .addValue("id", mediaId));
        }
    }
}
