# Install CamLink on an Android phone

A signed debug APK is built at:

```text
dist/CamLink-1.1.1-debug.apk
```

- Package: `studio.camlink.debug`
- Version: `1.1.1-debug`
- Version code: `12`
- Minimum Android: 8.0 (API 26)
- Target: Android 15 (API 35)
- SHA-256: `c459a5e5d2a9e095a2f3d303038a2c3c689e05b2dcd25fc7619f0519cd76a612`

The APK is debug-signed. It is for sideloading/testing, not Play Store
distribution and not production signing.

## 1. Install the APK

### Option A — USB (recommended)

1. On the phone, enable **Developer options** and **USB debugging**.
2. Connect the phone by USB and accept the debugging prompt.
3. From the repository root:

```bash
adb devices
adb install -r dist/CamLink-1.1.1-debug.apk
```

If `adb` is not on your PATH, use the SDK copy, for example
`~/Android/Sdk/platform-tools/adb`.

### Option B — copy the file to the phone

1. Transfer `dist/CamLink-1.1.1-debug.apk` to the phone (USB file transfer,
   Nearby Share, Google Drive, etc.).
2. Tap the APK in Files/Downloads.
3. Allow **Install unknown apps** for the file manager/browser when prompted.
4. Install and open **CamLink**.

## 2. Direct mode — no computer server

This is the simplified IP Webcam-style workflow. The phone serves the camera
link itself; there is no `npm start`, signaling server, domain or cloud account.

1. Connect the phone and the OBS computer to the same Wi-Fi/LAN.
2. Open **CamLink → Link**.
3. Tap **Start camera link** and allow camera access.
4. The app shows an OBS URL like:

   ```text
   http://192.168.1.42:8080/c/ab12cd34
   ```

5. Tap **Copy link**. A QR is shown too.
6. In OBS: **Sources → + → Browser**, paste the URL, set **1920×1080**.
7. Leave CamLink running. A foreground notification keeps the camera link
   alive when the screen is off; use **Stop** in the app or notification to end
   it.

Direct mode uses phone-hosted **WebRTC** at the resolution and frame rate selected in **Settings → Video**. The phone serves an OBS Browser Source page and answers the browser's SDP offer directly; media never leaves the LAN. OBS receives H.264/VP8 video plus Opus microphone audio when microphone permission is granted. No plugin or PC server is required.

The server uses port **8080**. The 8-character code is stored on the phone and persists across CamLink restarts, so the OBS URL stays stable while the phone keeps the same IP and port.

### If the link does not open

- Both devices must be on the same Wi-Fi and the router must allow client-to-
  client traffic. Guest Wi-Fi and “AP isolation” prevent this.
- Disable mobile data temporarily if the phone routes through the carrier.
- Allow CamLink to run in the background (battery optimisation may kill it).
- The link contains a private token; do not post it publicly.

## 3. Broadcast mode

This Android build no longer exposes the server/WebRTC broadcast controls. The
app is a direct camera-link endpoint only. Do not run `npm start` for the phone
app; OBS talks directly to the URL shown on the phone.

## Rebuild from source

Use Android Studio Ladybug+ with Android SDK 35, or a machine with JDK 17:

```bash
cd android
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/Android/Sdk
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The repository includes `android/gradlew` and
`android/gradle/wrapper/gradle-wrapper.jar`.

## Notes

- Debug builds use the Android debug keystore. Installing a build signed with a
  different key later requires uninstalling the current app first.
- Direct mode uses phone-hosted WebRTC; the old server/broadcast UI is
  removed from the Android app.
- NDI and clean HDMI are native optional paths. NDI requires the licensed
  official SDK and is disabled in this build. HDMI requires a USB-C/HDMI
  adapter and a supported phone.
- This APK compiled successfully but has not been run on physical hardware on
  this Linux host. Validate camera, foreground service, Wi-Fi and OBS playback
  on the target phone.
