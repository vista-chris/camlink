/**
 * CamLink shared wire protocol.
 *
 * This file is imported by the Node service, the React receiver and the React
 * studio. It contains types only plus runtime constants that are safe to share.
 */

export const WS_PATH = '/ws';
export const API_PREFIX = '/api';
export const PROTOCOL_VERSION = 1;

export type SessionVisibility = 'public' | 'private';
export type ParticipantRole = 'broadcaster' | 'viewer';

export interface IceServer {
  urls: string | string[];
  username?: string;
  credential?: string;
}

export interface SessionSummary {
  id: string;
  displayName: string;
  visibility: SessionVisibility;
  hasPassword: boolean;
  maxViewers: number;
  createdAt: string;
  expiresAt: string;
}

export interface SessionPolicy {
  maxViewers: number;
  expiresAt: string;
  allowAudio: boolean;
  requirePassword: boolean;
}

export interface CreateSessionRequest {
  displayName?: string;
  visibility?: SessionVisibility;
  password?: string;
  maxViewers?: number;
  expiresInMinutes?: number;
}

export interface CreateSessionResponse {
  session: SessionSummary;
  /** Returned exactly once, at creation. Treat as an admin secret. */
  broadcasterKey: string;
  /** Bearer credential embedded in viewerUrl. Rotating invalidates it. */
  viewerToken: string;
  viewerUrl: string;
  iceServers: IceServer[];
  policy: SessionPolicy;
}

export interface RotateSessionResponse {
  session: SessionSummary;
  viewerToken: string;
  viewerUrl: string;
}

export interface RevokeSessionResponse {
  revoked: true;
}

export interface JoinSessionRequest {
  token: string;
  password?: string;
  displayName?: string;
}

export interface JoinSessionResponse {
  /** Short-lived, audience-scoped, WS credential. */
  grant: string;
  grantExpiresAt: string;
  session: SessionSummary;
  iceServers: IceServer[];
  policy: SessionPolicy;
}

export interface SessionStatusResponse {
  session: SessionSummary;
  sessionState: 'live' | 'waiting' | 'offline' | 'revoked' | 'expired';
  broadcasterConnected: boolean;
  viewers: number;
  viewerLimit: number;
  uptimeSeconds: number;
}

export interface ApiErrorBody {
  error: {
    code: string;
    message: string;
    details?: Record<string, unknown>;
  };
}

/* ------------------------------------------------------------------ */
/* WebSocket messages                                                  */
/* ------------------------------------------------------------------ */

export interface RtcSessionDescriptionPayload {
  type: 'offer' | 'answer';
  sdp: string;
}

export interface RtcIceCandidatePayload {
  candidate: string;
  sdpMid?: string | null;
  sdpMLineIndex?: number | null;
  usernameFragment?: string | null;
}

export type SignalData =
  | { type: 'offer'; sdp: RtcSessionDescriptionPayload }
  | { type: 'answer'; sdp: RtcSessionDescriptionPayload }
  | { type: 'candidate'; candidate: RtcIceCandidatePayload };

export interface BroadcastState {
  resolution?: string;
  fps?: number;
  bitrateKbps?: number;
  droppedFrames?: number;
  latencyMs?: number;
  audioEnabled?: boolean;
  paused?: boolean;
  codec?: string;
  network?: string;
  battery?: number;
  thermal?: 'nominal' | 'fair' | 'serious' | 'critical';
}

export type ClientMessage =
  | { type: 'auth'; credential: string; displayName?: string }
  | { type: 'signal'; target: string; data: SignalData }
  | { type: 'state'; state: BroadcastState }
  | { type: 'ping'; t: number }
  | { type: 'bye' };

export type ServerMessage =
  | {
      type: 'ready';
      protocolVersion: number;
      clientId: string;
      role: ParticipantRole;
      session: SessionSummary;
      policy: SessionPolicy;
      iceServers: IceServer[];
      viewerCount: number;
    }
  | { type: 'auth-error'; code: string; message: string }
  | { type: 'viewer-joined'; viewerId: string; displayName: string; viewerCount: number }
  | { type: 'viewer-left'; viewerId: string; viewerCount: number }
  | { type: 'broadcaster-ready'; viewerCount: number }
  | { type: 'broadcaster-left'; reason: 'disconnected' | 'revoked' | 'replaced' }
  | { type: 'signal'; from: string; data: SignalData }
  | { type: 'viewer-count'; count: number }
  | { type: 'state'; state: BroadcastState }
  | { type: 'session-revoked'; reason: 'revoked' | 'rotated' | 'expired' }
  | { type: 'error'; code: string; message: string }
  | { type: 'pong'; t: number };

export const RESOLUTION_PRESETS = [
  { id: '480p', label: '480p', width: 854, height: 480, note: 'Reliable' },
  { id: '720p', label: 'HD 720p', width: 1280, height: 720, note: 'Recommended' },
  { id: '1440p', label: '2K 1440p', width: 2560, height: 1440, note: 'High detail' },
  { id: '2160p', label: '4K 2160p', width: 3840, height: 2160, note: 'Studio' },
] as const;

export type ResolutionPresetId = (typeof RESOLUTION_PRESETS)[number]['id'];

export const FRAME_RATES = [24, 25, 30, 50, 60] as const;
export type FrameRate = (typeof FRAME_RATES)[number];
