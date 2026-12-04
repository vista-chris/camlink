# NDI output integration

NDI is **not simulated** anywhere in CamLink. A browser cannot access the
official NDI SDK or advertise a native NDI source, so the browser build reports
NDI as unavailable.

## What is included

- `android/` — JNI C++ sender built against the official NDI SDK headers, plus
  the Android integration notes.
- `ios/` — Objective-C++/C sender for the official NDI iOS framework, plus the
  iOS integration notes.

Both adapters compile only when the SDK is present. The default mobile builds do
not define the NDI feature flag and show "NDI SDK not installed" in the UI.

## Licensing

Download the NDI SDK from the official Vizrt/NDI developer site, accept its
license, and place the SDK according to the Android/iOS READMEs. The SDK is not
redistributed here. You are responsible for complying with NDI's licensing,
branding and redistribution terms in any binary you ship.

## Architecture

```
Camera frames ──▶ I420/NV12 conversion ──▶ NDIlib_send_send_video_v2
Audio samples ──▶ NDIlib_audio_frame_v3 ──▶ NDIlib_send_send_audio_v3
                        │
                NDIlib_send_create("CamLink Camera")
```

- Video is sent as UYVY or I420 depending on platform support; the adapters use
  the SDK's native formats and keep the WebRTC encoder independent.
- Audio follows the app's microphone toggle. Audio/video timestamps are derived
  from the capture clock.
- Output resolution/FPS is configurable where the native encoder permits it.
- NDI is local-network output; discovery depends on mDNS and network isolation.

## Status

The adapter source is provided, but neither target can be compiled on this Linux
host (no Android SDK, Xcode or licensed NDI SDK). Validate discovery, audio,
long-run stability, thermal behavior and NDI receiver compatibility on physical
hardware before release.
