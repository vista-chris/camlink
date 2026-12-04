# Database

## Shipped store: SQLite

The runtime uses `node:sqlite` (Node 22+) at `DATABASE_PATH`
(default `./data/camlink.sqlite`). WAL mode and `synchronous=NORMAL` are
enabled. The store is intentionally small: only session metadata and credential
hashes are persisted.

```sql
CREATE TABLE sessions (
  id                   TEXT PRIMARY KEY,
  display_name         TEXT NOT NULL,
  visibility           TEXT NOT NULL CHECK (visibility IN ('public','private')),
  password_hash        TEXT,
  broadcaster_key_hash TEXT NOT NULL,
  viewer_token_hash    TEXT NOT NULL,
  max_viewers          INTEGER NOT NULL,
  created_at           INTEGER NOT NULL,
  expires_at           INTEGER NOT NULL,
  revoked_at           INTEGER,
  rotated_at           INTEGER
);
CREATE INDEX idx_sessions_expires_at ON sessions(expires_at);
CREATE INDEX idx_sessions_revoked_at ON sessions(revoked_at);
```

Timestamps are Unix epoch milliseconds in SQLite. No media, photos, viewer IPs
or passwords are stored. Rows are deleted 24 hours after expiry/revocation.

## PostgreSQL schema (scale-out)

`apps/server/migrations/001_postgres.sql` mirrors the same fields with
`TIMESTAMPTZ` and adds an optional `session_events` audit table. The shipped
server does not import a PostgreSQL driver; adding an async `SessionStore`
implementation is the documented migration path for multiple signaling nodes.

## Redis (presence / scale-out)

Not required for a single node. For multi-node signaling, store session presence
and room ownership in Redis with TTLs, and publish SDP/ICE through pub/sub or
route all sockets for a session to one node. Do not store viewer tokens or TURN
secrets in Redis.

## Backup and retention

- Stop the app or use SQLite's online backup API; copy `.sqlite`, `-wal`, `-shm`.
- Treat backups as sensitive: hashed link/token material is still operationally
  useful to an attacker who also obtains a URL.
- Retention: expiry + 24h. Adjust in `SessionService.cleanup`.
