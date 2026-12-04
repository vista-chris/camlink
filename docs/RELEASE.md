# Release checklist

The browser/server release is verifiable now. Mobile releases require the native
toolchains, signing credentials and physical-device testing that this Linux host
does not provide.

## Web/server

- [ ] `npm run verify` passes.
- [ ] `GRANT_SECRET` is random; CORS is restricted to LAN origins.
- [ ] `PUBLIC_BASE_URL` is the computer's LAN origin (or blank).
- [ ] Same-Wi-Fi phone ↔ OBS test passes; optional LAN TURN tested only if used.
- [ ] Server is firewalled to the private LAN, not exposed to the internet.
- [ ] OBS/vMix/Wirecast/Streamlabs smoke test, including audio.
- [ ] SQLite volume backup/restore tested.
- [ ] Health checks and log redaction reviewed.
- [ ] Rotate/revoke and session expiry tested in production.

## Android (required before Play Store)

- [ ] JDK 17 + Android SDK 35 + NDK installed; `./gradlew assembleRelease` passes.
- [ ] Signed AAB with Play App Signing.
- [ ] `POST_NOTIFICATIONS`, camera, microphone and foreground-service camera
      declarations reviewed for the current target SDK.
- [ ] Foreground service start/stop and notification behavior verified on
      Android 12/13/14/15/16.
- [ ] 4K/60 and long-run thermal tests on at least 3 chipsets.
- [ ] Photo capture during stream writes to MediaStore and request permissions
      behave correctly on Android 13+.
- [ ] External display/HDMI tested with a powered adapter; unsupported phones
      show an honest message.
- [ ] NDI only if licensed; ABI, SDK redistribution and privacy disclosures.
- [ ] Play Data safety form: photos/clips are saved to device storage and no
      media is uploaded; server URL and diagnostics are user-controlled.
- [ ] Privacy policy, support URL, content rating, screenshots, feature graphic.

## iOS (required before App Store)

- [ ] Xcode 16+, XcodeGen, signed team, WebRTC SPM resolves and embeds.
- [ ] Camera/microphone/photo usage strings are accurate; no background camera
      claims.
- [ ] iPhone and iPad layouts, rotation, Split View.
- [ ] Interruption handling: calls, Siri, Control Center, screen lock.
- [ ] External display adapter and second-window behavior; no overlays.
- [ ] NDI only if licensed and the framework is embedded with required notices.
- [ ] App Privacy answers: camera/mic/photos are user-initiated; no server-side
      media storage; optional server URL.
- [ ] TestFlight on multiple devices and iOS versions; export compliance.
- [ ] App Review notes explaining that the app needs a user-hosted server or
      self-hosted deployment for remote distribution.

## Store copy guardrails

Do not claim:

- universal 4K/60 or optical zoom on every device;
- native LOG where the platform/camera does not expose it;
- NDI support unless the licensed SDK is actually compiled;
- HDMI on phones without DisplayPort Alt Mode / supported adapters;
- unlimited receivers or SFU-grade scale for the mesh build;
- that footage is uploaded anywhere (it is not).

Do claim:

- low-latency WebRTC Browser Source output;
- capability-gated camera controls;
- unique, revocable, password-protectable links;
- clean receiver output for OBS-compatible software;
- local Wi-Fi Browser Source support with optional LAN TURN.
