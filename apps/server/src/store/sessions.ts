import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import type { SessionVisibility } from '../../../../shared/protocol.ts';

interface Statement {
  run(...params: unknown[]): { changes: number | bigint };
  get(...params: unknown[]): Record<string, unknown> | undefined;
  all(...params: unknown[]): Record<string, unknown>[];
}

interface Database {
  exec(sql: string): void;
  prepare(sql: string): Statement;
  close(): void;
}

interface SqliteModule {
  DatabaseSync: new (path: string) => Database;
}

const require = createRequire(import.meta.url);
const { DatabaseSync } = require('node:sqlite') as SqliteModule;

export interface SessionRecord {
  id: string;
  displayName: string;
  visibility: SessionVisibility;
  passwordHash: string | null;
  broadcasterKeyHash: string;
  viewerTokenHash: string;
  maxViewers: number;
  createdAt: number;
  expiresAt: number;
  revokedAt: number | null;
  rotatedAt: number | null;
}

export interface CreateSessionRecord {
  id: string;
  displayName: string;
  visibility: SessionVisibility;
  passwordHash: string | null;
  broadcasterKeyHash: string;
  viewerTokenHash: string;
  maxViewers: number;
  createdAt: number;
  expiresAt: number;
}

export interface SessionStore {
  insert(record: CreateSessionRecord): void;
  get(id: string): SessionRecord | null;
  updateViewerTokenHash(id: string, viewerTokenHash: string, rotatedAt: number): void;
  revoke(id: string, revokedAt: number): void;
  deleteOlderThan(cutoff: number): number;
  countActive(now: number): number;
  close(): void;
}

const SCHEMA = `
CREATE TABLE IF NOT EXISTS sessions (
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
CREATE INDEX IF NOT EXISTS idx_sessions_expires_at ON sessions(expires_at);
CREATE INDEX IF NOT EXISTS idx_sessions_revoked_at ON sessions(revoked_at);
`;

function rowToRecord(row: Record<string, unknown>): SessionRecord {
  return {
    id: String(row.id),
    displayName: String(row.display_name),
    visibility: row.visibility === 'private' ? 'private' : 'public',
    passwordHash: row.password_hash == null ? null : String(row.password_hash),
    broadcasterKeyHash: String(row.broadcaster_key_hash),
    viewerTokenHash: String(row.viewer_token_hash),
    maxViewers: Number(row.max_viewers),
    createdAt: Number(row.created_at),
    expiresAt: Number(row.expires_at),
    revokedAt: row.revoked_at == null ? null : Number(row.revoked_at),
    rotatedAt: row.rotated_at == null ? null : Number(row.rotated_at),
  };
}

export class SqliteSessionStore implements SessionStore {
  private readonly db: Database;

  constructor(databasePath: string) {
    if (databasePath !== ':memory:') {
      const resolved = path.resolve(databasePath);
      fs.mkdirSync(path.dirname(resolved), { recursive: true });
      this.db = new DatabaseSync(resolved);
    } else {
      this.db = new DatabaseSync(':memory:');
    }
    this.db.exec('PRAGMA journal_mode = WAL;');
    this.db.exec('PRAGMA synchronous = NORMAL;');
    this.db.exec('PRAGMA foreign_keys = ON;');
    this.db.exec(SCHEMA);
  }

  insert(record: CreateSessionRecord): void {
    this.db
      .prepare(
        `INSERT INTO sessions (
          id, display_name, visibility, password_hash, broadcaster_key_hash,
          viewer_token_hash, max_viewers, created_at, expires_at, revoked_at, rotated_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, NULL)`,
      )
      .run(
        record.id,
        record.displayName,
        record.visibility,
        record.passwordHash,
        record.broadcasterKeyHash,
        record.viewerTokenHash,
        record.maxViewers,
        record.createdAt,
        record.expiresAt,
      );
  }

  get(id: string): SessionRecord | null {
    const row = this.db.prepare('SELECT * FROM sessions WHERE id = ?').get(id);
    return row ? rowToRecord(row) : null;
  }

  updateViewerTokenHash(id: string, viewerTokenHash: string, rotatedAt: number): void {
    this.db
      .prepare('UPDATE sessions SET viewer_token_hash = ?, rotated_at = ? WHERE id = ?')
      .run(viewerTokenHash, rotatedAt, id);
  }

  revoke(id: string, revokedAt: number): void {
    this.db
      .prepare('UPDATE sessions SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL')
      .run(revokedAt, id);
  }

  deleteOlderThan(cutoff: number): number {
    const result = this.db
      .prepare('DELETE FROM sessions WHERE expires_at < ? OR (revoked_at IS NOT NULL AND revoked_at < ?)')
      .run(cutoff, cutoff);
    return Number(result.changes);
  }

  countActive(now: number): number {
    const row = this.db
      .prepare('SELECT COUNT(*) AS count FROM sessions WHERE revoked_at IS NULL AND expires_at > ?')
      .get(now);
    return Number(row?.count ?? 0);
  }

  close(): void {
    this.db.close();
  }
}
