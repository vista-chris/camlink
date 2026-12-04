# Architecture

CamLink is a monorepo with a native-first client strategy and a small,
stateless-by-design signaling plane. The browser studio is a first-class
reference broadcaster for desktop/laptop cameras and a functional fallback when
the native app is not installed; it is not the primary mobile product.

```
┌──────────────────────────── phone / tablet ───────────────────────────┐
│  Native camera engine (CameraX / AVFoundation)                         │
│    ├─ preview + still capture + YUV/NV12 frame source                  │
│    ├─ hardware encoder (MediaCodec / VideoToolbox)                     │
│    ├─ WebRTC tracks ── per-viewer PeerConnection ── DTLS-SRTP media    │
│    ├─ NDI output adapter (only if official SDK is compiled)            │
│    └─ clean external-display output (Presentation / UIScreen)          │
│  UI (Compose / SwiftUI) observes engine state; never owns the camera   │
└───────────────┬────────────────────────────────────────────────────────┘
                │ HTTP/WS create/rotate/revoke + signaling on Wi-Fi
┌───────────────▼────────────────────────────────────────────────────────┐
│  Signaling server (Node 22 + TypeScript)                              │
│    REST sessions ─ scrypt + SHA-256 hashes + HMAC grants               │
│    WS hub ─ rooms, roles, viewer limits, expiry, SDP/ICE relay, stats  │
│    SQLite session repository ─ durable, single node                    │
│    ephemeral TURN credentials ─ coturn REST scheme                     │
└───────────────┬────────────────────────────────────────────────────────┘
                │ WS on LAN
┌───────────────▼────────────────────────────────────────────────────────┐
│  Browser receiver (React + TypeScript)                                │
│    join → grant → WS auth → answer offer → <video>                    │
│    clean mode, OBS-safe autoplay/reconnect, transparent background      │
└────────────────────────────────────────────────────────────────────────┘
                │
        WebRTC media path: direct P2P over Wi-Fi; optional LAN TURN if isolated
```

## Monorepo layout

| Path | Responsibility |
|---|---|
| `apps/server` | HTTP API, WS signaling hub, session store, TURN credential minting, static hosting |
| `apps/studio` | Mobile-first browser camera studio (React/TS) |
| `apps/receiver` | OBS Browser Source receiver (React/TS), no app login |
| `shared/protocol.ts` | Wire types and runtime constants used by all JS/TS clients |
| `android` | Kotlin/Compose native broadcaster using CameraX + WebRTC |
| `ios` | SwiftUI native broadcaster using AVFoundation + WebRTC |
| `native/ndi` | Official-SDK-only NDI adapters; absent SDK means UI reports unavailable |
| `deploy` | Optional coturn configuration |
| `tests` | Node unit, signaling integration and Chrome end-to-end suites |
| `docs` | API, deployment, limitations, security, testing, schema |

The server does **not** import UI code, and the camera hooks do not know about
React routing. The browser's `useCamera` owns capture; `useBroadcaster` owns
session and peer negotiation. Native engines follow the same split.

## Deliberate implementation choices

- The signaling plane uses Node's built-in `http` plus the small `ws` package
  rather than Fastify/Nest. This keeps the production bundle at ~77 KB, avoids a
  framework-specific WebSocket upgrade path, and makes the security-sensitive
  relay code auditable in one place. The module boundaries still follow the
  requested architecture.
- The browser apps are React + TypeScript bundled by esbuild. The studio uses
  Tailwind CSS v4 + shadcn/ui primitives (`apps/studio/src/components/ui`) with
  semantic tokens; the lightweight receiver keeps a small hand-authored CSS
  system so OBS loads almost no framework CSS.
- SQLite (`node:sqlite`) is the shipped durable store. PostgreSQL DDL is
  included for scale-out; the server does not pretend to use it.
- `playwright-core` drives the system Chrome for end-to-end tests; no browser
  download is required in CI.

## Session lifecycle

1. `POST /api/sessions` generates a 12-byte session id, a 32-byte broadcaster
   key, and a 32-byte viewer token. Only SHA-256 hashes are stored. An optional
   password is salted/scrypt-hashed.
2. The broadcaster opens `/ws`, sends the key as the first message, and receives
   `ready` with session metadata, policy and ICE servers.
3. A receiver opens `/r/<id>?token=…`, exchanges the token (+ password) for a
   10-minute HMAC grant, then authenticates its own WebSocket.
4. The server emits `viewer-joined` to the broadcaster. The broadcaster creates
   one `RTCPeerConnection` for that viewer, adds camera/audio tracks, creates an
   offer, and sends it through the relay.
5. The receiver sets the remote offer, creates an answer, and both sides trickle
   ICE. Media flows peer-to-peer or through TURN.
6. The broadcaster publishes lightweight telemetry over WS (`state`) for the
   receiver and diagnostics.
7. Rotate creates a new viewer token, disconnects all viewers, and pushes a
   `session-revoked` event. Revoke closes the whole session. Expiry timers close
   live sockets at `expiresAt`, and a cleanup job removes old rows after 24h.

## Multi-viewer model

The shipped server is a signaling relay. Each receiver gets an independent peer
connection and an independently encoded stream from the broadcaster:

- Simple, no media server, no per-minute SFU cost.
- Upload bandwidth scales linearly with viewers.
- Practical limit is 1–4 receivers on mobile, 4–8 on a laptop.
- The UI and API cap `maxViewers` at 12; the browser studio recommends 4.

For larger audiences, replace the mesh with an SFU (LiveKit or mediasoup)
without changing the receiver contract: the broadcaster publishes once to the
SFU, viewers subscribe, and this signaling server becomes the session/auth edge.
The `SessionService` / WS hub are deliberately isolated so that this migration
does not touch the camera engines.

## Persistence and scale-out

The shipped runtime uses `node:sqlite` for zero external dependencies. It is
suitable for one signaling node with a durable volume. A PostgreSQL schema with
identical semantics is provided in `apps/server/migrations/001_postgres.sql` for
a multi-node adapter.

For horizontal scaling:

1. Replace `SqliteSessionStore` with an async PostgreSQL repository.
2. Add Redis pub/sub so a viewer socket can reach the node holding its
   broadcaster, or move rooms to a dedicated signaling service.
3. Use LiveKit/mediasoup for media fan-out.
4. Mint TURN credentials at the edge (already supported) and monitor relay
   bandwidth.

## Security boundaries

- Camera footage and stills never reach the signaling server.
- TURN relays encrypted DTLS-SRTP packets; it cannot decode them.
- Session ids/tokens are random and only hashes are persisted.
- Viewer grants are audience-scoped and short-lived; they cannot act as a
  broadcaster key.
- Password checks use scrypt with per-password salt; comparisons are timing-safe.
- CORS is allowlisted; CSP, `nosniff`, no-referrer and permissions policy are set.
- Per-IP rate limits cover global, creation and join endpoints. WS sockets have
  message budgets and heartbeat termination.
- LAN mode uses HTTP/WS; browser camera APIs still require HTTPS or `localhost`, which is why the phone client is native. OBS consumption works over LAN HTTP. Use HTTPS/WSS only if you add remote access or do not trust the LAN.

## Failure behavior

| Failure | Behavior |
|---|---|
| Signaling socket drops | Broadcaster reconnects with backoff; viewers are re-offered. Receiver page rejoins automatically. |
| Broadcaster drops | Receivers keep their last frame and show a waiting overlay until the phone returns or the session expires/revokes. |
| TURN unavailable | Direct LAN candidates normally work; diagnostics expose the failure. Add a LAN TURN relay only for client-isolated Wi-Fi. |
| Camera busy / permission denied | UI shows an actionable error; streaming is blocked until capture is ready. |
| Bandwidth or CPU pressure | WebRTC congestion control degrades; optional thermal guard reduces the sender bitrate cap after sustained CPU limiting. |
| Session expiry | Server closes sockets with `session-revoked: expired`; clients show an ended state. |
| Photo capture | Uses a separate still pipeline; the encoded video stream is untouched. |
