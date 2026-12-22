-- When a refresh token was exchanged for a new one. Two tabs or a retried request can send the same token
-- twice within seconds; that is told apart from a stolen token by how long ago it was rotated.
ALTER TABLE refresh_tokens ADD COLUMN IF NOT EXISTS rotated_at TIMESTAMPTZ;
