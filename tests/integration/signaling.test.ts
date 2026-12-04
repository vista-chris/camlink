import assert from 'node:assert/strict';
import test from 'node:test';
import type { AddressInfo } from 'node:net';
import { WebSocket } from 'ws';
import type { ClientMessage, CreateSessionResponse, ServerMessage } from '../../shared/protocol.ts';
import { createApp } from '../../apps/server/src/app.ts';
import { SqliteSessionStore } from '../../apps/server/src/store/sessions.ts';
import { SessionService } from '../../apps/server/src/sessions/service.ts';
import { SignalingHub } from '../../apps/server/src/signaling/hub.ts';

interface Harness {
  baseUrl: string;
  close: () => Promise<void>;
}

async function harness(): Promise<Harness> {
  const store = new SqliteSessionStore(':memory:');
  let hub: SignalingHub;
  const sessions = new SessionService(store, {
    viewerCount: (id) => hub?.viewerCount(id) ?? 0,
    broadcasterConnected: (id) => hub?.broadcasterConnected(id) ?? false,
    kickViewers: (id, reason) => hub?.kickViewers(id, reason),
    closeSession: (id, reason) => hub?.closeSession(id, reason),
  });
  hub = new SignalingHub(sessions);
  const server = createApp({ sessions, hub });
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const address = server.address() as AddressInfo;
  return {
    baseUrl: `http://127.0.0.1:${address.port}`,
    close: async () => {
      hub.close();
      await new Promise<void>((resolve) => server.close(() => resolve()));
      store.close();
      await new Promise((resolve) => setTimeout(resolve, 30));
    },
  };
}

async function createSession(baseUrl: string, body: Record<string, unknown> = {}): Promise<CreateSessionResponse> {
  const response = await fetch(`${baseUrl}/api/sessions`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ displayName: 'Test Camera', maxViewers: 3, ...body }),
  });
  assert.equal(response.status, 201);
  return (await response.json()) as CreateSessionResponse;
}

function joinUrl(baseUrl: string, sessionId: string): string {
  return `${baseUrl.replace('http', 'ws')}/ws?session=${sessionId}&role=viewer`;
}

class ProtocolClient {
  readonly socket: WebSocket;
  readonly messages: ServerMessage[] = [];
  private consumed = new Set<ServerMessage>();
  private waiters: Array<{ predicate: (message: ServerMessage) => boolean; resolve: (message: ServerMessage) => void }> = [];

  constructor(url: string) {
    this.socket = new WebSocket(url);
    this.socket.on('message', (raw) => {
      const message = JSON.parse(String(raw)) as ServerMessage;
      this.messages.push(message);
      for (const waiter of [...this.waiters]) {
        if (waiter.predicate(message)) {
          this.waiters = this.waiters.filter((entry) => entry !== waiter);
          waiter.resolve(message);
        }
      }
    });
  }

  async open(): Promise<void> {
    if (this.socket.readyState === WebSocket.OPEN) return;
    await new Promise<void>((resolve, reject) => {
      this.socket.once('open', () => resolve());
      this.socket.once('error', reject);
      setTimeout(() => reject(new Error('socket open timeout')), 3000);
    });
  }

  send(message: ClientMessage): void {
    this.socket.send(JSON.stringify(message));
  }

  waitFor<T extends ServerMessage['type']>(type: T, timeout = 3000): Promise<Extract<ServerMessage, { type: T }>> {
    const existing = this.messages.find((message) => message.type === type && !this.consumed.has(message)) as
      | Extract<ServerMessage, { type: T }>
      | undefined;
    if (existing) {
      this.consumed.add(existing);
      return Promise.resolve(existing);
    }
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error(`timed out waiting for ${type}`)), timeout);
      this.waiters.push({
        predicate: (message) => message.type === type,
        resolve: (message) => {
          clearTimeout(timer);
          this.consumed.add(message);
          resolve(message as Extract<ServerMessage, { type: T }>);
        },
      });
    });
  }

  close(): void {
    this.socket.close();
  }
}

test('session creation, join, signaling relay, rotate and revoke', async () => {
  const app = await harness();
  try {
    const created = await createSession(app.baseUrl);
    assert.match(created.session.id, /^[A-Za-z0-9_-]{16}$/);
    assert.match(created.broadcasterKey, /^bsk_/);
    assert.match(created.viewerUrl, /\/r\/.+\?token=vt_/);

    const publicMeta = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}`);
    assert.equal(publicMeta.status, 200);
    const metaBody = (await publicMeta.json()) as { session: { hasPassword: boolean } };
    assert.equal(metaBody.session.hasPassword, false);

    const wrongToken = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/join`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ token: 'vt_wrong' }),
    });
    assert.equal(wrongToken.status, 401);

    const joined = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/join`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ token: created.viewerToken }),
    });
    assert.equal(joined.status, 200);
    const joinBody = (await joined.json()) as { grant: string };
    assert.ok(joinBody.grant.includes('.'));

    const broadcaster = new ProtocolClient(
      `${app.baseUrl.replace('http', 'ws')}/ws?session=${created.session.id}&role=broadcaster`,
    );
    const viewer = new ProtocolClient(joinUrl(app.baseUrl, created.session.id));
    await Promise.all([broadcaster.open(), viewer.open()]);
    broadcaster.send({ type: 'auth', credential: created.broadcasterKey, displayName: 'Broadcaster' });
    const broadcasterReady = await broadcaster.waitFor('ready');
    assert.equal(broadcasterReady.role, 'broadcaster');

    viewer.send({ type: 'auth', credential: joinBody.grant, displayName: 'OBS' });
    const viewerReady = await viewer.waitFor('ready');
    assert.equal(viewerReady.role, 'viewer');
    const joinedNotice = await broadcaster.waitFor('viewer-joined');
    assert.equal(joinedNotice.displayName, 'OBS');

    const viewerId = joinedNotice.viewerId;
    broadcaster.send({
      type: 'signal',
      target: viewerId,
      data: { type: 'offer', sdp: { type: 'offer', sdp: 'v=0\r\ntest-offer' } },
    });
    const offer = await viewer.waitFor('signal');
    assert.equal(offer.data.type, 'offer');
    assert.equal(offer.from, broadcasterReady.clientId);

    viewer.send({
      type: 'signal',
      target: broadcasterReady.clientId,
      data: { type: 'answer', sdp: { type: 'answer', sdp: 'v=0\r\ntest-answer' } },
    });
    const answer = await broadcaster.waitFor('signal');
    assert.equal(answer.data.type, 'answer');

    broadcaster.send({
      type: 'signal',
      target: viewerId,
      data: {
        type: 'candidate',
        candidate: { candidate: 'candidate:1 1 udp 1 127.0.0.1 5000 typ host', sdpMid: '0', sdpMLineIndex: 0 },
      },
    });
    const candidate = await viewer.waitFor('signal');
    assert.equal(candidate.data.type, 'candidate');

    broadcaster.send({ type: 'state', state: { fps: 30, bitrateKbps: 3500, paused: false } });
    const state = await viewer.waitFor('state');
    assert.equal(state.state.bitrateKbps, 3500);

    // Rotating invalidates the current viewer link and disconnects existing viewers.
    const rotatedResponse = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/rotate`, {
      method: 'POST',
      headers: { authorization: `Bearer ${created.broadcasterKey}` },
      body: '{}',
    });
    assert.equal(rotatedResponse.status, 200);
    const rotated = (await rotatedResponse.json()) as { viewerToken: string; viewerUrl: string };
    assert.notEqual(rotated.viewerToken, created.viewerToken);
    const revoked = await viewer.waitFor('session-revoked');
    assert.equal(revoked.reason, 'rotated');

    const oldLink = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/join`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ token: created.viewerToken }),
    });
    assert.equal(oldLink.status, 401);

    const revokeResponse = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/revoke`, {
      method: 'POST',
      headers: { authorization: `Bearer ${created.broadcasterKey}` },
      body: '{}',
    });
    assert.equal(revokeResponse.status, 200);
    const broadcasterRevoked = await broadcaster.waitFor('session-revoked');
    assert.equal(broadcasterRevoked.reason, 'revoked');

    broadcaster.close();
    viewer.close();
  } finally {
    await app.close();
  }
});

test('private sessions require and verify the password', async () => {
  const app = await harness();
  try {
    const created = await createSession(app.baseUrl, { visibility: 'private', password: 'sunday-service' });

    const noPassword = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/join`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ token: created.viewerToken }),
    });
    assert.equal(noPassword.status, 401);
    assert.equal(((await noPassword.json()) as { error: { code: string } }).error.code, 'password_required');

    const wrongPassword = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/join`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ token: created.viewerToken, password: 'wrong' }),
    });
    assert.equal(wrongPassword.status, 401);
    assert.equal(((await wrongPassword.json()) as { error: { code: string } }).error.code, 'invalid_password');

    const correct = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/join`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ token: created.viewerToken, password: 'sunday-service' }),
    });
    assert.equal(correct.status, 200);

    const statusUnauthorized = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/status`, {
      headers: { authorization: 'Bearer wrong' },
    });
    assert.equal(statusUnauthorized.status, 401);
  } finally {
    await app.close();
  }
});

test('expired, revoked and malformed sessions are rejected', async () => {
  const app = await harness();
  try {
    const created = await createSession(app.baseUrl);
    const missing = await fetch(`${app.baseUrl}/api/sessions/doesnotexist123`);
    assert.equal(missing.status, 404);

    const badBody = await fetch(`${app.baseUrl}/api/sessions`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: '{bad json',
    });
    assert.equal(badBody.status, 400);

    const unauthenticatedRotate = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/rotate`, {
      method: 'POST',
      body: '{}',
    });
    assert.equal(unauthenticatedRotate.status, 401);

    await fetch(`${app.baseUrl}/api/sessions/${created.session.id}/revoke`, {
      method: 'POST',
      headers: { authorization: `Bearer ${created.broadcasterKey}` },
      body: '{}',
    });
    const gone = await fetch(`${app.baseUrl}/api/sessions/${created.session.id}`);
    assert.equal(gone.status, 404);
  } finally {
    await app.close();
  }
});
