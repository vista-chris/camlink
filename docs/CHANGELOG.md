# Changelog

All notable app changes are recorded here. Android versions use semantic
`versionName` plus a monotonically increasing `versionCode`.

## 1.3.0 — 2026-12-05

- Direct output now uses **H.264/AVC** over WebRTC with Opus audio.
- The OBS page advertises H.264 only and receives the phone encoder's AVC
  track; VP8/MJPEG are not used for Direct output.
- Removed the MJPEG producer from Direct mode so the analysis thread only
  feeds the H.264 encoder.
- Retains the current preview pipeline and Direct-mode Preview + Analysis
  binding.

## 1.2.0 — 2026-12-05

- Reverted the Direct transport to the proven 0.9 MJPEG path. WebRTC is no
  longer in the live OBS path.
- Retained the newer preview pipeline: PERFORMANCE SurfaceView, full-screen
  fill, lazy VideoCapture, and Direct-mode Preview + ImageAnalysis binding.
- Removed the competing JPEG/WebRTC consumers from the analysis thread; MJPEG is
  now the only consumer in Direct mode.
- Direct output is video-only again; no audio.

## 1.1.6 — 2026-12-05

- Removed the MJPEG fallback producer from the live Direct-mode analysis
  thread. It was converting every 1080p frame to JPEG alongside WebRTC,
  starving the WebRTC encoder and holding the camera analysis rate near 1 fps.
- WebRTC now receives the analysis frames directly at the selected rate.

## 1.1.5 — 2026-12-05

- Direct mode now binds only Preview + ImageAnalysis, removing ImageCapture
  from the camera pipeline. This is the minimum CameraX configuration needed
  for the OBS feed and avoids devices that bind three use cases but never
  deliver analysis frames.
- Camera diagnostics now include the last camera error in the OBS page.

## 1.1.4 — 2026-12-05

- Direct mode now refuses to start without camera permission instead of serving
  a blank page.
- Camera binding falls back to Preview + ImageAnalysis if the device rejects
  Preview + ImageAnalysis + ImageCapture, so the output feed survives.
- `/health` now reports camera bound/active state, analysis frame count and the
  last camera error; the OBS page shows it in the diagnostics line.

## 1.1.3 — 2026-12-05

- OBS WebRTC page now prefers VP8, avoiding connected-but-black H.264/CEF
  decoding failures.
- Added on-page diagnostics for connection state, decoded video dimensions and
  frame readiness.
- The page now falls back to MJPEG when WebRTC is connected but no video frames
  are decoded within five seconds, not only when the peer fails.

## 1.1.2 — 2026-12-05

- Restored the CameraX ImageAnalysis stream unconditionally. The 1.0 lazy
  analysis binding could leave Direct mode with no frames.
- Kept VideoCapture lazy, so recording still does not occupy a camera slot until
  needed.
- Added an automatic MJPEG fallback in the OBS page if WebRTC cannot connect
  within 9 seconds or drops.
- The fallback uses the same selected resolution and JPEG quality 95.

## 1.1.1 — 2026-12-05

- Direct-mode viewer count now reflects a negotiated WebRTC connection.
- WebRTC peer is recreated for each browser offer, so reloading or reconnecting
  the OBS Browser Source no longer reuses a stale peer connection.

## 1.1.0 — 2026-12-05

- Replaced the direct MJPEG transport with **phone-hosted WebRTC**.
- OBS Browser Source now receives H.264/VP8 video and Opus microphone audio
  peer-to-peer over the LAN; the phone answers the browser SDP offer over HTTP.
- WebRTC video bitrate is tuned to 10 Mbps for the selected resolution.
- Audio is enabled only when microphone permission is granted.
- Direct HTTP requests now allow 30 seconds for ICE gathering.
- The direct page is a WebRTC `<video>` receiver instead of an MJPEG `<img>`.

## 1.0.0 — 2026-12-05

- Preview now uses CameraX `PERFORMANCE` (SurfaceView) and `FILL_CENTER`.
- VideoCapture is bound only while recording, instead of permanently taking a
  CameraX slot.
- ImageAnalysis is bound only while a direct/HDMI/NDI/streaming consumer is
  active, so the normal viewfinder uses only Preview + ImageCapture.
- These changes free camera pipeline bandwidth for a sharper, smoother preview.
- Direct MJPEG remains on the selected resolution/FPS at JPEG quality 95.

## 0.9.0 — 2026-12-04

- Fixed the unclickable **Allow camera & microphone** button: the full-screen
  focus/pinch gesture layer is no longer mounted over the permission gate.
- Preview now uses `FIT_CENTER` to show the full camera frame instead of the
  cropped `FILL_CENTER` view.
- Direct MJPEG JPEG quality raised to 95 and rotation no longer uses filtered
  resampling, reducing soft/ringing edges.
- Direct output continues to use the selected camera resolution and FPS.

## 0.8.0 — 2026-12-04

- Centered all six capture controls in two explicit groups of three around the
  shutter.
- Landscape vertical zoom now starts below the HUD and extends to the bottom of
  the viewfinder, using the free right-edge space.
- HUD values are stacked below their labels.
- LENS and FPS open pickers/rulers.
- Removed battery percentage from the HUD.
- Direct output follows the selected resolution/FPS and uses higher-quality
  JPEG encoding.
- Added the app-icon splash screen.

## 0.7.0 — 2026-12-04

- HUD metrics now show each value below its label.
- LENS and FPS are tappable and open dedicated parameter rulers.
- Removed the battery percentage from the HUD.
- Direct MJPEG output now uses the selected camera resolution and frame rate
  instead of forcing 720p/15; JPEG quality raised to 86.
- Landscape vertical zoom scale now fills almost the whole available height.
- Added app-icon splash screen (replacing the black startup window).

## 0.6.0 — 2026-12-04

- Added Blackmagic-style camera telemetry for lens, FPS, shutter, ISO, iris,
  white balance and tint.
- Added manual shutter and ISO controls through Camera2 capture requests, with
  AUTO release and capability ranges from the active lens.
- Added manual white balance (Kelvin + tint) using color-correction gains.
- Iris is displayed from `LENS_INFO_AVAILABLE_APERTURES`; it is fixed on phones
  and is intentionally not presented as adjustable.
- Tapping a telemetry value opens a horizontal parameter ruler; AUTO releases
  that parameter back to the camera.
- Added an Android splash screen using the CamLink app icon instead of a black
  starting window.

## 0.5.0 — 2026-12-04

- Restored the **Outputs** section in Settings.
- Restored the NDI toggle and status; it remains unavailable unless built with
  the official NDI SDK.
- Restored clean HDMI and rewired it to the direct camera frames instead of the
  removed WebRTC broadcast track. The Presentation now renders JPEG frames on
  the external display.
- HDMI has its own camera activation, so it can keep the camera running when
  the phone UI is not the active surface.

## 0.4.0 — 2026-12-04

- Bottom capture row now has exactly three controls on each side of the shutter.
- Removed the frosted panel from both zoom rulers; they are now transparent
  ruler markings over the preview.
- Portrait zoom remains the horizontal ruler at the bottom.
- Landscape zoom is now the vertical ruler on the right edge.
- Short persistent link remains `http://<phone-ip>:8080/c/<8-char-code>`.

## 0.3.0 — 2026-12-04

- Moved the torch, camera-switch, grid and level tools into the bottom camera
  capture section.
- Reworked zoom into a single Blackmagic-style horizontal ruler in both portrait
  and landscape, with a blue needle, labelled stops and the current ratio above
  the scale.
- Moved resolution/focus/WB/EV status into the top HUD.
- Shortened the direct camera link to `http://<phone-ip>:8080/c/<8-char-code>`.
- The link code is now stored on the phone and persists across app restarts. It
  remains stable while the phone keeps the same IP and port 8080.
- Added a unit test for the short path.

## 0.2.0 — 2026-12-04

- Redesigned zoom as a Blackmagic-style logarithmic ruler:
  - horizontal ruler at the bottom in portrait;
  - vertical ruler on the right in landscape;
  - labelled stops, current-ratio pill, tap/drag control, pinch-to-zoom.
- Centered the shutter and replaced the left gallery button with the camera
  controls button.
- Replaced the large orange Link button with a compact glass link icon.
- Removed the duplicate Link destination from the bottom navigation.
- Added long-press video recording to `Movies/CamLink`; tap still captures a
  photo. The shutter shows a red recording state and the HUD shows `REC`.
- Added frosted translucent HUD/tool/zoom surfaces.
- Landscape now uses a right-hand navigation rail and hides system status and
  navigation bars for a full-screen viewfinder.
- Removed the server/WebRTC broadcast UI from the Android app. The phone-hosted
  direct MJPEG link is the only camera-link workflow.

## 0.1.0 — 2026-12-03

- Initial debug Android build with CameraX preview, still capture, direct
  MJPEG link and the original server/WebRTC implementation.
