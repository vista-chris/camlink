import type {
  CreateSessionRequest,
  CreateSessionResponse,
  JoinSessionResponse,
  RotateSessionResponse,
  SessionStatusResponse,
  SessionSummary,
} from '../../../../shared/protocol.ts';
import { config } from '../config.ts';
import { getIceServers } from '../webrtc/ice.ts';
import {
  hashPassword,
  hashToken,
  issueViewerGrant,
  randomId,
  randomToken,
  verifyPassword,
  verifyTokenHash,
} from '../security/tokens.ts';
import type { SessionRecord, SessionStore } from '../store/sessions.ts';

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly details?: Record<string, unknown>;

  constructor(status: number, code: string, message: string, details?: Record<string, unknown>) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.details = details;
  }
}

export interface SessionEvents {
  viewerCount(sessionId: string): number;
  broadcasterConnected(sessionId: string): boolean;
  kickViewers(sessionId: string, reason: 'revoked' | 'rotated' | 'expired'): void;
  closeSession(sessionId: string, reason: 'revoked' | 'rotated' | 'expired'): void;
}

const DISPLAY_NAME_MAX = 60;

function cleanDisplayName(value: string | undefined): string {
  const trimmed = (value ?? '').trim().replace(/\s+/g, ' ');
  if (!trimmed) return 'CamLink Camera';
  return trimmed.slice(0, DISPLAY_NAME_MAX);
}

function summary(record: SessionRecord): SessionSummary {
  return {
    id: record.id,
    displayName: record.displayName,
    visibility: record.visibility,
    hasPassword: Boolean(record.passwordHash),
    maxViewers: record.maxViewers,
    createdAt: new Date(record.createdAt).toISOString(),
    expiresAt: new Date(record.expiresAt).toISOString(),
  };
}

function isActive(record: SessionRecord, now = Date.now()): boolean {
  return record.revokedAt === null && record.expiresAt > now;
}

function assertActive(record: SessionRecord | null, sessionId: string): asserts record is SessionRecord {
  if (!record || record.revokedAt !== null) {
    throw new ApiError(404, 'session_not_found', 'This streaming session does not exist or has been revoked.');
  }
  if (record.expiresAt <= Date.now()) {
    throw new ApiError(410, 'session_expired', 'This streaming session has expired.');
  }
  void sessionId;
}

export class SessionService {
  private readonly store: SessionStore;
  private readonly events: SessionEvents;

  constructor(store: SessionStore, events: SessionEvents) {
    this.store = store;
    this.events = events;
  }

  create(input: CreateSessionRequest, requestOrigin: string): CreateSessionResponse {
    const now = Date.now();
    const visibility = input.visibility === 'private' ? 'private' : 'public';
    const password = input.password?.trim();
    if (visibility === 'private' && (!password || password.length < 6)) {
      throw new ApiError(400, 'weak_password', 'Private sessions require a password of at least 6 characters.');
    }
    if (visibility === 'public' && password) {
      throw new ApiError(400, 'unexpected_password', 'Set visibility to private to use a password.');
    }
    if (password && password.length > 72) {
      throw new ApiError(400, 'password_too_long', 'Password must be 72 characters or fewer.');
    }

    const maxViewers = Math.min(12, Math.max(1, Math.trunc(input.maxViewers ?? 4)));
    const ttlMinutes = Math.min(
      config.maxSessionTtlMinutes,
      Math.max(5, Math.trunc(input.expiresInMinutes ?? config.sessionTtlMinutes)),
    );

    const id = randomId(12);
    const broadcasterKey = randomToken('bsk', 32);
    const viewerToken = randomToken('vt', 32);

    this.store.insert({
      id,
      displayName: cleanDisplayName(input.displayName),
      visibility,
      passwordHash: password ? hashPassword(password) : null,
      broadcasterKeyHash: hashToken(broadcasterKey),
      viewerTokenHash: hashToken(viewerToken),
      maxViewers,
      createdAt: now,
      expiresAt: now + ttlMinutes * 60_000,
    });

    const record = this.store.get(id);
    if (!record) throw new ApiError(500, 'session_create_failed', 'Unable to create session.');

    return {
      session: summary(record),
      broadcasterKey,
      viewerToken,
      viewerUrl: this.viewerUrl(record.id, viewerToken, requestOrigin),
      iceServers: getIceServers(),
      policy: {
        maxViewers,
        expiresAt: new Date(record.expiresAt).toISOString(),
        allowAudio: true,
        requirePassword: visibility === 'private',
      },
    };
  }

  getPublic(sessionId: string): SessionSummary {
    const record = this.store.get(sessionId);
    if (!record || !isActive(record)) {
      throw new ApiError(404, 'session_not_found', 'This streaming session does not exist or has been revoked.');
    }
    return summary(record);
  }

  join(sessionId: string, token: string, password?: string): JoinSessionResponse {
    const record = this.store.get(sessionId);
    assertActive(record, sessionId);
    if (!verifyTokenHash(token, record.viewerTokenHash)) {
      throw new ApiError(401, 'invalid_token', 'This viewer link is invalid. Ask the broadcaster to share a fresh link.');
    }
    if (record.passwordHash) {
      if (!password) {
        throw new ApiError(401, 'password_required', 'This stream is password protected.');
      }
      if (!verifyPassword(password, record.passwordHash)) {
        throw new ApiError(401, 'invalid_password', 'The stream password is incorrect.');
      }
    }
    if (this.events.viewerCount(record.id) >= record.maxViewers) {
      throw new ApiError(409, 'session_full', 'This stream has reached its viewer limit.');
    }

    const { grant, payload } = issueViewerGrant(config.grantSecret, record.id, 600);
    return {
      grant,
      grantExpiresAt: new Date(payload.exp * 1000).toISOString(),
      session: summary(record),
      iceServers: getIceServers(),
      policy: {
        maxViewers: record.maxViewers,
        expiresAt: new Date(record.expiresAt).toISOString(),
        allowAudio: true,
        requirePassword: Boolean(record.passwordHash),
      },
    };
  }

  authorizeBroadcaster(sessionId: string, bearer: string): SessionRecord {
    const record = this.store.get(sessionId);
    assertActive(record, sessionId);
    if (!verifyTokenHash(bearer, record.broadcasterKeyHash)) {
      throw new ApiError(401, 'invalid_broadcaster_key', 'Broadcaster credentials are invalid.');
    }
    return record;
  }

  status(sessionId: string, bearer: string): SessionStatusResponse {
    const record = this.authorizeBroadcaster(sessionId, bearer);
    const viewers = this.events.viewerCount(record.id);
    const broadcasterConnected = this.events.broadcasterConnected(record.id);
    const state = broadcasterConnected ? 'live' : 'offline';
    return {
      session: summary(record),
      sessionState: state,
      broadcasterConnected,
      viewers,
      viewerLimit: record.maxViewers,
      uptimeSeconds: Math.max(0, Math.floor((Date.now() - record.createdAt) / 1000)),
    };
  }

  rotate(sessionId: string, bearer: string, requestOrigin: string): RotateSessionResponse {
    const record = this.authorizeBroadcaster(sessionId, bearer);
    const viewerToken = randomToken('vt', 32);
    this.store.updateViewerTokenHash(record.id, hashToken(viewerToken), Date.now());
    this.events.kickViewers(record.id, 'rotated');
    const updated = this.store.get(record.id);
    if (!updated) throw new ApiError(500, 'session_missing', 'Session disappeared while rotating link.');
    return {
      session: summary(updated),
      viewerToken,
      viewerUrl: this.viewerUrl(updated.id, viewerToken, requestOrigin),
    };
  }

  revoke(sessionId: string, bearer: string): void {
    this.authorizeBroadcaster(sessionId, bearer);
    this.store.revoke(sessionId, Date.now());
    this.events.closeSession(sessionId, 'revoked');
  }

  validateSocketSession(sessionId: string): SessionRecord {
    const record = this.store.get(sessionId);
    assertActive(record, sessionId);
    return record;
  }

  cleanup(): number {
    // Keep expired/revoked rows for a day for debugging, then remove them.
    return this.store.deleteOlderThan(Date.now() - 24 * 60 * 60 * 1000);
  }

  counts(): { activeSessions: number } {
    return { activeSessions: this.store.countActive(Date.now()) };
  }

  private viewerUrl(sessionId: string, token: string, requestOrigin: string): string {
    const base = config.publicBaseUrl || requestOrigin;
    const url = new URL(`/r/${encodeURIComponent(sessionId)}`, base);
    url.searchParams.set('token', token);
    return url.toString();
  }
}

export function bearerToken(header: string | undefined): string {
  if (!header) throw new ApiError(401, 'missing_authorization', 'Missing bearer credential.');
  const [scheme, value] = header.split(/\s+/, 2);
  if (scheme?.toLowerCase() !== 'bearer' || !value) {
    throw new ApiError(401, 'invalid_authorization', 'Expected an Authorization: Bearer credential header.');
  }
  return value;
}

export { summary as toSessionSummary };
