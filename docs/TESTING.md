# Testing

## What runs here

```bash
npm run typecheck   # strict TypeScript across server, studio, receiver, tests
npm test            # node:test security + signaling integration suites
npm run build       # esbuild production bundles for both web apps and server
npm run test:e2e    # real Chromium: camera → signaling → WebRTC → OBS receiver
npm run verify      # all of the above in order
```

Node 22.18+ is required. The test runner uses `scripts/ts-loader.mjs` because
some Linux Node builds omit native TypeScript support.

### Unit tests

`tests/unit/security.test.ts`

- random credential shape and uniqueness;
- SHA-256 token hashing / constant-time comparison;
- salted scrypt password hashing and verification;
- HMAC viewer grants: signature, session scoping, tamper and expiry rejection.

### Integration tests

`tests/integration/signaling.test.ts` boots the real HTTP + WebSocket server on
an ephemeral loopback port with in-memory SQLite:

- session creation, public metadata, wrong-token rejection;
- viewer join and grant issue;
- broadcaster/viewer auth and `viewer-joined`;
- SDP offer/answer and ICE relay in both directions;
- broadcaster telemetry relay;
- link rotation invalidates the old token and disconnects viewers;
- revocation closes the broadcaster and blocks the session;
- private password required/incorrect/correct;
- malformed JSON and unauthorized admin routes.

### Browser end-to-end

`tests/e2e/run.mjs` launches a bundled server on port 8899 and headless Chrome
with fake camera/microphone devices. It verifies:

1. Camera initializes with frames and a real resolution.
2. “Go live” creates a session and authenticates the signaling socket.
3. The Browser Source URL and QR code are generated.
4. A second page joins and receives actual WebRTC video.
5. Viewer count increments on the studio.
6. A still photo is captured while the receiver keeps playing.
7. The photo is downloaded to device storage and appears in the local gallery.
8. Pause propagates to the receiver; resume restores streaming.
9. Rotating the link disconnects the receiver and rejects the old token.
10. A new receiver joins with the rotated URL.
11. Ending the broadcast revokes the session and disconnects the receiver.
12. Desktop and 390×844 mobile layouts render, and browser consoles have no
    errors.

Screenshots are written to `screenshots/01…07`.

Run a single suite while developing:

```bash
node --import ./scripts/register-ts.mjs --test tests/integration/signaling.test.ts
node tests/e2e/run.mjs
```

`CHROME_PATH` overrides the Chrome/Chromium binary for the e2e suite.

## Manual device checklist (required before release)

### Android
- [ ] Camera/mic permission denial and recovery.
- [ ] Front/rear and each physical lens; smooth zoom handoff.
- [ ] Torch only appears when supported; no crash when it disappears on switch.
- [ ] 720p/1080p/4K at 24/30/60 where supported; verify MediaCodec selected.
- [ ] Photo during 30-minute stream; gallery MediaStore entry.
- [ ] Screen off / app background / foreground service behavior.
- [ ] Thermal throttling on a 30–60 minute 4K stream.
- [ ] USB-C HDMI adapter: external display detection, clean presentation, no UI.
- [ ] NDI build with SDK: discovery, video, audio, resolution/fps.
- [ ] Weak Wi-Fi, airplane-mode toggling, signaling reconnect.
- [ ] Private session and OBS link on a second machine over the LAN IP.

### iOS
- [ ] Camera/mic/photo permissions and interrupted sessions (calls, Siri).
- [ ] Front/rear, ultra-wide/telephoto, zoom handoff.
- [ ] 4K/60 thermal behavior on a long stream.
- [ ] Photo during live stream; Photos library write.
- [ ] External display adapter: second UIWindow, clean feed, disconnect/reconnect.
- [ ] NDI framework build (if licensed).
- [ ] Backgrounding behavior and honest UI state.
- [ ] Private session password flow.
- [ ] iPad split view/rotation.

### Browser/OBS
- [ ] OBS Browser Source with hardware acceleration enabled.
- [ ] OBS audio (monitor + stream) and no A/V drift over 1 hour.
- [ ] vMix / Wirecast / Streamlabs / XSplit / Ecamm compatibility.
- [ ] `?clean=1&audio=1&bg=transparent` and 16:9/9:16 framing.
- [ ] Same-Wi-Fi OBS/link flow; optional LAN TURN only if client isolation is enabled.
- [ ] Captured photo downloads to the phone/computer and remains in local storage.
- [ ] Browser studio HTTPS/localhost constraint documented; native app used on the phone.
- [ ] Rate-limit and invalid-token behavior from a clean client.

## Test limitations

The e2e uses Chrome's fake media device and loopback networking, so it proves the
protocol, signaling, session security, UI and WebRTC path but not lens quality,
thermal behavior, modem/Wi-Fi recovery, NDI or HDMI. Native builds are source
deliverables on this host; see `PLATFORM_LIMITATIONS.md`.
