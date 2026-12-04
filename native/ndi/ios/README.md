# CamLink iOS NDI sender (optional)

This directory contains the real, compile-time-gated NDI adapter used by the
iOS app. It is **not** a simulated output.

## Status

- The app target always compiles `NDISenderBridge.mm`.
- Without the official NDI SDK, the Swift side (`NDIOutputManager`) reports
  `Unavailable` and all send methods are no-ops. The UI never shows "Sending".
- Defining `NDI_SDK_ENABLED=1` and linking the official iOS SDK enables
  `NDIlib_initialize`, `NDIlib_send_create`, `NDIlib_send_send_video_v2`,
  `NDIlib_send_send_audio_v2`, and `NDIlib_send_destroy`.

It has **not been compiled on this Linux host** (no Xcode / iOS SDK).

## Files

| File | Purpose |
| --- | --- |
| `NDISenderBridge.h` | Objective-C API consumed by Swift through the bridging header. |
| `NDISenderBridge.mm` | Objective-C++ implementation, SDK-guarded. |
| `CamLink-Bridging-Header.h` | Imports the wrapper into the Swift target. |
| `../../ios/Config/NDI.xcconfig.example` | Minimal build settings for enabling the SDK. |

The XcodeGen spec in `ios/project.yml` already includes the `.mm`/`.h` files and
points `SWIFT_OBJC_BRIDGING_HEADER` at `CamLink-Bridging-Header.h`.

## SDK setup

1. Download the official NDI SDK for iOS from <https://ndi.video/for-developers/>
   and accept its license.
2. Place it outside the app sources, for example:

   ```text
   native/ndi/sdk/
     include/Processing.NDI.Lib.h
     include/Processing.NDI.*.h
     lib/ios/libndi_ios.a
   ```

   Do not commit the SDK or its binary library to this repository unless your
   license explicitly allows redistribution in source control.

3. Enable the adapter. Either uncomment the NDI settings block in
   `ios/project.yml`, or use the example xcconfig:

   ```yaml
   targets:
     CamLink:
       configFiles:
         Debug: Config/NDI.xcconfig
         Release: Config/NDI.xcconfig
   ```

   Copy `ios/Config/NDI.xcconfig.example` to `ios/Config/NDI.xcconfig` and
   adjust paths. The important settings are:

   ```text
   GCC_PREPROCESSOR_DEFINITIONS = $(inherited) NDI_SDK_ENABLED=1
   HEADER_SEARCH_PATHS = $(inherited) "$(SRCROOT)/../native/ndi/sdk/include"
   LIBRARY_SEARCH_PATHS = $(inherited) "$(SRCROOT)/../native/ndi/sdk/lib/ios"
   OTHER_LDFLAGS = $(inherited) -lndi_ios -lc++
   ```

4. Regenerate and build:

   ```bash
   cd ios
   xcodegen generate
   open CamLink.xcodeproj
   ```

5. Run on a physical iPhone and join the iPhone and the NDI receiver (OBS with
   the NDI plugin, NDI Studio Monitor, etc.) to the same network.

## What is sent

- **Video:** BGRA via `NDIlib_send_send_video_v2`. The camera emits 8-bit
  bi-planar YUV; the wrapper converts each frame to BGRA with a cached
  `CIContext` only when needed. A 4K frame conversion is expensive; 1080p is the
  practical range on mobile.
- **Audio:** Float32 from `AVCaptureAudioDataOutput` (48 kHz mono configured by
  `CameraEngine`) via `NDIlib_send_send_audio_v2`. Audio is sent only while
  WebRTC is not broadcasting, because iOS gives the microphone to one capture
  pipeline at a time. This is surfaced in the app.
- **Timecode:** 100 ns units derived from the sample buffer presentation time.
- **Frame rate:** derived from the sample duration, falling back to 30 fps.

## Licensing (read this)

The NDI SDK is licensed by NDI / Vizrt, not under this repository's license.
The SDK is not bundled here. Before shipping:

- Review the NDI SDK license and any NDI branding/attribution requirements.
- Determine whether your distribution needs the NDI Advanced SDK or a separate
  commercial license (embedded/OEM use).
- Do not redistribute SDK headers, static libraries, or NDI runtime components
  unless your agreement permits it.
- App Store distribution of NDI-enabled apps has historically required careful
  attention to SDK licensing and NDI trademark usage. Consult NDI's current
  terms; this README is not legal advice.

## iOS platform notes

- NDI discovery/advertising uses mDNS/multicast. iOS 14+ may require the local
  network privacy prompt (`NSLocalNetworkUsageDescription` is already present).
- Multicast discovery may require Apple's `com.apple.developer.networking.multicast`
  entitlement on a provisioning profile; request it from Apple if the receiver
  cannot discover the sender. Merely adding the entitlement in a plist does not
  grant it.
- iOS cannot capture camera frames in the background. NDI stops when the app is
  suspended, and the app reports that condition instead of pretending.
- This wrapper does not call `NDIlib_destroy()` after every sender because the
  runtime is initialized once per process. Call it at process termination if
  your embedding requires it.

## Verification

Not compiled here. On a Mac, verify:

1. Build without `NDI_SDK_ENABLED`; the app runs and NDI shows unavailable.
2. Build with `NDI_SDK_ENABLED=1` and the SDK; `NDIOutputManager.isAvailable` is
   true and enabling the output shows "Sending NDI".
3. OBS NDI Source discovers "CamLink Camera" and receives video.
4. On a WebRTC broadcast, NDI reports `WebRTC owns microphone` and sends video
   only.
