# CamLink

**Turn a phone into a low-latency wireless broadcast camera for OBS, vMix,
Wirecast, Streamlabs, XSplit and Ecamm Live.**

CamLink combines a professional camera viewfinder, secure WebRTC Browser
Source distribution, a clean receiver page, and native Android/iOS output paths
for NDI and external HDMI. It is built mobile-first: the camera is the product,
not a settings dashboard.

![CamLink Studio on desktop](screenshots/01-studio-camera.png)

<sub>Screenshots come from the automated headless-Chrome run, which uses the
browser's synthetic fake camera so the WebRTC and UI pipeline can be verified
without a physical phone.</sub>

## What works today

This repository is more than a UI mockup. The browser broadcaster, signaling
server and OBS receiver are implemented and verified end-to-end with a real
WebRTC session.

| Area | State |
|---|---|
| Browser studio (camera, pro viewfinder, zoom/torch/focus where exposed, photo, presets, gallery, settings) | ✅ working |
| Session API, token security, password sessions, rotation/revocation | ✅ working |
| WebSocket signaling + WebRTC offer/answer/ICE | ✅ working |
| OBS Browser Source receiver, reconnection, clean/transparent mode | ✅ working |
| Photo capture during live streaming, saved to device storage | ✅ verified |
| Pause/resume, diagnostics, TURN credential minting | ✅ working |
| Docker LAN deployment (no domain required) | ✅ provided |
| Android Kotlin app (CameraX, phone-hosted H.264 WebRTC OBS link, photo + long-press video, HDMI, NDI adapter) | 🟢 debug APK compiled; on-device testing pending |
| Direct phone-hosted link (H.264 WebRTC OBS Browser Source, no PC server) | 🟢 Android direct mode compiled; device test pending |
| iOS SwiftUI app (AVFoundation + WebRTC, external display, NDI adapter) | 🟡 native source provided; not compiled on this Linux host |
| Official NDI output | 🟡 adapter source only; requires licensed NDI SDK |
| Native LOG capture | ⚠️ only where genuinely exposed; never faked |

See [Platform limitations](docs/PLATFORM_LIMITATIONS.md) for the exact status and
why NDI/HDMI/LOG cannot be simulated in a browser.

## 60-second quick start

Requirements: **Node.js 22.18+** (uses the built-in `node:sqlite`).

```bash
cp .env.example .env
npm install
npm run build
npm start
```

Open the studio on the computer running the server:

- **Studio:** <http://localhost:8787/studio/>
- **Health:** <http://localhost:8787/api/health>

To use the phone app, start the server, then open the studio from the phone or
enter the computer's Wi-Fi address in the native app. Find the address with
`hostname -I` (Linux/macOS) or `ipconfig` (Windows), for example:

```text
http://192.168.1.20:8787/studio/
```

Tap **Go live**, open **Connect**, then paste the Browser Source URL into OBS
(`Add → Browser`, 1920×1080, disable “Shutdown source when not visible”). OBS
and the phone must be on the same Wi-Fi/LAN. **No domain, DNS record, TLS
certificate or cloud service is required.**

> Browsers only allow camera access on HTTPS or `localhost`, so the browser
> studio itself is for the computer. Use the native Android/iOS app as the
> phone camera on a LAN. OBS can consume the receiver over plain
> `http://192.168.x.x:8787/...` Wi-Fi URLs; the media path is WebRTC.

### Install the Android app

A signed debug APK is built at
[`dist/CamLink-1.3.0-debug.apk`](dist/CamLink-1.3.0-debug.apk):

```bash
adb install -r dist/CamLink-1.3.0-debug.apk
```

Or copy the APK to the phone and tap it. Open **CamLink → Link → Start camera
link** and paste the generated `http://<phone-ip>:8080/?k=…` URL into an OBS
Browser Source. The phone hosts the camera page and H.264 WebRTC media directly; no
`npm start`, PC signaling server, or broadcast UI is involved. See
[the Android install guide](docs/ANDROID_INSTALL.md) for USB debugging and
first-run steps.

For iterative work:

```bash
npm run dev
```

## The receiver

The receiver is a separate, minimal React app served at `/r/<session-id>`. It
requires no account, no install and no mobile UI. Add `?clean=1&audio=1` for an
overlay-free OBS source; `bg=transparent` removes the letterbox background.

![Clean receiver feed](screenshots/03-receiver-clean.png)

Connection panel with unique URL, QR, diagnostics and OBS workflow:

![Connection panel](screenshots/02-connections.png)

| Capability | How |
|---|---|
| Unique stream URL | `/r/<16-char id>?token=vt_<32 random bytes>` |
| Copy / QR | Connection panel |
| Private streams | Password + salted scrypt hash; OBS password travels in the URL fragment |
| Rotate / revoke | Invalidates old links and disconnects viewers |
| Reconnect | Broadcaster and receiver both reconnect with backoff |
| Viewer count | Live from signaling presence |
| Clean output | `?clean=1`, no overlays, configurable aspect/fit/background |
| Audio | Enabled by default; browser autoplay fallback exposes an unlock control |
| Low latency | WebRTC over the local Wi-Fi network |
| No cloud | Session metadata stays on your server; photos download to device storage |

## Interface

The studio is a **shadcn/ui + Tailwind CSS v4** application built around a
broadcast-style viewfinder rather than a settings dashboard:

- edge-to-edge preview with white framing grid and safe-area guides;
- monospaced telemetry HUD (lens, FPS, resolution, zoom, battery, timecode);
- vertical edge tool rail for lens, torch, camera controls, grid and connection;
- large red live control with photo/media/tools/connect transport;
- bottom quick-tool strip for audio, focus, exposure, grid, safe area, level
  and tools;
- desktop **Broadcast Inspector** with timecode, bitrate, RTT, viewers, codec,
  outputs and Browser Source link.

The visual direction is intentionally close to professional cinema/broadcast
camera apps such as Blackmagic Camera: dark neutral surfaces, orange active
states, hard-edged panels, monospaced telemetry and minimal chrome. Controls
that the browser cannot expose are shown honestly as unavailable.

### Studio screens

| Connections | Presets |
| --- | --- |
| ![Connections](screenshots/02-connections.png) | ![Presets](screenshots/07-presets.png) |
| **Gallery** | **Settings** |
| ![Gallery](screenshots/04-gallery.png) | ![Settings](screenshots/09-settings.png) |

## Camera features

- Live edge-to-edge preview, front/rear switching, device/lens selection.
- Resolution presets 480p / 720p / 2K / 4K, gated by reported capabilities.
- 24/25/30/50/60 fps where the camera reports support.
- Target bitrate, codec preference, adaptive/degradation priority.
- Zoom rail (0.5×/1×/2×/3× where available), pinch and slider.
- Torch, tap focus, continuous/manual focus, exposure compensation, WB mode.
- Rule-of-thirds, crosshair, title-safe guides, horizontal level.
- Photo capture at the highest available still resolution; captures download
  to device storage (native apps write to Photos/MediaStore) and remain
  available in a local gallery. Video never stops.
- Presets that restore resolution, FPS, bitrate, audio and viewfinder state.
- Battery and thermal-aware bitrate reduction where APIs exist.

Controls that the browser does not expose are visibly disabled and explained;
they are not faked. Native builds use optical lenses, Camera2/AVFoundation
controls, and real hardware capability detection.

## Architecture

```
Phone camera ── WebRTC (DTLS-SRTP over Wi-Fi) ────▶ OBS Browser Source
     │              direct peer-to-peer
     └── HTTP/WS on LAN ──▶ signaling ── session auth, SDP/ICE relay
```

- **Broadcaster:** React/TS + Tailwind v4 + shadcn/ui studio now; Kotlin
  `CameraX` and Swift `AVFoundation` native sources in this repo.
- **Signaling:** Node 22 + TypeScript, HTTP + `ws`, SQLite persistence, scrypt,
  HMAC grants, rate limiting, expiry timers, TURN credential minting.
- **Receiver:** React + TypeScript, WebRTC, clean OBS mode.
- **Media:** peer-to-peer mesh, one peer connection per viewer (capped at 8 mesh
  viewers; API max 12). Use an SFU (LiveKit/mediasoup) for larger audiences.
- **Deployment:** LAN-first multi-stage Docker; no domain or TLS terminator required. TURN remains optional for isolated Wi-Fi.

Deep dives:

- [API and signaling protocol](docs/API.md)
- [Architecture and scale-out](docs/ARCHITECTURE.md)
- [Deployment runbook](docs/DEPLOYMENT.md)
- [Security model](docs/SECURITY.md)
- [Platform limitations](docs/PLATFORM_LIMITATIONS.md)
- [Testing and device checklist](docs/TESTING.md)
- [Database schema](docs/DATABASE.md)
- [Release checklist](docs/RELEASE.md)

## Project layout

```
apps/
  server/         Node HTTP + WS signaling, SQLite store, static hosting
  studio/         Mobile-first broadcaster (React + TS + Tailwind v4 + shadcn/ui)
  receiver/       Clean OBS receiver (React + TS)
shared/           Wire protocol types and constants
components.json   shadcn/ui project configuration
android/          Kotlin + Compose + CameraX + WebRTC native app
ios/              SwiftUI + AVFoundation + WebRTC native app (XcodeGen)
native/ndi/       Official-SDK-only NDI adapters (Android JNI, iOS ObjC++)
deploy/           Optional coturn configuration
tests/            Unit, integration, Chromium end-to-end
docs/             API, architecture, security, deployment, limitations
```

## Configuration

Copy `.env.example` to `.env`. Key values:

| Variable | Purpose |
|---|---|
| `PORT`, `HOST` | Signaling listener (default `8787`, `0.0.0.0`) |
| `PUBLIC_BASE_URL` | Optional explicit LAN origin; leave blank to use the address you opened |
| `GRANT_SECRET` | HMAC secret for viewer grants (required in production) |
| `DATABASE_PATH` | SQLite file (default `./data/camlink.sqlite`) |
| `ICE_SERVERS` | JSON array of static STUN/TURN servers |
| `TURN_URLS`, `TURN_SECRET`, `TURN_TTL_SECONDS` | Time-limited coturn credentials |
| `CORS_ORIGINS` | Allowed browser origins |
| `SESSION_TTL_MINUTES`, `MAX_SESSION_TTL_MINUTES` | Session lifetime bounds |
| `RATE_LIMIT_PER_MINUTE`, `CREATE_LIMIT_PER_MINUTE`, `JOIN_LIMIT_PER_MINUTE` | Per-IP limits |
| `TRUST_PROXY` | Honor `X-Forwarded-*` from a trusted proxy |

For normal use keep this on your private Wi-Fi and open the studio using the computer's LAN IP. Do not expose port 8787 directly to the internet; if you need remote access, put it behind a VPN or a properly secured HTTPS reverse proxy. TURN is optional for client-isolated Wi-Fi.

## Security highlights

- Unguessable 12-byte session ids and 32-byte broadcaster/viewer tokens.
- Only SHA-256 hashes of link/control credentials are stored.
- Viewer WebSocket uses a 10-minute HMAC grant; it cannot act as a broadcaster.
- Password sessions use salted scrypt and constant-time verification.
- Rotate/revoke instantly invalidates existing links and closes sockets.
- TURN credentials are minted per request; no long-lived relay password.
- CSP, no-referrer, nosniff, CORS allowlist, per-IP limits, WS auth timeout.
- Media and photos never transit or persist on the server.
- Captured photos are saved/downloaded to the phone/computer, never uploaded to a cloud account.

## Deployment

```bash
cp .env.example .env
# set GRANT_SECRET (and optionally PUBLIC_BASE_URL)
docker compose up -d --build
```

Open `http://<computer-LAN-IP>:8787/studio/`. The container publishes port 8787
directly; there is no domain, DNS or Caddy requirement. Keep the phone and OBS
computer on the same Wi-Fi. See [Deployment](docs/DEPLOYMENT.md) for LAN
addresses, firewall rules, backups and optional TURN.

## Verification

```bash
npm run verify
```

The included end-to-end test launches real Chromium with fake media and proves:
camera preview → session creation → WebRTC playback in a second page → viewer
count → photo capture with device download → pause/resume → link rotation →
revocation → mobile layout. Screenshots 01–07 are generated in `screenshots/`.

Last verified on this checkout:

- TypeScript strict check: pass
- Unit + integration: 7/7 pass
- Production build: pass
- Chromium E2E: pass (1280×720 camera source, live receiver)
- Android debug APK: **compiled successfully** with JDK 17 / Android SDK 35.
  Direct HTTP/WebRTC signaling tests: 4/4 pass. Physical-device validation is
  still required before release.
- iOS/NDI/HDMI: **not compiled here** (no macOS/Xcode, licensed NDI SDK or HDMI
  hardware on this Linux host). Device validation remains mandatory.

## Native apps

Current Android version: **1.3.0** (versionCode 19). See [CHANGELOG](docs/CHANGELOG.md).

- [Android README](android/README.md)
- [Android install guide](docs/ANDROID_INSTALL.md)
- [iOS README](ios/README.md)
- [NDI module](native/ndi/README.md)

The native apps implement the same protocol and UI language. Android uses a
foreground service and `Presentation` for clean HDMI; iOS uses a second
`UIWindow` on an external `UIScreen`. NDI is compiled only when the licensed
official SDK is installed. Native LOG is only shown when the active camera
format genuinely exposes it.

## Roadmap

- PostgreSQL/Redis adapter with sticky multi-node signaling.
- SFU mode (LiveKit or mediasoup) for larger receiver counts.
- Hardware-verified 4K/60 profiles and thermal telemetry.
- Licensed NDI SDK validation on Android/iOS devices.
- Account-based multi-camera dashboards and remote monitoring.
- Automated app-store signing and device farm CI.

## License

Application code in this repository is provided under the MIT License. NDI SDK
components, WebRTC binaries, and other third-party dependencies retain their own
licenses. See `LICENSE` and platform READMEs.
