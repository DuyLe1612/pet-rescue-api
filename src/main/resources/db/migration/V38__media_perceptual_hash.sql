-- Perceptual hash (64-bit dHash) of each photo, to find the same photo uploaded again by someone else
-- (scam detection, docs/scam-detection-plan-2026-12-15.md §3.3). phash_at records the attempt, so a
-- photo that cannot be read (deleted at the CDN, unsupported format) is not downloaded again and again.
ALTER TABLE media_files ADD COLUMN IF NOT EXISTS phash    BIGINT;
ALTER TABLE media_files ADD COLUMN IF NOT EXISTS phash_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS idx_media_phash ON media_files (created_at) WHERE phash IS NOT NULL AND is_deleted = FALSE;
CREATE INDEX IF NOT EXISTS idx_media_phash_missing ON media_files (created_at DESC) WHERE phash_at IS NULL AND is_deleted = FALSE;
