# CamLink NDI JNI sender (Android)

Real `org.webrtc`-independent NDI output for the CamLink Android app. This
directory is the only place the native NDI sender is built. The app's Kotlin
adapter (`android/app/src/main/java/studio/camlink/ndi/`) loads it only when
present and otherwise reports “NDI SDK not installed”.

> **Not compiled here.** This host has no Android NDK and no licensed NDI SDK,
> so neither CMake nor the JNI sender was built in this snapshot. The code is
> written against the official NDI SDK C API and standard Android JNI.

## Licensing

NDI® is a registered trademark of Vizrt NDI AB. The NDI SDK is proprietary.
Download it from the official NDI developer site, accept the NDI license, and
comply with its terms for development, distribution, branding and attribution.
The SDK, headers and runtime libraries are **not** included in this repository
and must not be committed. You are responsible for the license obligations of
any binary you ship.

Relevant references:

- NDI developer SDK: <https://ndi.video/for-developers/>
- NDI SDK license and branding terms: included with your SDK download

## SDK placement and ABI

The build expects this layout (adjust the CMake `find_library` paths if your
licensed package differs):

```
NDI SDK/
├── include/
│   └── Processing.NDI.Lib.h
└── lib/
    ├── arm64-v8a/libndi.so
    └── armeabi-v7a/libndi.so
```

The Gradle build adds:

- the CMake `NDI_SDK_DIR/include` include path,
- `NDI_SDK_DIR/lib/<abi>` to the native link search path,
- `NDI_SDK_DIR/lib` as a `jniLibs` source directory so `libndi.so` is packaged
  next to `libcamlink_ndi.so`.

Only ABIs provided by your SDK can be built. The default `abiFilters` are
`arm64-v8a` and `armeabi-v7a`. If your SDK only ships `arm64-v8a`, either omit
`armeabi-v7a` from `android/app/build.gradle.kts` or add the missing ABI. The app
must also have the same ABI available for WebRTC; the WebRTC artifact supports
the normal Android ABIs.

## Build

```bash
cd android
NDI_SDK_DIR="/absolute/path/to/NDI SDK" \
  gradle :app:assembleDebug -Pcamlink.ndi.enabled=true
```

Without **both** `-Pcamlink.ndi.enabled=true` and a valid `NDI_SDK_DIR`
environment variable:

- Gradle does not configure `externalNativeBuild`,
- `BuildConfig.NDI_ENABLED` is `false`,
- no `libcamlink_ndi.so` is produced,
- `NdiSender.availability` is `Unavailable("NDI SDK not installed…")`,
- the UI disables the NDI switch and never creates a source.

`NDI_SDK_DIR` may contain spaces; Gradle passes it as a single CMake argument.
CMake 3.22.1 (bundled with the Android SDK) and NDK 27.x are required for an
NDI-enabled build.

## JNI surface

`studio.camlink.ndi.NdiSender` declares these private instance natives; the
names below are the JNI symbols implemented in `camlink_ndi.cpp`:

| Kotlin native | C++ symbol | Purpose |
| --- | --- | --- |
| `nativeCreate(name)` | `Java_studio_camlink_ndi_NdiSender_nativeCreate` | `NDIlib_initialize` + `NDIlib_send_create` |
| `nativeSendVideo(handle, directBuffer, w, h, fpsN, fpsD)` | `..._nativeSendVideo` | convert packed I420 → UYVY, `NDIlib_send_send_video_v2` |
| `nativeSendAudio(handle, shorts, sampleRate, channels)` | `..._nativeSendAudio` | deinterleave PCM16, `NDIlib_send_send_audio_v2` |
| `nativeDestroy(handle)` | `..._nativeDestroy` | `NDIlib_send_destroy`, free handle |

Video input is a **direct ByteBuffer** containing tightly packed I420
(`Y[width×height] U[chroma] V[chroma]`, no padding). The Kotlin side rotates
frames to display orientation before sending. C++ converts I420 to UYVY (NDI's
low-bandwidth 8-bit 4:2:2 format) and sends with:

- `clock_video = true`, `clock_audio = true`
- `NDIlib_frame_format_type_progressive`
- `NDIlib_send_timecode_synthesize`
- line stride `width * 2`

Audio input is interleaved 16-bit PCM at 48 kHz stereo, deinterleaved into
planar NDI audio with `channel_stride_in_bytes = no_samples * 2`.

## Runtime/threading behavior

- Kotlin calls are serialized by a mutex in `NdiSender`; the native handle is
  also mutex-protected.
- `nativeSendVideo` copies/converts on the calling camera analysis thread. This
  is intentionally simple and CPU-bound; a production optimization would use
  the NDI advanced SDK or GPU conversion, queueing, and frame dropping.
- `nativeCreate` runs on the main thread in the current adapter. NDI source
  creation is relatively fast; if it blocks on your device, move it to a worker.
- `NDIlib_destroy()` is intentionally not called so the process can stop and
  restart NDI output without re-initializing NDI globally. The process ending
  releases the runtime.
- The NDI source is advertised on the local network. Discovery uses NDI's mDNS
  mechanism; network isolation/VLANs/AP client isolation can block discovery
  even when the sender works.

## Limitations

- **Audio concurrency:** NDI audio uses a second `AudioRecord` at 48 kHz stereo.
  While WebRTC is also using the microphone, Android/OEM audio policy may reject
  or silence one client. The adapter degrades to video-only NDI if capture
  cannot start. Test on the target device before promising simultaneous
  WebRTC + NDI audio.
- **8-bit SDR only.** UYVY output is 8-bit Rec.709-ish SDR. There is no HDR/HLG
  NDI path here, and Camera2 log profiles are not exposed by Android.
- **No NDI metadata, tally, PTZ or discovery control.** Only video + PCM audio
  are sent.
- **No NDI bandwidth adaptation.** The sender emits at the camera frame rate;
  receivers on a congested LAN may drop frames.
- **No timestamp/clock calibration beyond NDI's synthesized timecode.** A/V sync
  depends on the SDK clock and the arriving frame cadence.
- **No frame queue**: conversion happens synchronously on the camera analyzer
  thread. At 4K this can reduce the WebRTC analysis rate and cause thermal
  throttling.
- **ABI-specific runtime packaging:** if `libndi.so` is missing from the APK or
  not extracted/resolvable, `System.loadLibrary("camlink_ndi")` fails and
  the UI reports NDI unavailable. This is deliberate: no fallback/simulation.
- **Licensing:** shipping NDI requires compliance with Vizrt NDI terms; this
  source is not a license grant.

## Device test checklist

1. Build with NDI enabled; verify `libcamlink_ndi.so` and `libndi.so` exist
   under each packaged ABI (`unzip -l app-debug.apk | grep '\.so$'`).
2. Grant camera/microphone; open Camera; enable NDI in Settings.
3. Confirm the source appears in NDI Studio Monitor / OBS NDI plugin with the
   expected name.
4. Check color orientation/rotation on all four device rotations.
5. Verify audio presence and drift over 10+ minutes with WebRTC streaming on and
   off.
6. Watch logcat for `CamLinkNDI` errors; test thermal throttling and
   reconnect after disabling/re-enabling the output.
7. Confirm the default build (NDI disabled) shows “NDI SDK not installed” and
   creates no network source.
