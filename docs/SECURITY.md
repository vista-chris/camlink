# Security model

## What is protected

| Asset | Protection |
|---|---|
| Broadcast control | 32-byte broadcaster key (`bsk_`), returned once, bearer on rotate/revoke/status |
| Viewer access | 32-byte viewer token (`vt_`) embedded in an unguessable URL |
| Private streams | Salted scrypt password hash; password never returned by the API |
| Viewer WebSocket | 10-minute HMAC-SHA256 grant, scoped to session + viewer role |
| Signaling | LAN HTTP/WS by default; origin allowlist; short auth window; message budgets. Use HTTPS/WSS if the LAN is untrusted or remote access is added. |
| Media | WebRTC DTLS-SRTP encryption; never sent to the app server |
| TURN | Time-limited coturn credentials minted with HMAC-SHA1 |
| Persistent data | Session metadata and hashes in SQLite only; no footage or photos |

## What is not protected

- **A viewer URL is a bearer credential.** Anyone who obtains it can watch a
  public session. For private sessions, the password is a second factor, but the
  password travels in the receiver URL fragment for OBS convenience. Fragments
  are not sent to the server or proxy logs, but they are visible to anyone with
  the browser source configuration. Treat the complete OBS URL as secret.
- A TURN relay sees encrypted packets and metadata (IPs, timing, volume), not
  media contents.
- The signaling server sees session metadata and SDP (which can include IP
  candidates). Deploy it on infrastructure you trust.
- Browser camera permissions are controlled by the browser and OS. A malicious
  page cannot silently obtain a stream from another origin, but extensions or a
  compromised browser can.

## Password handling

- Minimum 6, maximum 72 characters. Enforced at session creation.
- `crypto.scryptSync` with N=16384, r=8, p=1, 16-byte random salt, 32-byte output.
- Stored as `scrypt$N$r$p$salt$hash`; verification uses timing-safe comparison.
- Join failures are rate limited per IP (default 60/min). For higher assurance,
  add per-session exponential backoff or MFA for account-based deployments.
- Passwords are never written to logs, localStorage, presets, or the server
  response. The native clients should keep them in memory only.

## Token handling

- Session ids: 12 random bytes, base64url.
- Broadcaster keys / viewer tokens: 32 random bytes with distinct prefixes.
- Only SHA-256 hashes are persisted. Database compromise does not reveal live
  viewer links.
- Rotation generates a new viewer token, updates the hash, and closes existing
  viewers. Revocation marks the session revoked and closes all sockets.
- Expiry is enforced at auth and by a per-room timer; cleanup removes old rows.
- Grants expire after 10 minutes and cannot be used as broadcaster credentials.

## Transport (LAN mode)

- CamLink is designed for a trusted home/office Wi-Fi. Signaling uses plain
  HTTP/WS on the LAN by default; WebRTC media remains encrypted with
  DTLS-SRTP. This matches the local-network model of DroidCam/IP Webcam.
- Anyone with access to the LAN and network sniffing capability can see
  signaling metadata and bearer URLs. Do not use this mode on a hostile guest
  network. If the network is untrusted or you add remote access, place the app
  behind a VPN or a properly configured HTTPS/WSS reverse proxy and set
  `PUBLIC_BASE_URL` to that origin.
- HSTS is set only when the app sees an HTTPS origin.
- CSP allows self-hosted scripts/styles and `blob:` media, no third-party
  scripts. Referrer policy is `no-referrer`, preventing viewer tokens leaking in
  Referer headers.
- `Permissions-Policy` allows camera/microphone only for same-origin studio.
- CORS allows configured origins plus the request's own origin. Requests with
  disallowed origins are rejected.

## Rate limiting

Single-node fixed-window limits (per IP):

- global API: 180/min
- session creation: 12/min
- join attempts: 60/min
- WS signaling: 500 messages/10s per socket, then close 4429
- unauth WS: closed after 10s

For distributed deployments, replace the in-memory limiter with Redis and add
per-session join throttling.

## Operational guidance

- Rotate `GRANT_SECRET`/`TURN_SECRET` on a schedule and after suspected exposure.
- Never log query strings on `/r/*` or `/ws`; both contain bearer material.
- Restrict database volume access and back it up encrypted.
- Keep Node, the optional TURN relay and native SDKs patched.
- TURN is optional on a normal LAN; if enabled, keep it on the LAN and monitor relay abuse.
- Consider denying public session creation or requiring an account for
  commercial deployments.
- Report security issues privately to the maintainers; do not open a public
  issue containing a live viewer URL.
