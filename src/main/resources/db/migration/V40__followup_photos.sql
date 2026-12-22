-- Photos the adopter sends with a check-in, and the adopter's own words on a request, kept apart
-- from the note staff write while handling it.
CREATE TABLE adoption_followup_media (
    followup_id UUID     NOT NULL REFERENCES adoption_followups (followup_id) ON DELETE CASCADE,
    media_id    UUID     NOT NULL REFERENCES media_files (media_id),
    position    SMALLINT NOT NULL,
    PRIMARY KEY (followup_id, media_id)
);

ALTER TABLE followup_alerts ADD COLUMN adopter_note TEXT;

-- Until staff act on a request its note is still what the adopter wrote.
UPDATE followup_alerts SET adopter_note = note WHERE followup_id IS NULL AND first_action_at IS NULL;
