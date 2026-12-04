-- Optional PostgreSQL scale-out schema.
-- The shipped single-node runtime uses SQLite (node:sqlite) for zero-dependency
-- durability. This schema mirrors the repository contract for a Postgres adapter.
CREATE TABLE IF NOT EXISTS sessions (
  id                   TEXT PRIMARY KEY,
  display_name         TEXT NOT NULL,
  visibility           TEXT NOT NULL CHECK (visibility IN ('public', 'private')),
  password_hash        TEXT,
  broadcaster_key_hash TEXT NOT NULL,
  viewer_token_hash    TEXT NOT NULL,
  max_viewers          INTEGER NOT NULL CHECK (max_viewers BETWEEN 1 AND 12),
  created_at           TIMESTAMPTZ NOT NULL,
  expires_at           TIMESTAMPTZ NOT NULL,
  revoked_at           TIMESTAMPTZ,
  rotated_at           TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_sessions_expires_at ON sessions (expires_at);
CREATE INDEX IF NOT EXISTS idx_sessions_revoked_at ON sessions (revoked_at);

CREATE TABLE IF NOT EXISTS session_events (
  id          BIGSERIAL PRIMARY KEY,
  session_id  TEXT NOT NULL REFERENCES sessions (id) ON DELETE CASCADE,
  event_type  TEXT NOT NULL,
  metadata    JSONB NOT NULL DEFAULT '{}'::jsonb,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_session_events_session ON session_events (session_id, created_at DESC);
