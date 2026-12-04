import SwiftUI
import UIKit
import Photos

struct SettingsScreen: View {
    @EnvironmentObject private var app: AppState
    @State private var showResetConfirm = false
    @State private var showClearGalleryConfirm = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                PSPageHeader(
                    eyebrow: "Control room",
                    title: "Settings",
                    subtitle: "Hardware capabilities are detected at runtime. Unsupported controls stay visible but disabled — never simulated."
                )

                if app.streaming.isBroadcasting {
                    PSBanner(
                        title: "Broadcast in progress",
                        message: "Camera and encoder changes may briefly renegotiate the stream. Distribution settings apply to the next session.",
                        tone: .accent,
                        icon: "info.circle"
                    )
                }

                serverCard
                broadcastCard
                cameraCard
                qualityCard
                colorCard
                audioCard
                outputsCard
                storageCard
                diagnosticsCard
                platformLimitsCard
                aboutCard
            }
            .frame(maxWidth: 1120, alignment: .leading)
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .center)
        }
        .background(PSTheme.background)
        .confirmationDialog("Reset all settings?", isPresented: $showResetConfirm, titleVisibility: .visible) {
            Button("Reset settings", role: .destructive) {
                app.settingsStore.reset()
                app.toast.show("Settings reset to defaults.", tone: .info)
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Presets, captures and the active session are not removed.")
        }
        .confirmationDialog("Clear the in-app gallery?", isPresented: $showClearGalleryConfirm, titleVisibility: .visible) {
            Button("Clear gallery", role: .destructive) {
                app.clearGallery()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Photos already saved to the system library are not affected.")
        }
    }

    // MARK: - Server

    private var serverCard: some View {
        SettingsCard(eyebrow: "Network", title: "Server", icon: "antenna.radiowaves.left.and.right") {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text("Signaling + REST endpoint")
                        .font(.system(size: 12))
                        .foregroundStyle(PSTheme.textSecondary)
                    Spacer()
                    healthBadge
                }
                PSTextField(placeholder: "https://stream.example.com", text: app.binding(\.serverURL), keyboard: .URL)
                Text("Use the server origin. REST is called at /api and the WebSocket at /ws with role=broadcaster.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)
                if app.isUsingLoopbackServer {
                    PSBanner(
                        title: "Loopback address",
                        message: "127.0.0.1 cannot be reached from a physical iPhone. Enter your Mac's LAN IP or a public HTTPS host.",
                        tone: .warning,
                        icon: "wifi.exclamationmark"
                    )
                }
                HStack(spacing: 10) {
                    PSButton(title: "Test connection", systemImage: "antenna.radiowaves.left.and.right", kind: .secondary, isLoading: app.isCheckingHealth) {
                        Task { await app.refreshHealth() }
                    }
                    if let health = app.health {
                        Text("v\(health.version) · protocol \(health.protocolVersion) · \(health.turnConfigured ? "TURN" : "STUN only")")
                            .font(.psMono(10))
                            .foregroundStyle(health.turnConfigured ? PSTheme.success : PSTheme.warning)
                    }
                }
                if case .failed(let message) = app.healthState {
                    Text(message)
                        .font(.system(size: 11))
                        .foregroundStyle(PSTheme.danger)
                }
            }
        }
    }

    private var healthBadge: some View {
        switch app.healthState {
        case .idle: return PSBadge(text: "Not checked", tone: .neutral)
        case .loading: return PSBadge(text: "Checking", tone: .accent)
        case .healthy: return PSBadge(text: "Online", tone: .success, dot: true)
        case .failed: return PSBadge(text: "Unreachable", tone: .danger, dot: true)
        }
    }

    // MARK: - Broadcast

    private var broadcastCard: some View {
        SettingsCard(eyebrow: "Distribution", title: "Broadcast defaults", icon: "dot.radiowaves.left.and.right") {
            VStack(alignment: .leading, spacing: 12) {
                PSFieldLabel(text: "Display name")
                PSTextField(placeholder: "CamLink Camera", text: app.binding(\.displayName))
                PSFieldLabel(text: "Visibility")
                PSSegmented(
                    options: SessionVisibility.allCases.map { (value: $0, label: $0.label) },
                    selection: app.binding(\.visibility)
                )
                if app.settings.visibility == .privateStream {
                    PSFieldLabel(text: "Password", hint: "6–72 characters")
                    PSTextField(placeholder: "Stream password", text: app.binding(\.password), isSecure: true)
                }
                PSFieldLabel(text: "Viewer limit", hint: "server maximum 12")
                PSSegmented(
                    options: [1, 2, 4, 6, 8, 12].map { (value: $0, label: "\($0)") },
                    selection: app.binding(\.maxViewers)
                )
                PSToggleRow(
                    title: "Automatic signaling reconnect",
                    detail: "Retries with exponential backoff after a WebSocket drop. Existing peers are recreated on ready.",
                    isOn: app.binding(\.autoReconnect)
                )
                PSToggleRow(
                    title: "Thermal bitrate guard",
                    detail: "Reduces the target bitrate when iOS reports serious or critical thermal pressure.",
                    isOn: app.binding(\.thermalGuard)
                )
                PSInfoRow(label: "Session length", value: "480 minutes")
                PSInfoRow(label: "Stream protocol", value: "WebRTC · protocol v1")
            }
        }
    }

    // MARK: - Camera

    private var cameraCard: some View {
        SettingsCard(eyebrow: "Capture", title: "Camera", icon: "camera") {
            VStack(alignment: .leading, spacing: 12) {
                PSFieldLabel(text: "Default facing")
                PSSegmented(
                    options: CameraFacing.allCases.map { (value: $0, label: $0.label) },
                    selection: app.binding(\.facing)
                )
                PSFieldLabel(text: "Camera lens", hint: "\(app.camera.capabilities.lenses.count) detected")
                Menu {
                    ForEach(app.camera.capabilities.lenses) { lens in
                        Button {
                            app.selectLens(lens)
                        } label: {
                            HStack {
                                Text(lens.name)
                                if lens.id == app.camera.capabilities.activeLensID {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }
                } label: {
                    HStack {
                        Text(app.camera.capabilities.activeLens?.name ?? "Automatic (wide)")
                            .font(.system(size: 14))
                            .foregroundStyle(PSTheme.textPrimary)
                        Spacer()
                        Image(systemName: "chevron.up.chevron.down")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(PSTheme.textTertiary)
                    }
                    .padding(.horizontal, 14)
                    .frame(height: 44)
                    .background(PSTheme.backgroundRaised)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(PSTheme.stroke, lineWidth: 1))
                }
                if let lens = app.camera.capabilities.activeLens {
                    Text("\(lens.typeLabel) · \(lens.facing.label) · torch \(lens.hasTorch ? "available" : "unavailable") · \(String(format: "%.1f", lens.minZoom))–\(String(format: "%.1f", lens.maxZoom))×")
                        .font(.system(size: 10))
                        .foregroundStyle(PSTheme.textTertiary)
                }

                PSFieldLabel(text: "Composition grid")
                PSSegmented(
                    options: GridMode.allCases.map { (value: $0, label: $0.label) },
                    selection: app.binding(\.grid)
                )
                PSToggleRow(title: "Safe-area guides", detail: "Title-safe and action-safe borders in the preview only.", isOn: app.binding(\.safeArea))
                PSToggleRow(title: "Horizontal level", detail: "Core Motion horizon; preview only.", isOn: app.binding(\.level), isDisabled: !app.motion.isAvailable)
                PSToggleRow(title: "Mirror front preview", detail: "Preview only. The outgoing frame is never mirrored.", isOn: app.binding(\.mirrorFrontPreview))

                PSCardDivider()
                PSInfoRow(label: "Detected format", value: app.camera.capabilities.formatSummary)
                PSInfoRow(label: "Pixel format", value: app.camera.capabilities.pixelFormatSummary)
                PSInfoRow(label: "Photo maximum", value: "\(app.camera.capabilities.maxPhotoWidth)×\(app.camera.capabilities.maxPhotoHeight)")
                PSInfoRow(label: "Torch", value: app.camera.capabilities.supportsTorch ? "Available" : "Unavailable", valueColor: app.camera.capabilities.supportsTorch ? PSTheme.success : PSTheme.textSecondary)
                Text(app.camera.capabilities.detectionSummary)
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    // MARK: - Quality

    private var qualityCard: some View {
        SettingsCard(eyebrow: "Encoder", title: "Video quality", icon: "film") {
            VStack(alignment: .leading, spacing: 12) {
                PSFieldLabel(text: "Resolution", hint: app.camera.capabilities.maxFrameRate > 0 ? "detected from lens formats" : "camera starting…")
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)], spacing: 8) {
                    ForEach(ResolutionID.allCases) { resolution in
                        let support = app.camera.capabilities.resolutionSupport(for: resolution)
                        let isSupported = support?.isSupported ?? true
                        Button {
                            selectResolution(resolution)
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(resolution.label)
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundStyle(PSTheme.textPrimary)
                                    Text(support?.detail ?? "\(resolution.width)×\(resolution.height)")
                                        .font(.system(size: 9))
                                        .foregroundStyle(PSTheme.textTertiary)
                                }
                                Spacer()
                                if app.settings.resolutionID == resolution {
                                    Image(systemName: "checkmark.circle.fill")
                                        .foregroundStyle(PSTheme.accent)
                                }
                            }
                            .padding(10)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(app.settings.resolutionID == resolution ? PSTheme.accentSoft : PSTheme.backgroundRaised)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    .stroke(app.settings.resolutionID == resolution ? PSTheme.accent.opacity(0.4) : PSTheme.stroke, lineWidth: 1)
                            )
                            .opacity(isSupported ? 1 : 0.4)
                        }
                        .buttonStyle(PSPressableStyle())
                        .disabled(!isSupported)
                    }
                }
                PSFieldLabel(text: "Frame rate")
                PSSegmented(
                    options: FrameRateOption.all.map { (value: $0, label: "\($0)") },
                    selection: app.binding(\.fps),
                    disabledValues: unsupportedFrameRates
                )
                PSFieldLabel(text: "Bitrate target", hint: PSFormat.bitrate(app.settings.bitrateKbps))
                PSSliderRow(
                    title: "Upload target",
                    valueLabel: PSFormat.bitrate(app.settings.bitrateKbps),
                    value: Binding(
                        get: { Double(app.settings.bitrateKbps) },
                        set: { value in app.patchSettings { $0.bitrateKbps = Int(value.rounded()) } }
                    ),
                    range: 500...20_000
                )
                Text("The target is applied per viewer peer through RTCRtpEncodingParameters. Aggregate upload rises with viewer count.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)
            }
        }
    }

    // MARK: - Color

    private var colorCard: some View {
        SettingsCard(eyebrow: "Color pipeline", title: "Color & monitoring", icon: "camera.filters") {
            VStack(alignment: .leading, spacing: 12) {
                PSFieldLabel(text: "Capture color space", hint: app.camera.capabilities.supportedColorSpaces.joined(separator: ", "))
                PSSegmented(
                    options: [
                        (value: HDRMode.standard, label: "Standard"),
                        (value: HDRMode.hlg, label: "HLG HDR"),
                    ],
                    selection: app.binding(\.hdrMode),
                    disabledValues: app.camera.capabilities.supportsAnyHDR ? [] : [.hlg]
                )
                Text(app.camera.capabilities.supportsAnyHDR
                     ? "The active lens reports HLG support. HDR is applied to capture and the clean preview; the WebRTC path is 8-bit and may tone-map."
                     : "This lens/format reports SDR only. The HLG option is disabled; CamLink does not simulate HDR.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)
                    .fixedSize(horizontal: false, vertical: true)

                PSFieldLabel(text: "Monitoring LUT", hint: "preview only")
                PSSegmented(
                    options: MonitorLUT.allCases.map { (value: $0, label: $0 == .off ? "Off" : $0.label) },
                    selection: app.binding(\.monitorLUT)
                )
                Text("The LUT is rendered in the Metal preview path only. It never affects WebRTC, photos, NDI or clean HDMI.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)

                PSBanner(
                    title: "Native Log unavailable on this pipeline",
                    message: "AVFoundation's 8-bit AVCaptureVideoDataOutput path does not expose a native Log transfer function here. CamLink will not label a desaturated preview as LOG.",
                    tone: .warning,
                    icon: "exclamationmark.triangle"
                )
            }
        }
    }

    // MARK: - Audio

    private var audioCard: some View {
        SettingsCard(eyebrow: "Sound", title: "Audio", icon: "mic") {
            VStack(alignment: .leading, spacing: 12) {
                PSToggleRow(
                    title: "Broadcast microphone",
                    detail: "When live, WebRTC's audio device module owns the microphone and its built-in processing. Standby metering uses AVCapture audio.",
                    isOn: app.binding(\.audioEnabled)
                )
                PSToggleRow(
                    title: "Voice processing",
                    detail: "Configures AVAudioSession .voiceChat (echo cancellation/processing). Disable for .videoRecording and a cleaner raw microphone path.",
                    isOn: app.binding(\.voiceProcessing)
                )
                HStack(spacing: 8) {
                    PSLevelMeter(level: app.micLevel, height: 5)
                    Text("\(Int(app.micLevel * 100))%")
                        .font(.psMono(10))
                        .foregroundStyle(PSTheme.textSecondary)
                }
                PSInfoRow(label: "Input route", value: app.audioSession.routeName)
                PSInfoRow(label: "Input available", value: app.audioSession.inputAvailable ? "Yes" : "No")
                PSInfoRow(label: "Sample rate", value: app.audioSession.sampleRate > 0 ? String(format: "%.0f Hz", app.audioSession.sampleRate) : "—")
                PSInfoRow(label: "Mic permission", value: app.camera.microphoneAuthorization.label)
                Text("iOS allows one microphone capture pipeline at a time. CamLink suspends AVCapture audio while WebRTC is live; NDI therefore sends video only during a WebRTC broadcast.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)
            }
        }
    }

    // MARK: - Outputs

    private var outputsCard: some View {
        SettingsCard(eyebrow: "Outputs", title: "NDI & clean HDMI", icon: "display") {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("NDI")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(PSTheme.textPrimary)
                        Text(app.ndi.isAvailable ? "Official NDI SDK adapter compiled in." : app.ndi.unavailableReason)
                            .font(.system(size: 11))
                            .foregroundStyle(PSTheme.textSecondary)
                    }
                    Spacer()
                    PSBadge(text: app.ndi.isRunning ? "Sending" : (app.ndi.isAvailable ? "Available" : "Unavailable"), tone: app.ndi.isRunning ? .success : (app.ndi.isAvailable ? .accent : .neutral))
                }
                Toggle("Enable NDI output", isOn: Binding(
                    get: { app.settings.ndiEnabled },
                    set: { enabled in
                        if enabled && !app.ndi.isAvailable {
                            app.toast.show("This build has no NDI SDK. See native/ndi/ios/README.md.", tone: .warning)
                            return
                        }
                        app.patchSettings { $0.ndiEnabled = enabled }
                    }
                ))
                .tint(PSTheme.accent)
                .disabled(!app.ndi.isAvailable)
                Text("NDI licensing and the official iOS SDK are not bundled. The sender compiles without the SDK and reports unavailable.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)

                PSCardDivider()
                HStack {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("Clean HDMI / external display")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(PSTheme.textPrimary)
                        Text(app.externalDisplay.isConnected ? "\(app.externalDisplay.resolution) · second window, no overlays" : "No external display detected")
                            .font(.system(size: 11))
                            .foregroundStyle(PSTheme.textSecondary)
                    }
                    Spacer()
                    PSBadge(text: app.externalDisplay.isHosting ? "Live" : (app.externalDisplay.isConnected ? "Connected" : "None"), tone: app.externalDisplay.isHosting ? .success : .neutral, dot: app.externalDisplay.isHosting)
                }
                PSToggleRow(
                    title: "Fill external screen",
                    detail: "Off letterboxes (aspect fit). On crops to fill (aspect fill).",
                    isOn: Binding(
                        get: { app.settings.hdmiAspectFill },
                        set: { newValue in app.patchSettings { $0.hdmiAspectFill = newValue } }
                    )
                )
                Text("The external window is a real second UIWindow hosting a second AVCaptureVideoPreviewLayer on the same session. iOS/DisplayPort bandwidth, adapters and HDCP can limit resolution; AirPlay mirroring is not an app-controlled clean feed.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)
            }
        }
    }

    // MARK: - Storage

    private var storageCard: some View {
        SettingsCard(eyebrow: "Files", title: "Photos & storage", icon: "externaldrive") {
            VStack(alignment: .leading, spacing: 12) {
                PSToggleRow(
                    title: "Save captures to Photos",
                    detail: "Uses add-only authorization. Captures are always written to app storage first.",
                    isOn: app.binding(\.saveToPhotos)
                )
                PSInfoRow(label: "Photos permission", value: photoPermissionLabel)
                PSInfoRow(label: "In-app captures", value: "\(app.photoStore.photos.count)")
                PSInfoRow(label: "Local storage", value: app.photoStore.totalBytesLabel)
                HStack(spacing: 10) {
                    PSButton(title: "Request access", systemImage: "photo.badge.plus", kind: .secondary) {
                        Task { await app.requestPhotoLibraryAccess() }
                    }
                    PSButton(title: "Clear gallery", systemImage: "trash", kind: .danger) {
                        showClearGalleryConfirm = true
                    }
                }
            }
        }
    }

    private var photoPermissionLabel: String {
        switch app.photoStore.libraryStatus {
        case .authorized: return "Authorized"
        case .limited: return "Limited"
        case .denied: return "Denied"
        case .restricted: return "Restricted"
        case .notDetermined: return "Not requested"
        @unknown default: return "Unknown"
        }
    }

    // MARK: - Diagnostics

    private var diagnosticsCard: some View {
        SettingsCard(eyebrow: "Runtime", title: "Diagnostics", icon: "waveform.path.ecg") {
            VStack(alignment: .leading, spacing: 10) {
                PSInfoRow(label: "Network", value: app.network.interfaceLabel)
                PSInfoRow(label: "Expensive / constrained", value: "\(app.network.isExpensive ? "yes" : "no") / \(app.network.isConstrained ? "yes" : "no")")
                PSInfoRow(label: "Battery", value: app.device.batteryPercent.map { "\($0)%" } ?? "Unknown")
                PSInfoRow(label: "Thermal state", value: app.device.thermalLabel)
                PSInfoRow(label: "Low power mode", value: app.device.lowPowerModeEnabled ? "On" : "Off")
                PSInfoRow(label: "Camera", value: app.camera.runState.label)
                PSInfoRow(label: "Signaling", value: app.streaming.signalingState.label)
                PSInfoRow(label: "Viewers", value: "\(app.streaming.viewerCount) / \(app.streaming.viewerLimit)")
                PSInfoRow(label: "Upload", value: PSFormat.bitrate(app.streaming.diagnostics.bitrateKbps))
                PSInfoRow(label: "Signaling RTT", value: "\(app.streaming.signalingRTTms) ms")
                PSInfoRow(label: "Codec", value: app.streaming.diagnostics.codec)
                PSInfoRow(label: "Quality limitation", value: app.streaming.diagnostics.limitation)
                if let error = app.camera.lastError {
                    Text(error)
                        .font(.system(size: 11))
                        .foregroundStyle(PSTheme.danger)
                }
            }
        }
    }

    // MARK: - Limits / about

    private var platformLimitsCard: some View {
        SettingsCard(eyebrow: "Honest limits", title: "Platform behavior", icon: "info.circle") {
            VStack(alignment: .leading, spacing: 10) {
                limitRow("Background capture", "iOS suspends camera capture when CamLink is backgrounded. The app requests a short background task to pause gracefully; it does not claim background video.")
                limitRow("HDR", "HLG is offered only when the active format reports support. WebRTC output is 8-bit; photos keep the capture's data.")
                limitRow("Native Log", "Native Log is not exposed by this AVFoundation pipeline. No desaturated preview is ever labeled LOG.")
                limitRow("Audio ownership", "WebRTC's audio device module owns the microphone while broadcasting. AVCapture audio meters standby and NDI audio is unavailable during WebRTC output.")
                limitRow("External display", "Lightning adapters expose lower-resolution displays and may mirror system chrome; USB-C DisplayPort Alt Mode supports higher output. HDCP can block capture on protected content.")
                limitRow("NDI", "NDI requires the official SDK and a valid NDI license. The adapter is compiled out by default and truthfully reports unavailable.")
                limitRow("Simulator", "The iOS Simulator has no camera. Use a physical iPhone for camera, HDR, torch, external display and WebRTC testing.")
            }
        }
    }

    private var aboutCard: some View {
        SettingsCard(eyebrow: "CamLink", title: "About", icon: "camera.viewfinder") {
            VStack(alignment: .leading, spacing: 8) {
                PSInfoRow(label: "Bundle", value: Bundle.main.bundleIdentifier ?? "studio.camlink.ios")
                PSInfoRow(label: "Version", value: appVersion)
                PSInfoRow(label: "Protocol", value: "CamLink v1")
                PSInfoRow(label: "WebRTC", value: "stasel/WebRTC 158.x")
                PSInfoRow(label: "NDI", value: app.ndi.isAvailable ? "SDK linked" : "Not linked")
                HStack {
                    PSButton(title: "Reset settings", systemImage: "arrow.counterclockwise", kind: .danger) {
                        showResetConfirm = true
                    }
                    Spacer()
                }
                .padding(.top, 4)
                Text("Native iPhone camera-to-OBS broadcast client. See ios/README.md for build verification and platform limits.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)
                    .padding(.top, 4)
            }
        }
    }

    // MARK: - Helpers

    private var appVersion: String {
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0"
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
        return "\(version) (\(build))"
    }

    private var unsupportedFrameRates: Set<Int> {
        let support = app.camera.capabilities.resolutionSupport(for: app.settings.resolutionID)
        guard let support, support.isSupported, support.maxFPS > 0 else { return [] }
        return Set(FrameRateOption.all.filter { Double($0) > support.maxFPS + 0.01 })
    }

    private func selectResolution(_ resolution: ResolutionID) {
        app.patchSettings { settings in
            settings.resolutionID = resolution
            let support = app.camera.capabilities.resolutionSupport(for: resolution)
            if let support, support.maxFPS > 0, Double(settings.fps) > support.maxFPS + 0.01 {
                settings.fps = FrameRateOption.all.filter { Double($0) <= support.maxFPS + 0.01 }.max() ?? 30
            }
        }
    }

    private func limitRow(_ title: String, _ detail: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(title)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(PSTheme.textPrimary)
            Text(detail)
                .font(.system(size: 10))
                .foregroundStyle(PSTheme.textTertiary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

private struct SettingsCard<Content: View>: View {
    let eyebrow: String
    let title: String
    let icon: String
    let content: Content

    init(eyebrow: String, title: String, icon: String, @ViewBuilder content: () -> Content) {
        self.eyebrow = eyebrow
        self.title = title
        self.icon = icon
        self.content = content()
    }

    var body: some View {
        PSCard {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 10) {
                    Image(systemName: icon)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(PSTheme.accent)
                        .frame(width: 32, height: 32)
                        .background(PSTheme.surfaceHighlight)
                        .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                    VStack(alignment: .leading, spacing: 2) {
                        PSEyebrow(text: eyebrow)
                        Text(title)
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(PSTheme.textPrimary)
                    }
                    Spacer()
                }
                content
            }
        }
    }
}
