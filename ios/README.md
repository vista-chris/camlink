# CamLink for iOS

Native iPhone / iPad camera-to-OBS and WebRTC broadcast client for the
CamLink monorepo. Swift 5.9+, SwiftUI, AVFoundation, Photos, Network,
CoreMotion, MetalKit, and WebRTC from
[`stasel/WebRTC`](https://github.com/stasel/WebRTC) (binary XCFramework, pinned
to `158.0.0` in `project.yml`).

> **Build status: NOT COMPILED OR RUN HERE.** This checkout is on a Linux host
> without Xcode, the iOS SDK, or a code-signing identity. Every file was written
> and statically reviewed by inspection only. The first real build must be done
> on macOS with Xcode, and the physical-device checklist below should be run
> before treating any camera/WebRTC behavior as verified.

## Requirements

- macOS with Xcode 16+ (WebRTC M158 binary release; iOS 16 deployment target).
- [XcodeGen](https://github.com/yonaskolb/XcodeGen): `brew install xcodegen`.
- A physical iPhone for camera, torch, HDR, external display, microphone and
  WebRTC validation. The Simulator has no camera.
- An Apple development team for signing. The bundle identifier is
  `studio.camlink.ios`; change it in `project.yml` if needed.
- The CamLink server running and reachable from the iPhone. From the repo
  root: `npm run dev` (defaults to port 8787). Set the server URL in the app to
  the Mac's LAN IP, e.g. `http://192.168.1.20:8787`, or an HTTPS deployment.

## Generate and run

```bash
cd ios
xcodegen generate
open CamLink.xcodeproj
```

1. Select the `CamLink` target → Signing & Capabilities → choose your team.
2. Let Swift Package Manager resolve `WebRTC` from GitHub (network required).
3. Select a physical iPhone and Run.
4. On first launch, allow camera and microphone access. Photo library access is
   requested on the first capture when enabled.
5. Open **Connect**, enter the server URL, tap **Test connection**, then
   **Create session & go live**. The viewer URL/QR appears when the server is
   ready.
6. In OBS add a **Browser** source with the viewer URL (1920×1080 is a good
   starting canvas). Rotate/revoke the link from the app when needed.

### Info.plist / permissions

`CamLink/Resources/Info.plist` declares:

- `NSCameraUsageDescription`
- `NSMicrophoneUsageDescription`
- `NSPhotoLibraryAddUsageDescription` and `NSPhotoLibraryUsageDescription`
- `NSLocalNetworkUsageDescription` (LAN server, TURN, NDI discovery)
- `NSAppTransportSecurity` with `NSAllowsArbitraryLoads` + `NSAllowsLocalNetworking`
  so the app can reach `http://192.168.x.x:8787` on a trusted Wi-Fi without a
  domain or certificate. This is a LAN-mode tradeoff; remove it and use HTTPS
  for any remote deployment.

No entitlements are enabled by default. NDI multicast discovery may require
`com.apple.developer.networking.multicast` from Apple; see
[`native/ndi/ios/README.md`](../native/ndi/ios/README.md).

## Network contract implementation

The wire types are in `Models/SessionModels.swift` and `Models/SignalModels.swift`
and mirror `shared/protocol.ts` exactly.

| Contract | iOS implementation |
| --- | --- |
| `POST /api/sessions` | `APIClient.createSession` with `displayName`, `visibility`, optional `password`, `maxViewers`, `expiresInMinutes: 480`. |
| `POST /api/sessions/{id}/rotate` | `StreamingEngine.rotateLink`, Bearer broadcaster key. |
| `POST /api/sessions/{id}/revoke` | `StreamingEngine.stop(revoke:)`. |
| `GET /api/sessions/{id}/status` | `StreamingEngine.resumeStoredSession` before reconnecting a keychain-restored session. |
| `GET /api/health` | `APIClient.health`, surfaced in Connections/Settings. |
| `WS /ws?session=<id>&role=broadcaster` | `SignalingClient` (`URLSessionWebSocketTask`). First frame is `auth` with the key and display name. |
| `ready`, `viewer-joined`, `viewer-left`, `viewer-count`, `signal`, `session-revoked`, `error`, `pong` | Decoded by `ServerEnvelope`; handled in `StreamingEngine`. |
| Offer / answer / candidate | `WebRTCStreamer`: broadcaster creates an offer per viewer; answers and ICE candidates are applied; candidates arriving before the remote description are queued. |
| `state`, `ping`, `bye` | Sent by `StreamingEngine` / `SignalingClient`. |

`ServerEnvelope` intentionally includes `auth-error` and `broadcaster-left` in
addition to the documented server messages because the server emits them.

## Architecture

```text
CamLink/
  App/
    CamLinkApp.swift       @main, RootView five-tab navigation; iPad side rail; toasts
    AppState.swift             composition root; camera/stream/session/NDI/HDMI
  Camera/
    CameraEngine.swift         AVCaptureSession, formats, lens, torch, focus,
                               exposure, WB, photo output, audio meter, interruptions
    CameraCapabilities.swift   real device/format discovery + capability models
    CameraPreviewView.swift    AVCaptureVideoPreviewLayer UIViewRepresentable,
                               tap focus, pinch zoom, preview-only mirroring
    MonitorLUTPreview.swift    MetalKit preview when a monitoring LUT is enabled
    MotionLevelProvider.swift  Core Motion horizon
    AudioSessionManager.swift  shared AVAudioSession, route/interruption state
    PhotoStore.swift           app-local captures + optional Photos save
  Streaming/
    WebRTCStreamer.swift       factory, tracks, one RTCPeerConnection per viewer,
                               ICE restart, stats, bitrate parameters
    CamLinkVideoCapturer.swift  custom RTCVideoCapturer from CMSampleBuffer
    StreamingEngine.swift      state machine, reconnect, rotate/revoke, diagnostics
  Networking/
    APIClient.swift            REST with bearer auth and contract errors
    SignalingClient.swift      URLSessionWebSocketTask + JSON protocol
    NetworkMonitor.swift       NWPathMonitor
    DeviceMonitor.swift        battery, thermal, low power
  Session/
    SettingsStore.swift        Codable UserDefaults settings
    PresetStore.swift          built-in + custom Codable presets
    SessionRepository.swift    broadcaster key in Keychain, session recovery
  HDMI/
    ExternalDisplayManager.swift  UIScreen notifications + second UIWindow
  NDI/
    NDIOutputManager.swift     Swift bridge; unavailable unless SDK is linked
  Models/                      wire + capture + preset models
  UI/                          DesignSystem, five screens
  Resources/                   Info.plist, asset catalog
```

### Camera pipeline

- One `AVCaptureSession` is owned by `CameraEngine` and shared by the phone
  preview, WebRTC, photos, and the external HDMI window.
- `AVCaptureDevice.DiscoverySession` finds ultra-wide, wide, telephoto, virtual
  dual/triple, and TrueDepth cameras. Lenses are real devices; switching swaps
  the `AVCaptureDeviceInput`.
- Formats are selected from the device's `formats` with frame-rate and HLG
  checks. Unsupported resolutions/frame rates are disabled in the UI. No fake
  lens/torch/format controls.
- Video is delivered through `AVCaptureVideoDataOutput`; photo stills through
  `AVCapturePhotoOutput` at the active format's highest
  `supportedMaxPhotoDimensions`; audio through `AVCaptureAudioDataOutput` when
  WebRTC is not using the microphone.
- Tap focus/exposure converts preview-layer points with
  `captureDevicePointConverted(fromLayerPoint:)`; pinch zoom uses the device's
  min/max zoom range; torch uses `setTorchModeOn(level:)`; locks and exposure
  bias are gated by AVFoundation capability checks.
- Preview-only mirroring: the outgoing WebRTC frame is never mirrored.

### WebRTC

- `CamLinkVideoCapturer: RTCVideoCapturer` wraps each `CMSampleBuffer` in
  `RTCCVPixelBuffer` and emits `RTCVideoFrame(buffer:rotation:timeStampNs:)`.
- Each viewer gets its own `RTCPeerConnection` with a send-only video/audio
  track. The broadcaster creates the offer; SDP and ICE are relayed through the
  server. `RTCPeerConnectionDelegate` reports candidates and connection state.
- `RTCRtpEncodingParameters.maxBitrateBps` applies the bitrate target per peer.
  The UI labels this per-viewer behavior; aggregate upload scales with viewers.
- Pause replaces the video sender's track with `nil` and sends
  `{"type":"state","state":{"paused":true}}`; resume restores the track. Mute
  disables the audio track and updates state.
- Signaling reconnect uses exponential backoff (up to 8 attempts, capped at
  10 s), closes stale peers, re-authenticates, and recreates peers when the
  server replays `viewer-joined`.
- Diagnostics aggregate real `RTCPeerConnection.statistics` values: bytes/fps,
  framesDropped, qualityLimitationReason, candidate-pair RTT/jitter, codec,
  audio level, plus an app-level signaling RTT measured from `ping`/`pong`.
- The broadcaster key is stored in the Keychain so a session can be resumed
  after relaunch while the server session is still valid. The status endpoint
  is checked before rejoining.

### Audio ownership (important)

iOS allows one microphone capture pipeline at a time. CamLink therefore:

- Uses `AVCaptureAudioDataOutput` for standby metering and NDI audio.
- Suspends that capture before a WebRTC broadcast and lets WebRTC's audio device
  module own the mic (and its built-in processing).
- Uses WebRTC `media-source` audioLevel for the live meter.
- Reports NDI audio as unavailable while WebRTC owns the mic, rather than
  silently pretending to send it.

`AVAudioSession` is configured `.playAndRecord` with `.voiceChat` when voice
processing is enabled and `.videoRecording` otherwise. AVAudioSession category
changes requested by WebRTC can override the mode; this is documented rather
than hidden. Interruptions/routes are published and shown.

### HDR, Log, LUT

- `AVCaptureDevice.Format.supportedColorSpaces`, `isVideoHDRSupported`,
  `AVCaptureDevice.isVideoHDREnabled`, `activeColorSpace`, and 10-bit format
  subtypes are inspected. HLG is enabled only when the active format supports
  it. Otherwise the option is disabled.
- The WebRTC video path is 8-bit; HDR capture is applied at the device but the
  realtime encoder may tone-map. The UI states this.
- Native Log is **not** exposed by this AVFoundation 8-bit pipeline. The app
  explicitly reports "Native Log unavailable"; it never labels a desaturated
  preview as LOG.
- Monitoring LUTs (Filmic contrast / Warm highlight) are rendered by a separate
  MetalKit + CIColorCube preview path. They never affect WebRTC, photos, NDI or
  HDMI. When no LUT is selected, the normal `AVCaptureVideoPreviewLayer` is used.

### Clean HDMI / external display

- `ExternalDisplayManager` observes `UIScreen.didConnectNotification`,
  `didDisconnectNotification`, and `modeDidChangeNotification`, plus
  `UIScreen.screens`.
- A second `UIWindow` is attached to the external `UIScreen`/`UIWindowScene` and
  hosts a second `AVCaptureVideoPreviewLayer` from the same `AVCaptureSession`.
  It has a black background, no controls, no overlays, no status bar, and
  `resizeAspect` (or `resizeAspectFill`) only.
- Resolution is read from the screen mode and shown. Aspect fill is a setting.
- **Limitations:** Lightning Digital AV adapters generally expose lower
  resolutions and may mirror system chrome; USB-C DisplayPort Alt Mode supports
  higher output on capable devices. HDCP can block certain content. iOS may
  suspend the camera when backgrounded, freezing the clean output. External
  display behavior varies by adapter, AirPlay, Stage Manager, and iOS version.

### Photos

- `AVCapturePhotoOutput` is configured with the active format's largest
  `supportedMaxPhotoDimensions`; stills use `.quality` prioritization and do
  not pause WebRTC.
- Captures are written to Application Support immediately, with a JPEG
  thumbnail and metadata. Optional add-only Photos save uses
  `PHAssetCreationRequest`.
- Gallery supports full-screen viewing, share sheet, per-photo delete, clear,
  and reflects Photos permission state. Some devices briefly reduce video
  quality during a full-resolution still capture; this is noted in the UI.

### Presets

Six built-in presets (Church, Interview, Podcast, Outdoor, Studio, Product) plus
custom presets stored as Codable JSON in UserDefaults. Applying a preset copies
capture and distribution defaults into the current settings and lets the camera
fall back if the selected resolution is unsupported; the UI reports that
adjustment.

### iPad adaptation

- Regular width uses a left navigation rail and a large content area; Camera
  adds a right-hand control/diagnostics rail.
- Compact width uses a five-item bottom tab bar.
- Screens use max-width content columns and adaptive grids.
- All five tabs are always available: Camera, Connect, Presets, Gallery,
  Settings.

## NDI build (optional)

The Xcode target always compiles the NDI wrapper, but without
`NDI_SDK_ENABLED` the adapter truthfully reports unavailable. See
[`native/ndi/ios/README.md`](../native/ndi/ios/README.md) and
[`Config/NDI.xcconfig.example`](Config/NDI.xcconfig.example). The SDK is **not**
included and must be obtained under NDI's license. NDI is not licensed by this
repository.

## Verified vs. not verified

**Verified by inspection only:**

- Swift types/signatures against the shared protocol and documented
  AVFoundation/WebRTC headers; project.yml structure; Info.plist plist syntax;
  all referenced source files exist; no stub screens.
- Network paths and state transitions were traced against the server code in
  `apps/server/src` and `shared/protocol.ts`.

**Not verified (requires macOS/Xcode/device):**

- Compilation and linking. Xcode/SPM resolution of the WebRTC binary was not
  run here.
- Camera hardware behavior, lens switching, format/fps selection, HDR/HLG
  availability, photo resolution, torch levels, focus/exposure locks.
- WebRTC interoperability with the browser receiver, ICE/TURN, reconnect,
  multiple viewers, audio levels.
- Front-camera rotation values. Rotation is derived from device orientation;
  front sensor orientation can differ and should be validated on hardware.
- External display / HDMI output, NDI SDK integration, Photos save.
- App Store review, signing, entitlements, and performance/thermal behavior.

### Mac verification checklist

1. `xcodegen generate` succeeds and the project opens.
2. Build for a physical iPhone; resolve any Xcode/compiler diagnostics.
3. Camera starts, preview rotates, tap focus and pinch zoom work; unsupported
   controls are disabled.
4. Create a session, open the viewer URL in a browser, verify offer/answer/ICE
   completes and video/audio play.
5. Rotate link; confirm viewers disconnect and old link fails.
6. Force signaling disconnect; confirm reconnect and peer recreation.
7. Capture a photo while streaming; verify full resolution and optional Photos
   save.
8. Connect USB-C HDMI; verify clean second-window output and disconnect
   handling.
9. Test background/foreground: camera pauses; the app reports the iOS limit.
10. Optional: build with NDI SDK and verify OBS discovery/video.

## Known platform limits / caveats

- **Not compiled here**; see above. No claim of compilation is made.
- iOS suspends camera capture in the background. A short background task pauses
  the broadcast gracefully, but background video is not possible.
- `AVCaptureVideoPreviewLayer` connection orientation APIs are deprecated in
  newer SDKs but remain available on iOS 16; verify warnings with your Xcode.
- WebRTC M158 is a binary release. If its Objective-C surface changes, the
  Swift bridge may need adjustment; all WebRTC calls are isolated in
  `Streaming/`.
- Multi-viewer upload multiplies sender bitrate. TURN is strongly recommended
  for restrictive networks; the UI shows whether the server reports TURN.
- Photo library access can be limited/denied; local storage still works.
- Some iPads/iPhones support external displays only through specific adapters or
  iPadOS versions; AirPlay mirroring does not guarantee an app-controlled clean
  window.
- HDMI/HDCP and Lightning bandwidth limits are outside the app's control.
- Native Log is unavailable through this pipeline; HDR is capability-gated.
- Audio mode can be reconfigured by WebRTC's audio session; voice processing is
  a best-effort setting.
- The app requests camera and microphone access at camera start. There is no
  custom onboarding/permission primer.

## Deployment notes

- Bundle ID: `studio.camlink.ios` (change in `project.yml`).
- Deployment target: iOS 16.0. Device families: iPhone + iPad.
- WebRTC package version: `158.0.0`. XcodeGen resolves the binary package from
  GitHub; a first build requires network access.
- The source tree under `ios/` is intentionally XcodeGen-based; no `.xcodeproj`
  is committed.
- `native/ndi/ios/` is referenced by the project via relative paths. Regenerate
  after moving the repo.
