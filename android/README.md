# CamLink Android (native app)

A native Android camera-to-OBS/WebRTC broadcast app. Kotlin 2.x, Jetpack Compose
Material 3, CameraX, OkHttp WebSocket signaling and `org.webrtc` from
`io.github.webrtc-sdk:android:125.6422.07`.

> **Build status**
>
> The debug APK has been compiled successfully with JDK 17, Android SDK 35 and
> Gradle 8.9 on this Linux host. It has **not yet been run on physical
> hardware**. See [What is verified](#what-is-verified-vs-not-compiled) for the
> checklist that remains device-dependent.

## Layout

```
android/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradlew / gradlew.bat
├── gradle/wrapper/gradle-wrapper.{jar,properties}
├── README.md
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── res/ (dark theme, strings, network config, icons)
        └── java/studio/camlink/
            ├── AppContainer.kt / CamLinkApplication.kt / MainActivity.kt
            ├── camera/       CameraEngine, WebRtcCameraCapturer, YUV→I420, capabilities
            ├── streaming/    REST-created session + WebSocket signaling + mesh WebRTC
            ├── session/      Wire-contract models and OkHttp REST client
            ├── data/         DataStore settings/presets, encrypted session store, MediaStore
            ├── hdmi/         DisplayManager + Presentation clean output
            ├── ndi/          Capability-gated JNI NDI adapter
            ├── ui/           Compose theme, navigation, screens, view models
            └── util/         permissions, formatting, logging, device state
```

The native NDI sender lives outside the Android module at
[`native/ndi/android/`](../native/ndi/android/) and is wired in only when
requested.

## Build prerequisites

- JDK 17 (AGP 8.7 requires 17; Kotlin/Compose are configured for JVM 17).
- Android Studio Ladybug (or newer) with Android SDK Platform 35, Build Tools
  35.x. `compileSdk = 35`, `targetSdk = 35`, `minSdk = 26`.
- Gradle 8.9 (the wrapper is included; `./gradlew` downloads it on first run).
  Open `android/` in Android Studio, or run the wrapper from a terminal.
- `local.properties` with `sdk.dir=/path/to/Android/Sdk` (Android Studio creates
  this automatically; it is gitignored).
- NDK 27.x and CMake 3.22.1 **only** for an NDI-enabled build.
- Network access to Google Maven and Maven Central on first sync (the WebRTC
  artifact is published on Maven Central).

Commands (from `android/`):

```bash
# Debug build (NDI disabled, the default)
./gradlew :app:assembleDebug

# Release build; R8 is enabled, proguard-rules.pro keeps JNI/WebRTC/serialization
./gradlew :app:assembleRelease

# Unit-test source is intentionally minimal in this snapshot
./gradlew :app:testDebugUnitTest
```

## Install on a phone

A built debug APK is available at `../dist/CamLink-0.1.0-debug.apk`. For USB
sideloading and first-run configuration, see
[Android install guide](../docs/ANDROID_INSTALL.md).

## Direct mode (no computer server)

The **Link → Start camera link** flow runs entirely on the phone. It does not
use the Node session API, WebSocket signaling, a domain or a PC process.

- `direct/DirectStreamServer` is a small HTTP server on ports 8080–8090.
- `/` serves a clean full-screen OBS page; `/video` is MJPEG; `/snapshot.jpg`
  and `/health` are available for diagnostics.
- `direct/MjpegFrameProducer` converts CameraX analysis frames to 720p/15 fps
  JPEGs using `ImageProxy.toBitmap()`.
- `direct/DirectModeService` is a camera foreground service with a wake lock and
  notification stop action, so the link survives screen-off/app switching.
- Links carry a random 128-bit token in `?k=`; the page and stream reject
  requests without it.
- Direct mode is intentionally **video-only**. The old server/WebRTC broadcast
  controls are no longer exposed in the app UI.

Unit tests for the HTTP page, token check, MJPEG headers and health endpoint:

```bash
./gradlew :app:testDebugUnitTest
```

## Viewfinder zoom

The bottom zoom pills were removed. Zoom is a vertical, logarithmic ruler on the
far right of the viewfinder in `ui/components/ZoomScale.kt`, in both portrait and
landscape. Drag the ruler or tap a tick to change the ratio; the current value is
shown above it. Pinch-to-zoom remains available on the preview. Major stops
(1×, 2×, 5×, max) are labelled.

## Capture and recording

Tap the center shutter for a still. Long-press it to start an MP4 recording; release
to stop. Videos are written to `Movies/CamLink` through `VideoStore` (MediaStore
pending rows on Android 10+, legacy file + media scan on 8/9). A REC indicator is
shown in the HUD while recording. Recording uses CameraX `VideoCapture`; if a
device cannot bind four use cases the engine falls back to preview + analysis +
still capture so the camera still opens, but recording is unavailable.

## Runtime architecture

### Camera

`camera/CameraEngine` is independent of Compose and owns `ProcessCameraProvider`.
It binds three use cases to an **engine-owned `LifecycleOwner`**:

1. `Preview` for the viewfinder,
2. `ImageAnalysis` (`YUV_420_888`, `STRATEGY_KEEP_ONLY_LATEST`) for WebRTC/NDI,
3. `ImageCapture` for stills at still-image JPEG resolution.

The engine-owned lifecycle is driven by the visible camera screen (`setUiActive`)
and the foreground service (`setServiceActive`). This is what keeps analysis
running while the user navigates to Connections/Presets or while the activity is
not visible during a broadcast. The preview surface is re-attached when the
screen returns.

Capabilities are queried with `Camera2CameraInfo` / `CameraCharacteristics`:
lens list (logical camera IDs and physical IDs where API 28+ reports them),
focal lengths, YUV/JPEG sizes, AE target-FPS ranges, AF/AWB modes, flash,
zoom range, exposure range/step, hardware level and dynamic-range profiles.
Unsupported controls are not shown as working controls.

Controls implemented: front/rear and per-camera-ID lens selection, pinch zoom,
zoom presets, torch, tap-to-focus/metering (via `PreviewView.meteringPointFactory`),
exposure compensation, AE lock, focus mode and white-balance mode via
`Camera2CameraControl` capture-request options, and frame-rate range selection.
Capture-request options are reapplied after every rebind and rejected options
surface a visible message.

`camera/WebRtcCameraCapturer` implements `org.webrtc.VideoCapturer` and
`CameraFrameConsumer`. `camera/Yuv420.kt` copies each YUV plane row using
`rowStride` and `pixelStride`, handling interleaved U/V and padding. It wraps the
result in `VideoFrame(i420, rotationDegrees, timestampNs)`, delivers it to
`CapturerObserver.onFrameCaptured`, then releases the frame (the frame owns the
I420 buffer; the buffer is released separately only if frame construction
fails). `startCapture`/`stopCapture` report `onCapturerStarted`/`onCapturerStopped`
so WebRTC's video source lifecycle is correct.

Still photos are captured through `ImageCapture` while streaming. Android 10+
uses MediaStore with `RELATIVE_PATH=Pictures/CamLink` and `IS_PENDING`;
Android 8/9 uses the legacy public Pictures directory plus the media scanner.

### Streaming and signaling

The exact server contract in `shared/protocol.ts` is mirrored in
`session/SessionModels.kt` and implemented by `session/SessionApi` (OkHttp) and
`streaming/SignalingClient` (OkHttp WebSocket).

- `POST /api/sessions` creates a session; the broadcaster key is persisted
  encrypted with an AndroidKeyStore AES/GCM key by `data/SessionStore`.
- The WebSocket URL is `/ws?session=<id>&role=broadcaster`; auth is the first
  frame. `ready` supplies the session, policy, ICE servers and viewer count.
- A separate `RTCPeerConnection` is created for every `viewer-joined` event
  (mesh, local cap 8; the server also enforces its own `maxViewers`, up to 12).
  The broadcaster creates and sends the offer after `setLocalDescription`;
  `answer`/`candidate` messages are routed to the correct viewer.
- ICE candidates are queued until the offer has been sent, then flushed.
- Signaling reconnects with exponential backoff + jitter. On reconnect, stale
  peer connections are closed and the server's `viewer-joined` replay causes
  fresh offers.
- Pause uses `RtpSender.setTrack(null, false)` per viewer and resumes with the
  original track; no renegotiation is required.
- Per-viewer `getStats` is polled every 2 s: outbound bytes → bitrate,
  `framesPerSecond`, `framesDropped`, `qualityLimitationReason`, codec MIME,
  candidate-pair RTT and available outgoing bitrate. A `state` protocol message
  is sent every 3 s with resolution, fps, bitrate, latency, audio/paused flags,
  network type, battery and thermal status.
- Rotate calls `POST /sessions/{id}/rotate` and closes local peers; revoke calls
  `POST /sessions/{id}/revoke` and ends the service.
- A saved session can be resumed after app restart while it is unexpired. The
  saved broadcaster key is never backed up (backup rules exclude it and the
  Keystore key is device-bound).

### Audio

`streaming/WebRtcCore` builds `JavaAudioDeviceModule` with hardware AEC/NS only
when `JavaAudioDeviceModule.isBuiltIn...Supported()` reports support. The audio
track is added to each peer only when the microphone permission is granted and
the user enabled audio. Mic mute disables the track; the UI derives the audio
meter from WebRTC `media-source.audioLevel` stats rather than opening a second
AudioRecord. NDI audio is a separate `AudioRecord` because NDI needs a second
output (see limitations).

### Foreground service

`streaming/StreamingService` declares `camera|microphone` foreground service
types, holds a partial wake lock, shows an ongoing notification with
Pause/Resume and Stop actions, and owns no media itself. It starts the
`StreamingController`, observes terminal phases, and stops itself. On Android
14+ the camera/microphone FGS types require the corresponding runtime
permissions; the service catches `SecurityException` and exits cleanly rather
than pretending to stream. The service is started while the activity is in the
foreground, as Android requires for while-in-use camera/mic access.

### Gallery, presets, settings

- `data/PhotoStore` + `GalleryRepository` use MediaStore. The gallery requests
  `READ_MEDIA_IMAGES`/`READ_EXTERNAL_STORAGE` and shows recent stills with
  downsampled thumbnails.
- `data/Presets.kt` provides five built-in presets and saves custom presets as
  JSON in DataStore. Passwords are never persisted in presets.
- `data/AppSettings` stores server URL, display name, capture/audio defaults,
  overlays and output switches in Preferences DataStore.

### HDMI clean output

`hdmi/HdmiController` uses
`DisplayManager.getDisplays(DISPLAY_CATEGORY_PRESENTATION)` and a custom
`Presentation` (`hdmi/BroadcastPresentation`) containing a
`SurfaceViewRenderer`. The renderer receives the **local WebRTC video track**
sink, sets aspect-fill scaling, hides system bars on that display, and renders
no app UI. Display add/remove/change is handled through a
`DisplayManager.DisplayListener`; the controller re-creates the presentation on
the current display and dismisses cleanly. If no external display exists the UI
says so; it never claims HDMI output is active without a real Presentation.

### NDI (capability-gated, real JNI)

The Kotlin adapter `ndi/NdiSender` tries `System.loadLibrary("camlink_ndi")`
and reports `NdiAvailability.Available/Unavailable`. `ndi/NdiController` only
adds a frame consumer and enables a source when a native sender could be created.
If the library is absent, the UI says “NDI SDK not installed” and never
simulates a source or advertises a fake NDI name.

An NDI-enabled build requires an official NDI SDK:

```bash
cd android
NDI_SDK_DIR="/absolute/path/to/NDI SDK" \
  gradle :app:assembleDebug -Pcamlink.ndi.enabled=true
```

The SDK is proprietary and is **not** included. See
[`native/ndi/android/README.md`](../native/ndi/android/README.md) for SDK
layout, ABI, licensing and JNI details.

## Network configuration

- Default server URL is `http://10.0.2.2:8787`, the Android emulator host
  loopback. Change it in **Settings → Connection** for a real device/LAN server.
- Cleartext HTTP is permitted because CamLink is commonly self-hosted on a
  LAN. **Use HTTPS** for any network you do not control. The server supports
  TURN; ICE servers are supplied by the server and are used verbatim.
- The WebSocket is derived from the configured base URL with path `/ws`; a
  reverse proxy that mounts the app under a URL prefix must preserve `/ws` at
  the origin root, matching the server contract.
- Certificate pinning, self-signed certificate trust and mTLS are not
  implemented.

## Permissions

The manifest requests `CAMERA`, `RECORD_AUDIO`, `INTERNET`,
`ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`,
`WAKE_LOCK`, `FOREGROUND_SERVICE`,
`FOREGROUND_SERVICE_CAMERA`, `FOREGROUND_SERVICE_MICROPHONE`,
`POST_NOTIFICATIONS`, `READ_MEDIA_IMAGES` and (API ≤ 32/28)
`READ_EXTERNAL_STORAGE`/`WRITE_EXTERNAL_STORAGE`. Runtime requests are handled
by the Compose permission controller; the Go Live sheet warns when microphone or
notifications are missing, and the stream degrades to video-only rather than
faking audio.

## HDMI hardware limitations

- Android only provides Presentation displays when the device/OS/adapter exposes
  a secondary display. Many phones do not enable this over USB-C; a USB-C →
  HDMI adapter with DisplayPort alt mode, or a desktop-mode-capable device, is
  usually required.
- `Presentation` content is rendered by the Android system on the external
  display. Resolution/refresh rate are controlled by the display mode, not by
  this app.
- The clean feed shows the local WebRTC track. Without an active broadcast (or
  when paused) it shows “Waiting for live video”, because there is no encoded
  track to sink.
- HDMI audio routing and HDCP are not managed. Some sinks blank or downscale
  protected content; CamLink does not attempt to defeat HDCP.

## HDR, color and LOG

- Standard output is 8-bit SDR / Rec.709, matching the WebRTC I420/VP8/H.264
  pipeline.
- `CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES` is queried on
  API 33+; HLG10/HDR10 are displayed in the UI **only when the lens reports
  them**. They are marked informational: the WebRTC path does not encode HDR,
  and CameraX HDR preview would require a SurfaceProcessor pipeline that is not
  enabled here. The app does not claim HDR streaming.
- Android Camera2 does not expose vendor log transfer curves to third-party
  apps. Native LOG is shown as unavailable with that explanation. No fake LOG
  mode is implemented. A future “Flat preview (not LOG)” would have to be
  labelled exactly that way.

## What is verified vs not device-tested

Verified in this environment:

- Kotlin/Compose compilation, Java compilation, resource linking, manifest
  merger, dexing and debug APK packaging.
- CameraX 1.4.1 and `io.github.webrtc-sdk:android:125.6422.07` API compatibility
  at compile time.
- All XML resources parse; every `R.string.*` reference resolves.
- Debug APK: `../dist/CamLink-0.1.0-debug.apk`, package
  `studio.camlink.debug`, minSdk 26, targetSdk 35.
- Direct HTTP/MJPEG server: 4 JVM unit tests pass (page, token denial, MJPEG
  headers, health).

Not verified here (requires a real device):

- CameraX binding and capability behavior against OEM camera HALs.
- Camera2 interop controls on real devices.
- Runtime WebRTC negotiation, foreground-service lifecycle and background
  behavior on the target phone.
- Audio routing, thermal behavior and battery use.
- HDMI Presentation behavior on USB-C adapters and devices with no secondary
  display.
- NDI: the JNI/CMake files were **not compiled** (no NDK and no NDI SDK here).
- MediaStore behavior on API 26–35, foreground service restrictions on OEM
  builds, battery/thermal behavior, and actual signaling against the Node
  server.

## Known limitations

- Mesh topology is capped at 8 remote peers locally; bandwidth and CPU generally
  limit a phone to fewer. The server permits up to 12.
- The signal is VP8/H.264 negotiated by WebRTC defaults; there is no codec
  preference UI or SVC. `maxBitrateBps` is requested per sender but actual
  bitrate is congestion-controlled and may be lower.
- The foreground service cannot guarantee background camera access on every OEM
  build; Android may deny camera use when the FGS was not started from the
  foreground.
- Session password is passed to the service through an Intent extra. It is not
  logged or persisted, but a rooted/privileged process could inspect the
  in-memory Intent.
- CameraX's actual ImageAnalysis resolution can differ from the requested size;
  the UI reconciles to the closest reported size but cannot show the exact
  CameraX-selected stream in all cases.
- Tap-to-focus coordinates use `PreviewView.meteringPointFactory` (correct for
  cropping/mirroring); `FILL_CENTER` zoom means some taps outside the sensor
  crop may be clamped.
- No test coverage is included in this snapshot; adding instrumented tests is a
  release blocker.
- The saved session uses AndroidKeyStore AES/GCM; if the key is invalidated by a
  lock-screen reset the saved session is discarded, which is intentional.

## Troubleshooting

- **“Configure the CamLink server URL”** — set the LAN URL in Settings,
  e.g. `http://192.168.1.20:8787`, and confirm `GET /api/health` from a browser
  on the phone.
- **Session created but no viewers can connect** — the viewer URL uses the
  server's origin; ensure the phone and viewer can reach that hostname/IP and
  that TURN is configured if they are on different networks.
- **No camera preview / “Camera provider unavailable”** — grant camera
  permission, close other camera apps, then re-open the Camera tab.
- **NDI unavailable** — expected in the default build. Rebuild with
  `-Pcamlink.ndi.enabled=true` and `NDI_SDK_DIR`; confirm the ABI is present
  in the SDK.
- **No HDMI display** — confirm the adapter exposes a Presentation display;
  some devices require developer “desktop mode” or a powered dock.
- **Build fails resolving WebRTC** — ensure Maven Central is reachable, or pin the artifact version that exists in your
  approved repository mirror.

## Security notes

- Do not log broadcaster keys, viewer tokens, passwords or SDP bodies. The
  logger intentionally does not.
- Treat the QR/link as a bearer credential. Rotate the link to invalidate it.
- The WebSocket/API clients accept the platform trust store; custom CA
  certificates must be installed on the device for self-signed deployments.
