# Platform limitations and feature honesty

CamLink deliberately distinguishes **implemented and verified**, **compiled but
not device-tested**, and **hardware-dependent**. No feature is simulated. The
Android debug APK compiles; iOS and NDI still require their platform SDKs.

## Status matrix

| Capability | Browser studio | Android | iOS | Notes |
|---|---|---|---|---|
| Live camera preview | ✅ verified E2E | 🟢 built, device test pending | 🟡 source | Browser tested in headless Chrome with fake media |
| WebRTC to OBS | ✅ verified E2E | 🟢 built, device test pending | 🟡 source | Real RTCPeerConnection + signaling tested |
| Resolution/FPS presets | ✅ capability-gated | 🟡 source | 🟡 source | Hardware may clamp; UI shows actual track settings |
| Optical lens switching | ❌ browser | 🟡 source | 🟡 source | Browser selects devices but cannot guarantee physical lenses |
| Torch / zoom / focus | ✅ where exposed | 🟡 source | 🟡 source | Browser APIs vary; disabled with explanation when absent |
| Photo during live stream | ✅ verified | 🟡 source | 🟡 source | Separate still pipeline; stream uninterrupted in test |
| Session rotate/revoke | ✅ verified | 🟡 source | 🟡 source | Server kicks viewers on rotate |
| Password session | ✅ verified API | 🟡 source | 🟡 source | OBS password in URL fragment |
| Direct phone-hosted MJPEG link | ❌ | 🟢 compiled, unit-tested HTTP | ❌ | OBS Browser Source URL from the phone; no PC server |
| NDI output | ❌ impossible in browser | 🟡 adapter + C++ | 🟡 adapter + C++ | Requires official NDI SDK; not compiled here |
| Clean HDMI | ❌ not a browser feature | 🟡 Presentation | 🟡 UIScreen | Hardware/OS dependent; not screen mirroring |
| Native LOG | ❌ | ❌ normally unavailable | ❌ normally unavailable | Never faked; see below |
| Background streaming | ⚠ tab throttling | 🟢 foreground service (device test pending) | ⚠ suspended | iOS aggressively suspends camera in background |
| Multi-receiver | ✅ mesh ≤ 8 | 🟡 mesh | 🟡 mesh | SFU not included |

✅ verified in this repository · 🟢 compiled APK, runtime/device test pending ·
🟡 source provided, not buildable/tested on this Linux host · ❌ not available.

## NDI

- NDI requires the **official NewTek/Vizrt NDI SDK** and a license. It is not
  bundled in this repository.
- The Android and iOS adapters compile only when the SDK is installed and the
  feature flag/build setting is enabled. Without it the UI reports "NDI SDK not
  installed" and never sends a fake stream.
- NDI is a local-network protocol. mDNS discovery can be blocked by enterprise
  Wi-Fi, VLAN isolation or client isolation. The phone advertises a source;
  receivers discover it through NDI tooling.
- Audio is sent only when enabled. NDI output resolution/frame rate can differ
  from the WebRTC encode; validate on the target receiver.
- The SDK's redistribution terms apply to any produced binary.

## Clean HDMI / external display

- **Android:** real external display detection uses
  `DisplayManager.getDisplays(DISPLAY_CATEGORY_PRESENTATION)` and a
  `Presentation` hosting the local video renderer. It is not screen mirroring.
  Not every USB-C phone supports DisplayPort Alternate Mode. Some require
  vendor desktop modes, powered adapters, or do not expose an external display
  at all. HDCP/EDID can also affect capture.
- **iOS:** external output uses a second `UIWindow` on a `UIScreen` and a second
  preview layer from the same capture session. Lightning devices require
  supported adapters; USB-C devices vary. System HDMI adapters may apply HDCP.
- The clean output never includes app buttons, notifications or overlays, but
  the phone's own system status bar is controlled by the OS/display, not the
  app.
- External output is only available while the app is foregrounded and the
  external display is connected.

## LOG / flat color

- **Android Camera2** exposes standard dynamic-range/color controls and some
  vendor extensions, but there is no portable "record native LOG" API. A
  desaturated preview is not LOG. The Android app therefore reports native LOG
  as unavailable unless a vendor capability explicitly exposes it, and does not
  mislabel a flat look.
- **iOS AVFoundation** exposes color spaces/HDR (e.g. HLG/P3) on supported
  formats. Apple Log is not a portable third-party AVFoundation capture profile
  across devices; the iOS app enables a log path only if the active format
  genuinely reports one. Otherwise it shows unavailable.
- The browser uses the platform ISP pipeline and cannot change to a native log
  profile. Browser "standard" is sRGB/Rec.709-like, not a calibrated broadcast
  transform.
- Monitoring LUTs, when implemented natively, affect only the preview; the clean
  output remains ungraded. No LUT is applied in the browser build.

## Browser

- Camera APIs require HTTPS or `localhost`. A phone browser opening a LAN HTTP
  URL will not get camera permission; the native app is the phone camera client.
  OBS can consume the WebRTC receiver over LAN HTTP.
- Browser zoom is a camera constraint; it may be digital or unavailable. It is
  not a substitute for native optical lens selection.
- A browser cannot write directly to the iOS/Android photo library. CamLink
  downloads each capture to the device's Downloads storage (`save captures to
  device` is on by default). Native builds write to MediaStore on Android and
  Photos on iOS.
- Tab throttling, screen lock and browser backgrounding can suspend capture.
  Keep the studio tab foregrounded.
- Audio autoplay policies can mute initial receiver playback until a user
  gesture. OBS/CEF usually permits playback; the receiver exposes an enable-audio
  control otherwise.
- OBS Browser Source must allow WebRTC and should disable "Shutdown source when
  not visible" for reconnection.
- 4K/60 depends on encoder, USB/battery, thermals and browser support. The UI
  displays the track's actual settings rather than promising the requested mode.

## Networking and scale

- P2P WebRTC normally works on the same Wi-Fi. If the router enables client
  isolation or blocks direct UDP, run an optional TURN relay on the LAN. No
  public domain is required.
- CamLink has no cloud account, upload queue or remote media storage. All
  captures are written/downloaded to the phone/computer; the server stores only
  hashed session metadata.
- The mesh broadcaster uploads one encoded stream per viewer. This does not
  scale to large audiences; use an SFU for that.
- USB video transport is not implemented. USB tethering can provide a stable
  network path for WebRTC; USB-C displays can carry clean HDMI on supported
  Android devices. A USB capture-card workflow is not part of this release.
- Sessions expire (default 8 hours, max 24 hours). A closed broadcaster tab
  leaves an orphan session until expiry; revoke explicitly when finished.
- The shipped server is single-node SQLite; multi-node needs PostgreSQL + Redis
  + sticky routing, as documented in `ARCHITECTURE.md`.

## Verification boundary

The browser studio, receiver, signaling API and security flows are tested in
this repository (`npm test`, `npm run test:e2e`). Android and iOS were authored
on a Linux host without the Android SDK/Xcode, so their compilation and device
behaviour remain to be validated on real hardware. Do not claim App Store /
Play Store readiness until that validation and signing are complete.
