# CamLink LAN API & Signaling Protocol

**Version:** 1 · **Base URL:** `http://192.168.1.20:8787` (your computer's LAN IP) · **Content type:** `application/json`

The broadcaster creates a session over HTTP on the local network, authenticates a WebSocket with a
broadcaster key, and answers one WebRTC offer per receiver. The receiver joins
with the bearer token embedded in its URL, receives a short-lived WebSocket
grant, and answers the broadcaster's offer. Media never traverses the API
server; only SDP and ICE candidates do.

```
phone ──HTTP/WS on Wi-Fi──▶ signaling ──HTTP/WS on Wi-Fi──▶ OBS receiver
   │                                            │
   └──────────── WebRTC media (SRTP) ───────────┘
                 direct, or via TURN
```

## Authentication model

| Credential | Prefix | Lifetime | Where it lives |
|---|---|---|---|
| Broadcaster key | `bsk_…` | Session lifetime | Phone memory only; returned once at creation |
| Viewer token | `vt_…` | Until rotation/revocation/expiry | Browser Source URL |
| Viewer grant | opaque `payload.signature` | 10 minutes | Memory of receiver page; used only to authenticate WS |
| Stream password | user supplied | Session lifetime | Stored as salted scrypt hash; never returned by API |

Only SHA-256 hashes of broadcaster keys and viewer tokens are stored. Viewer
grants are HMAC-SHA256 signed by `GRANT_SECRET` and scoped to a session id and
the `viewer` role. Session ids and tokens use `crypto.randomBytes`, are
unguessable, and are never sequential.

> Treat a viewer URL as a broadcast key. Anyone with the URL (and password, for
> private sessions) can watch. Rotate the link to invalidate every distribution
> copy immediately.
>
> OBS cannot type a password interactively. For private sessions the studio's
> “Copy for OBS” appends the password as a URL fragment (`#p=…`). Fragments are
> not sent to the server or proxy access logs, but the full URL is still a
> secret and should be stored like one. The normal viewer link never contains
> the password.

---

## REST endpoints

### `GET /api/health`

Unauthenticated liveness/readiness payload. Suitable for load balancers and the
container health check.

```json
{
  "status": "ok",
  "version": "0.1.0",
  "protocolVersion": 1,
  "uptimeSeconds": 184,
  "activeSessions": 2,
  "turnConfigured": true
}
```

`GET /healthz` returns plain `ok` for simple probes.

### `GET /api/config`

Public WebRTC client configuration. TURN credentials are time-limited and
minted per request.

```json
{
  "protocolVersion": 1,
  "iceServers": [
    { "urls": "stun:stun.l.google.com:19302" },
    {
      "urls": ["turn:192.168.1.20:3478?transport=udp"],
      "username": "1760000000:camlink",
      "credential": "base64-hmac-sha1"
    }
  ],
  "maxViewers": 12,
  "maxSessionTtlMinutes": 1440
}
```

### `POST /api/sessions`

Creates a broadcast session. No account is required.

```json
{
  "displayName": "CamLink Camera",
  "visibility": "public",
  "password": "optional-private-password",
  "maxViewers": 4,
  "expiresInMinutes": 480
}
```

- `visibility`: `public` = link-only; `private` = password also required.
- `password`: required for private, 6–72 characters, rejected for public.
- `maxViewers`: 1–12 (clamped). WebRTC mesh is not intended for large audiences.
- `expiresInMinutes`: 5–`MAX_SESSION_TTL_MINUTES`; defaults to `SESSION_TTL_MINUTES`.

**201 Created**

```json
{
  "session": {
    "id": "QzHRn9eyZKwiXhbi",
    "displayName": "CamLink Camera",
    "visibility": "public",
    "hasPassword": false,
    "maxViewers": 4,
    "createdAt": "2026-01-01T12:00:00.000Z",
    "expiresAt": "2026-01-01T20:00:00.000Z"
  },
  "broadcasterKey": "bsk_…",
  "viewerToken": "vt_…",
  "viewerUrl": "http://192.168.1.20:8787/r/QzHRn9eyZKwiXhbi?token=vt_…",
  "iceServers": [{ "urls": "stun:stun.l.google.com:19302" }],
  "policy": {
    "maxViewers": 4,
    "expiresAt": "2026-01-01T20:00:00.000Z",
    "allowAudio": true,
    "requirePassword": false
  }
}
```

The `broadcasterKey` is returned **once**. Do not log it or store it on a server.

### `GET /api/sessions/:id`

Returns public metadata for an active session. Used by diagnostics. Does not
reveal tokens, passwords, counts or media.

```json
{ "session": { "id": "…", "displayName": "…", "visibility": "public", "hasPassword": false, "maxViewers": 4, "createdAt": "…", "expiresAt": "…" } }
```

### `POST /api/sessions/:id/join`

Exchanges a viewer token (and password when required) for a 10-minute
WebSocket grant. The token remains the long-lived distribution credential.

```json
{ "token": "vt_…", "password": "optional", "displayName": "OBS Browser Source" }
```

**200 OK**

```json
{
  "grant": "eyJ2Ijox….<hmac>",
  "grantExpiresAt": "2026-01-01T12:10:00.000Z",
  "session": { "…": "SessionSummary" },
  "iceServers": [{ "urls": "stun:…" }],
  "policy": { "maxViewers": 4, "expiresAt": "…", "allowAudio": true, "requirePassword": false }
}
```

Error semantics:

| HTTP | `error.code` | Meaning |
|---|---|---|
| 401 | `invalid_token` | Token does not match the current viewing link |
| 401 | `password_required` | Private session; provide `password` |
| 401 | `invalid_password` | Password did not verify |
| 404 | `session_not_found` | Unknown, revoked, or expired session |
| 410 | `session_expired` | Expiry passed |
| 409 | `session_full` | Viewer limit reached |
| 429 | `join_rate_limited` | Per-IP join attempts exceeded |

### `GET /api/sessions/:id/status`

`Authorization: Bearer <broadcasterKey>`

```json
{
  "session": { "…": "SessionSummary" },
  "sessionState": "live",
  "broadcasterConnected": true,
  "viewers": 1,
  "viewerLimit": 4,
  "uptimeSeconds": 322
}
```

### `POST /api/sessions/:id/rotate`

`Authorization: Bearer <broadcasterKey>`

Creates a new viewer token, disconnects current viewers with
`session-revoked: rotated`, and preserves the broadcaster socket.

```json
{ "session": { "…": "SessionSummary" }, "viewerToken": "vt_new…", "viewerUrl": "http://192.168.1.20:8787/r/…?token=vt_new…" }
```

### `POST /api/sessions/:id/revoke`

`Authorization: Bearer <broadcasterKey>`

Revokes the session, closes broadcaster and viewer sockets with
`session-revoked: revoked`, and returns `{ "revoked": true }`.

---

## WebSocket signaling

`ws://192.168.1.20:8787/ws?session=<sessionId>&role=broadcaster|viewer`

The first frame must be an auth frame within 10 seconds. The server never
creates an offer; the broadcaster does, once per `viewer-joined` event.

### Client → server

```json
{ "type": "auth", "credential": "bsk_… or viewerGrant", "displayName": "Phone" }
{ "type": "signal", "target": "vw_…", "data": { "type": "offer", "sdp": { "type": "offer", "sdp": "v=0…" } } }
{ "type": "signal", "target": "bc_…", "data": { "type": "answer", "sdp": { "type": "answer", "sdp": "v=0…" } } }
{ "type": "signal", "target": "vw_…", "data": { "type": "candidate", "candidate": { "candidate": "candidate:…", "sdpMid": "0", "sdpMLineIndex": 0 } } }
{ "type": "state", "state": { "resolution": "1280×720", "fps": 30, "bitrateKbps": 3500, "paused": false, "network": "wifi" } }
{ "type": "ping", "t": 1760000000000 }
{ "type": "bye" }
```

The server rejects signal messages that cross roles incorrectly, target a peer
outside the session, or exceed the 500-message/10-second socket budget.

### Server → client

```json
{ "type": "ready", "protocolVersion": 1, "clientId": "bc_…", "role": "broadcaster", "session": {…}, "policy": {…}, "iceServers": […], "viewerCount": 1 }
{ "type": "viewer-joined", "viewerId": "vw_…", "displayName": "OBS Browser Source", "viewerCount": 1 }
{ "type": "viewer-left", "viewerId": "vw_…", "viewerCount": 0 }
{ "type": "viewer-count", "count": 0 }
{ "type": "broadcaster-ready", "viewerCount": 1 }
{ "type": "broadcaster-left", "reason": "disconnected" }
{ "type": "signal", "from": "vw_…", "data": {…} }
{ "type": "state", "state": {…} }
{ "type": "session-revoked", "reason": "revoked" }
{ "type": "auth-error", "code": "invalid_grant", "message": "…" }
{ "type": "error", "code": "target_not_found", "message": "…" }
{ "type": "pong", "t": 1760000000000 }
```

On broadcaster reconnect, the server sends `viewer-joined` for every still-
connected viewer so the broadcaster can re-offer. On viewer reconnect, a fresh
WS grant and offer are required.

### Close codes

| Code | Meaning |
|---|---|
| `1000` | Normal close |
| `4001` | Broadcaster replaced by a newer connection |
| `4003` | Session revoked, rotated or expired |
| `4400` | Missing session/role |
| `4401` | Auth missing, invalid, or timed out |
| `4403` | Session unauthorized/expired at auth |
| `4409` | Viewer limit reached |
| `4429` | Signaling message rate limit |

---

## TURN credentials

When `TURN_URLS` and `TURN_SECRET` are set, every response that includes
`iceServers` gets time-limited coturn credentials:

```
username   = <unix-expiry>:camlink
credential = base64(HMAC-SHA1(TURN_SECRET, username))
```

Configure coturn with the same secret and `use-auth-secret`. Static
`ICE_SERVERS` JSON remains available for STUN or legacy TURN setups.

## Error shape

All REST errors:

```json
{
  "error": {
    "code": "invalid_password",
    "message": "The stream password is incorrect.",
    "details": {}
  }
}
```

Additional common codes: `invalid_json`, `body_too_large`, `origin_not_allowed`,
`method_not_allowed`, `missing_authorization`, `invalid_authorization`,
`rate_limited`, `create_rate_limited`, `internal_error`.
