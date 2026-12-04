import type { IncomingMessage } from 'node:http';
import type { Duplex } from 'node:stream';
import { WebSocket, WebSocketServer, type RawData } from 'ws';
import type {
  BroadcastState,
  ClientMessage,
  ParticipantRole,
  ServerMessage,
  SessionSummary,
  SignalData,
} from '../../../../shared/protocol.ts';
import { PROTOCOL_VERSION, WS_PATH } from '../../../../shared/protocol.ts';
import { config } from '../config.ts';
import { log } from '../logger.ts';
import { randomId, verifyViewerGrant } from '../security/tokens.ts';
import { SessionService, toSessionSummary } from '../sessions/service.ts';
import { getIceServers } from '../webrtc/ice.ts';

type AuthedRole = ParticipantRole;

interface Peer {
  id: string;
  role: AuthedRole;
  socket: WebSocket;
  sessionId: string;
  displayName: string;
  alive: boolean;
  messageWindowStart: number;
  messageCount: number;
}

interface SessionRoom {
  broadcaster: Peer | null;
  viewers: Map<string, Peer>;
}

const HEARTBEAT_MS = 30_000;
const AUTH_TIMEOUT_MS = 10_000;
const MESSAGE_WINDOW_MS = 10_000;
const MESSAGE_LIMIT = 500;
const MAX_PAYLOAD_BYTES = 256 * 1024;

function send(socket: WebSocket, message: ServerMessage): void {
  if (socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
}

function closeWith(socket: WebSocket, code: number, reason: string, message?: ServerMessage): void {
  if (message) send(socket, message);
  if (socket.readyState === WebSocket.OPEN || socket.readyState === WebSocket.CONNECTING) {
    socket.close(code, reason.slice(0, 120));
  }
}
function isOpen(socket: WebSocket): boolean {
  return socket.readyState === WebSocket.OPEN;
}

function parseJson(raw: RawData): unknown {
  try {
    return JSON.parse(raw.toString());
  } catch {
    return null;
  }
}

function isSignalData(value: unknown): value is SignalData {
  if (!value || typeof value !== 'object') return false;
  const data = value as Record<string, unknown>;
  if (data.type === 'offer' || data.type === 'answer') {
    const sdp = data.sdp as Record<string, unknown> | undefined;
    return Boolean(sdp && typeof sdp.sdp === 'string' && sdp.type === data.type);
  }
  if (data.type === 'candidate') {
    const candidate = data.candidate as Record<string, unknown> | undefined;
    return Boolean(candidate && typeof candidate.candidate === 'string');
  }
  return false;
}

function displayName(value: unknown, fallback: string): string {
  if (typeof value !== 'string') return fallback;
  const clean = value.trim().replace(/\s+/g, ' ').slice(0, 48);
  return clean || fallback;
}

export class SignalingHub {
  private readonly sessions: SessionService;
  private readonly wss: WebSocketServer;
  private readonly rooms = new Map<string, SessionRoom>();
  private readonly peers = new Map<string, Peer>();
  private readonly expiryTimers = new Map<string, NodeJS.Timeout>();
  private heartbeatTimer: NodeJS.Timeout | null = null;

  constructor(sessions: SessionService) {
    this.sessions = sessions;
    this.wss = new WebSocketServer({
      noServer: true,
      maxPayload: MAX_PAYLOAD_BYTES,
      perMessageDeflate: false,
      clientTracking: true,
    });
    this.wss.on('connection', (socket, request) => this.onConnection(socket, request));
    this.heartbeatTimer = setInterval(() => this.heartbeat(), HEARTBEAT_MS);
    this.heartbeatTimer.unref();
  }

  handleUpgrade(request: IncomingMessage, socket: Duplex, head: Buffer): void {
    const url = new URL(request.url ?? '/', 'http://localhost');
    if (url.pathname !== WS_PATH) {
      socket.write('HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n');
      socket.destroy();
      return;
    }
    this.wss.handleUpgrade(request, socket, head, (ws) => {
      this.wss.emit('connection', ws, request);
    });
  }

  viewerCount(sessionId: string): number {
    return this.rooms.get(sessionId)?.viewers.size ?? 0;
  }

  broadcasterConnected(sessionId: string): boolean {
    return Boolean(this.rooms.get(sessionId)?.broadcaster);
  }

  viewerCounts(): Record<string, number> {
    const counts: Record<string, number> = {};
    for (const [sessionId, room] of this.rooms) counts[sessionId] = room.viewers.size;
    return counts;
  }

  kickViewers(sessionId: string, reason: 'revoked' | 'rotated' | 'expired' = 'rotated'): void {
    const room = this.rooms.get(sessionId);
    if (!room) return;
    for (const viewer of room.viewers.values()) {
      closeWith(viewer.socket, 4003, reason, { type: 'session-revoked', reason });
      this.peers.delete(viewer.id);
    }
    room.viewers.clear();
    if (room.broadcaster) {
      send(room.broadcaster.socket, { type: 'viewer-count', count: 0 });
    }
  }

  closeSession(sessionId: string, reason: 'revoked' | 'rotated' | 'expired' = 'revoked'): void {
    const room = this.rooms.get(sessionId);
    if (!room) return;
    if (room.broadcaster) {
      closeWith(room.broadcaster.socket, 4003, reason, { type: 'session-revoked', reason });
      this.peers.delete(room.broadcaster.id);
      room.broadcaster = null;
    }
    for (const viewer of room.viewers.values()) {
      closeWith(viewer.socket, 4003, reason, { type: 'session-revoked', reason });
      this.peers.delete(viewer.id);
    }
    room.viewers.clear();
    this.rooms.delete(sessionId);
    this.clearExpiry(sessionId);
  }

  close(): void {
    if (this.heartbeatTimer) clearInterval(this.heartbeatTimer);
    this.heartbeatTimer = null;
    for (const peer of this.peers.values()) {
      peer.socket.close(1001, 'server shutting down');
    }
    this.wss.close();
    for (const timer of this.expiryTimers.values()) clearTimeout(timer);
    this.expiryTimers.clear();
  }

  private onConnection(socket: WebSocket, request: IncomingMessage): void {
    const url = new URL(request.url ?? '/', 'http://localhost');
    const sessionId = url.searchParams.get('session') ?? '';
    const roleParam = url.searchParams.get('role');
    const role: AuthedRole | null = roleParam === 'broadcaster' || roleParam === 'viewer' ? roleParam : null;

    if (!sessionId || !role) {
      closeWith(socket, 4400, 'bad request', {
        type: 'auth-error',
        code: 'bad_request',
        message: 'A session and role are required.',
      });
      return;
    }

    let peer: Peer | null = null;
    let authed = false;
    const authTimer = setTimeout(() => {
      if (!authed) {
        closeWith(socket, 4401, 'authentication timeout', {
          type: 'auth-error',
          code: 'auth_timeout',
          message: 'Authentication was not completed in time.',
        });
      }
    }, AUTH_TIMEOUT_MS);
    authTimer.unref();

    socket.on('message', (raw) => {
      const parsed = parseJson(raw);
      if (!parsed || typeof parsed !== 'object') {
        send(socket, { type: 'error', code: 'bad_message', message: 'Expected a JSON protocol message.' });
        return;
      }
      const message = parsed as ClientMessage;

      if (!authed) {
        if (message.type !== 'auth' || typeof message.credential !== 'string') {
          closeWith(socket, 4401, 'authentication required', {
            type: 'auth-error',
            code: 'auth_required',
            message: 'The first message must be an auth message.',
          });
          return;
        }
        clearTimeout(authTimer);
        peer = this.authenticate(socket, sessionId, role, message.credential, message.displayName);
        authed = Boolean(peer);
        return;
      }

      if (!peer) return;
      if (!this.withinRateLimit(peer)) {
        closeWith(socket, 4429, 'rate limit', {
          type: 'error',
          code: 'rate_limited',
          message: 'Too many signaling messages.',
        });
        return;
      }

      switch (message.type) {
        case 'auth':
          send(socket, { type: 'error', code: 'already_authenticated', message: 'Already authenticated.' });
          break;
        case 'ping':
          send(socket, { type: 'pong', t: Number(message.t) || Date.now() });
          break;
        case 'signal':
          this.relaySignal(peer, message.target, message.data);
          break;
        case 'state':
          if (peer.role !== 'broadcaster') {
            send(socket, { type: 'error', code: 'forbidden', message: 'Only broadcasters can publish state.' });
            break;
          }
          this.relayState(peer, message.state);
          break;
        case 'bye':
          socket.close(1000, 'bye');
          break;
        default:
          send(socket, { type: 'error', code: 'unknown_message', message: 'Unknown protocol message.' });
      }
    });

    socket.on('pong', () => {
      if (peer) peer.alive = true;
    });

    socket.on('error', (error) => {
      log.warn('websocket error', { sessionId, role, error: error.message });
    });

    socket.on('close', () => {
      clearTimeout(authTimer);
      if (peer) this.removePeer(peer);
    });
  }

  private authenticate(
    socket: WebSocket,
    sessionId: string,
    role: AuthedRole,
    credential: string,
    requestedName: unknown,
  ): Peer | null {
    try {
      this.sessions.validateSocketSession(sessionId);
      if (role === 'broadcaster') {
        this.sessions.authorizeBroadcaster(sessionId, credential);
      } else {
        const grant = verifyViewerGrant(config.grantSecret, credential, sessionId);
        if (!grant) {
          closeWith(socket, 4401, 'invalid grant', {
            type: 'auth-error',
            code: 'invalid_grant',
            message: 'Viewer grant is invalid or expired. Rejoin the session.',
          });
          return null;
        }
      }

      const peer: Peer = {
        id: `${role === 'broadcaster' ? 'bc' : 'vw'}_${randomId(8)}`,
        role,
        socket,
        sessionId,
        displayName: displayName(requestedName, role === 'broadcaster' ? 'Camera' : 'Viewer'),
        alive: true,
        messageWindowStart: Date.now(),
        messageCount: 0,
      };

      const room = this.rooms.get(sessionId) ?? { broadcaster: null, viewers: new Map() };
      this.rooms.set(sessionId, room);
      this.armExpiry(sessionId, this.sessions.validateSocketSession(sessionId).expiresAt);

      if (role === 'broadcaster') {
        if (room.broadcaster) {
          const old = room.broadcaster;
          closeWith(old.socket, 4001, 'replaced', {
            type: 'broadcaster-left',
            reason: 'replaced',
          });
          this.peers.delete(old.id);
        }
        room.broadcaster = peer;
      } else {
        if (room.viewers.size >= this.sessions.validateSocketSession(sessionId).maxViewers) {
          closeWith(socket, 4409, 'session full', {
            type: 'auth-error',
            code: 'session_full',
            message: 'This session has reached its viewer limit.',
          });
          return null;
        }
        room.viewers.set(peer.id, peer);
      }

      this.peers.set(peer.id, peer);

      const record = this.sessions.validateSocketSession(sessionId);
      const session: SessionSummary = toSessionSummary(record);
      send(socket, {
        type: 'ready',
        protocolVersion: PROTOCOL_VERSION,
        clientId: peer.id,
        role,
        session,
        policy: {
          maxViewers: record.maxViewers,
          expiresAt: new Date(record.expiresAt).toISOString(),
          allowAudio: true,
          requirePassword: Boolean(record.passwordHash),
        },
        iceServers: getIceServers(),
        viewerCount: room.viewers.size,
      });

      if (role === 'broadcaster') {
        for (const viewer of room.viewers.values()) {
          send(socket, {
            type: 'viewer-joined',
            viewerId: viewer.id,
            displayName: viewer.displayName,
            viewerCount: room.viewers.size,
          });
          send(viewer.socket, { type: 'broadcaster-ready', viewerCount: room.viewers.size });
        }
      } else if (room.broadcaster) {
        send(room.broadcaster.socket, {
          type: 'viewer-joined',
          viewerId: peer.id,
          displayName: peer.displayName,
          viewerCount: room.viewers.size,
        });
        send(peer.socket, { type: 'broadcaster-ready', viewerCount: room.viewers.size });
      }

      if (room.broadcaster) send(room.broadcaster.socket, { type: 'viewer-count', count: room.viewers.size });
      log.info('peer authenticated', { sessionId, role, peerId: peer.id, viewers: room.viewers.size });
      return peer;
    } catch (error) {
      const message = error instanceof Error ? error.message : 'Authentication failed.';
      closeWith(socket, 4403, 'forbidden', {
        type: 'auth-error',
        code: 'unauthorized',
        message,
      });
      return null;
    }
  }

  private relaySignal(from: Peer, targetId: string, data: unknown): void {
    if (!isSignalData(data)) {
      send(from.socket, { type: 'error', code: 'bad_signal', message: 'Malformed WebRTC signal payload.' });
      return;
    }
    const target = this.peers.get(targetId);
    if (!target || target.sessionId !== from.sessionId) {
      send(from.socket, { type: 'error', code: 'target_not_found', message: 'The peer is no longer connected.' });
      return;
    }
    if (target.role === from.role) {
      send(from.socket, { type: 'error', code: 'invalid_route', message: 'Signals may only cross broadcaster/viewer.' });
      return;
    }
    // Make sure a broadcaster can only signal its own room.
    if (target.role === 'broadcaster' && target.sessionId !== from.sessionId) return;
    send(target.socket, { type: 'signal', from: from.id, data });
  }

  private relayState(from: Peer, state: BroadcastState): void {
    const room = this.rooms.get(from.sessionId);
    if (!room) return;
    if (typeof state !== 'object' || state === null) return;
    for (const viewer of room.viewers.values()) {
      send(viewer.socket, { type: 'state', state });
    }
  }

  private removePeer(peer: Peer): void {
    if (!this.peers.delete(peer.id)) return;
    const room = this.rooms.get(peer.sessionId);
    if (!room) return;
    if (peer.role === 'broadcaster') {
      if (room.broadcaster?.id !== peer.id) return;
      room.broadcaster = null;
      for (const viewer of room.viewers.values()) {
        send(viewer.socket, { type: 'broadcaster-left', reason: 'disconnected' });
      }
      log.info('broadcaster disconnected', { sessionId: peer.sessionId });
      if (room.viewers.size === 0) {
        this.rooms.delete(peer.sessionId);
        this.clearExpiry(peer.sessionId);
      }
      return;
    }

    room.viewers.delete(peer.id);
    if (room.broadcaster) {
      send(room.broadcaster.socket, {
        type: 'viewer-left',
        viewerId: peer.id,
        viewerCount: room.viewers.size,
      });
      if (isOpen(room.broadcaster.socket)) {
        send(room.broadcaster.socket, { type: 'viewer-count', count: room.viewers.size });
      }
    }
    if (!room.broadcaster && room.viewers.size === 0) {
      this.rooms.delete(peer.sessionId);
      this.clearExpiry(peer.sessionId);
    }
  }

  private armExpiry(sessionId: string, expiresAt: number): void {
    if (this.expiryTimers.has(sessionId)) return;
    const delay = Math.max(0, expiresAt - Date.now());
    const timer = setTimeout(() => {
      this.expiryTimers.delete(sessionId);
      this.closeSession(sessionId, 'expired');
      log.info('session expired', { sessionId });
    }, delay);
    timer.unref();
    this.expiryTimers.set(sessionId, timer);
  }

  private clearExpiry(sessionId: string): void {
    const timer = this.expiryTimers.get(sessionId);
    if (timer) clearTimeout(timer);
    this.expiryTimers.delete(sessionId);
  }

  private withinRateLimit(peer: Peer): boolean {
    const now = Date.now();
    if (now - peer.messageWindowStart > MESSAGE_WINDOW_MS) {
      peer.messageWindowStart = now;
      peer.messageCount = 0;
    }
    peer.messageCount += 1;
    return peer.messageCount <= MESSAGE_LIMIT;
  }

  private heartbeat(): void {
    for (const peer of this.peers.values()) {
      if (!peer.alive) {
        peer.socket.terminate();
        continue;
      }
      peer.alive = false;
      try {
        peer.socket.ping();
      } catch {
        peer.socket.terminate();
      }
    }
  }
}
