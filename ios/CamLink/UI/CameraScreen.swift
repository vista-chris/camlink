import SwiftUI
import AVFoundation
import UIKit

struct CameraScreen: View {
    @EnvironmentObject private var app: AppState
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    @State private var focusPoint: CGPoint?
    @State private var focusVisible = false
    @State private var showControls = false
    @State private var showLensPicker = false
    @State private var showEndDialog = false
    @State private var flash = false

    var body: some View {
        GeometryReader { geometry in
            if horizontalSizeClass == .regular {
                HStack(spacing: 0) {
                    viewfinder(size: geometry.size)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    CameraControlRail(showControls: $showControls, showLensPicker: $showLensPicker)
                        .frame(width: min(360, max(320, geometry.size.width * 0.3)))
                }
            } else {
                viewfinder(size: geometry.size)
            }
        }
        .background(Color.black)
        .sheet(isPresented: $showControls) {
            CameraQuickSheet()
                .environmentObject(app)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .sheet(isPresented: $showLensPicker) {
            LensPickerSheet()
                .environmentObject(app)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .confirmationDialog("End this broadcast?", isPresented: $showEndDialog, titleVisibility: .visible) {
            Button("End broadcast", role: .destructive) {
                Task { await app.endBroadcast() }
            }
            Button("Keep broadcasting", role: .cancel) {}
        } message: {
            Text("Viewers disconnect immediately. Photos already captured stay in your gallery.")
        }
    }

    // MARK: - Viewfinder

    private func viewfinder(size: CGSize) -> some View {
        ZStack {
            Color.black
            if app.camera.runState.isRunning {
                preview(size: size)
            }

            LinearGradient(
                colors: [.black.opacity(0.62), .clear, .clear, .black.opacity(0.82)],
                startPoint: .top,
                endPoint: .bottom
            )
            .allowsHitTesting(false)

            if app.settings.grid != .off || app.settings.safeArea || app.settings.level {
                PSGridOverlay(
                    mode: app.settings.grid,
                    safeArea: app.settings.safeArea,
                    showLevel: app.settings.level,
                    roll: app.motion.rollDegrees
                )
            }

            if let focusPoint, focusVisible {
                PSFocusReticle()
                    .position(focusPoint)
                    .transition(.scale(scale: 0.75).combined(with: .opacity))
            }

            VStack(spacing: 0) {
                topBar
                statusChips
                Spacer()
                if !app.camera.runState.isRunning {
                    cameraIssuePanel
                        .padding(.horizontal, 20)
                } else if app.streaming.isStarting {
                    connectingCard
                }
                Spacer()
                bottomBar
            }
            .padding(.horizontal, 14)
            .padding(.top, 8)
            .padding(.bottom, 14)

            if flash {
                Color.white.opacity(0.72)
                    .ignoresSafeArea()
                    .allowsHitTesting(false)
                    .transition(.opacity)
            }
        }
        .clipped()
    }

    @ViewBuilder
    private func preview(size: CGSize) -> some View {
        if app.settings.monitorLUT != .off {
            MonitorLUTPreview(
                camera: app.camera,
                lut: app.settings.monitorLUT,
                facing: app.settings.facing,
                mirrorFront: app.settings.mirrorFrontPreview
            )
            .contentShape(Rectangle())
            .gesture(
                SpatialTapGesture()
                    .onEnded { value in
                        let normalized = CGPoint(
                            x: min(max(value.location.x / max(1, size.width), 0), 1),
                            y: min(max(value.location.y / max(1, size.height), 0), 1)
                        )
                        app.focus(atDevicePoint: normalized)
                        revealFocus(at: value.location)
                    }
            )
        } else {
            CameraPreviewView(
                session: app.camera.session,
                facing: app.settings.facing,
                mirrorFront: app.settings.mirrorFrontPreview,
                currentZoom: app.camera.zoomFactor,
                onFocusTap: { devicePoint, layerPoint in
                    app.focus(atDevicePoint: devicePoint)
                    revealFocus(at: layerPoint)
                },
                onZoom: { factor in
                    app.setZoom(factor)
                }
            )
        }
    }

    private var topBar: some View {
        HStack(spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: "camera.viewfinder")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(PSTheme.accent)
                Text("CamLink")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(PSTheme.textPrimary)
            }
            .padding(.horizontal, 11)
            .frame(height: 34)
            .background(.ultraThinMaterial)
            .background(PSTheme.background.opacity(0.42))
            .clipShape(Capsule())
            .overlay(Capsule().stroke(PSTheme.stroke.opacity(0.7), lineWidth: 1))

            PSBadge(
                text: app.streaming.phase.label.uppercased(),
                tone: phaseTone,
                dot: true
            )

            if app.settings.hdrMode == .hlg, app.camera.capabilities.supportsAnyHDR {
                PSBadge(text: "HLG", tone: .purple)
            }

            Spacer()

            if let battery = app.device.batteryPercent {
                HStack(spacing: 4) {
                    Image(systemName: batteryIcon)
                        .font(.system(size: 11, weight: .semibold))
                    Text("\(battery)%")
                        .font(.psMono(11))
                }
                .foregroundStyle(battery < 20 ? PSTheme.danger : PSTheme.textSecondary)
                .padding(.horizontal, 9)
                .frame(height: 30)
                .background(.ultraThinMaterial)
                .background(PSTheme.background.opacity(0.4))
                .clipShape(Capsule())
            }

            PSIconButton(systemImage: "gearshape", size: 34, background: PSTheme.background.opacity(0.4)) {
                app.selectedTab = .settings
            }
        }
    }

    private var statusChips: some View {
        HStack(spacing: 6) {
            metadataChip(app.camera.snapshot.resolutionLabel.isEmpty ? "—" : app.camera.snapshot.resolutionLabel)
            metadataChip("\(app.settings.fps) FPS")
            if app.settings.monitorLUT != .off {
                metadataChip("LUT preview")
            }
            if app.streaming.isAudioActive == false && app.settings.audioEnabled {
                PSBadge(text: "NO MIC", tone: .warning, icon: "mic.slash")
            }
            Spacer()
            if app.streaming.isBroadcasting {
                HStack(spacing: 5) {
                    PSStatusDot(color: app.streaming.phase == .live ? PSTheme.success : PSTheme.warning)
                    Text("\(app.streaming.viewerCount) viewers")
                        .font(.psMono(10))
                        .foregroundStyle(PSTheme.textPrimary)
                }
                .padding(.horizontal, 9)
                .frame(height: 26)
                .background(PSTheme.background.opacity(0.5))
                .clipShape(Capsule())
            }
        }
        .padding(.top, 8)
    }

    private var bottomBar: some View {
        VStack(spacing: 12) {
            HStack(spacing: 6) {
                metadataChip(streamStatusLabel)
                metadataChip("\(app.streaming.targetBitrateKbps) kbps target")
                metadataChip("\(app.settings.resolutionID.shortLabel) · \(app.settings.fps) fps")
                if app.settings.level, app.motion.isAvailable {
                    metadataChip(String(format: "%+.1f°", app.motion.rollDegrees))
                }
                Spacer(minLength: 0)
            }

            HStack(alignment: .center, spacing: 16) {
                galleryButton

                VStack(spacing: 5) {
                    PSIconButton(
                        systemImage: micIcon,
                        size: 44,
                        tint: app.streaming.isMuted ? PSTheme.danger : PSTheme.textPrimary,
                        isActive: !app.streaming.isMuted && app.settings.audioEnabled
                    ) {
                        app.toggleMute()
                    }
                    PSLevelMeter(level: app.micLevel, height: 3)
                        .frame(width: 44)
                }

                Spacer(minLength: 0)

                shutterButton

                Spacer(minLength: 0)

                broadcastButton
            }

            if app.streaming.isBroadcasting {
                HStack(spacing: 8) {
                    if app.streaming.phase == .live {
                        Button { app.pauseBroadcast() } label: {
                            Label("Pause", systemImage: "pause.fill")
                                .font(.system(size: 11, weight: .semibold))
                        }
                        .foregroundStyle(PSTheme.textSecondary)
                    } else if app.streaming.phase == .paused {
                        Button { app.resumeBroadcast() } label: {
                            Label("Resume", systemImage: "play.fill")
                                .font(.system(size: 11, weight: .semibold))
                        }
                        .foregroundStyle(PSTheme.success)
                    }
                    if let startedAt = app.streaming.startedAt {
                        TimelineView(.periodic(from: .now, by: 1)) { context in
                            Text(PSFormat.duration(Int(context.date.timeIntervalSince(startedAt))))
                                .font(.psMono(11))
                                .foregroundStyle(PSTheme.textSecondary)
                        }
                    }
                    Spacer()
                    if app.streaming.phase == .reconnecting {
                        Text("Signaling reconnecting…")
                            .font(.system(size: 11))
                            .foregroundStyle(PSTheme.warning)
                    }
                }
            }
        }
    }

    private var galleryButton: some View {
        Button {
            app.selectedTab = .gallery
        } label: {
            ZStack {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(PSTheme.background.opacity(0.55))
                    .frame(width: 48, height: 48)
                if let latest = app.photoStore.latestPhoto,
                   let image = UIImage(contentsOfFile: app.photoStore.thumbnailURL(for: latest).path) {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: 42, height: 42)
                        .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                } else {
                    Image(systemName: "photo.on.rectangle")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(PSTheme.textPrimary)
                }
            }
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(PSTheme.strokeStrong, lineWidth: 1)
            )
        }
        .buttonStyle(PSPressableStyle())
        .accessibilityLabel("Open gallery")
    }

    private var shutterButton: some View {
        Button {
            flash = true
            app.capturePhoto()
            Task {
                try? await Task.sleep(nanoseconds: 110_000_000)
                withAnimation(.easeOut(duration: 0.22)) { flash = false }
            }
        } label: {
            ZStack {
                Circle()
                    .stroke(Color.white, lineWidth: 3)
                    .frame(width: 76, height: 76)
                Circle()
                    .fill(app.isCapturingPhoto ? PSTheme.textTertiary : Color.white)
                    .frame(width: 62, height: 62)
                if app.isCapturingPhoto {
                    ProgressView().tint(.black)
                }
            }
            .shadow(color: .black.opacity(0.45), radius: 10)
        }
        .buttonStyle(PSPressableStyle())
        .disabled(!app.camera.runState.isRunning || app.isCapturingPhoto)
        .accessibilityLabel("Capture photo")
    }

    @ViewBuilder
    private var broadcastButton: some View {
        if app.streaming.isBroadcasting {
            PSButton(title: "End", systemImage: "stop.fill", kind: .danger) {
                showEndDialog = true
            }
        } else if app.streaming.isStarting {
            PSButton(title: "Connecting", systemImage: "antenna.radiowaves.left.and.right", kind: .secondary, isLoading: true, isDisabled: true) {}
        } else {
            PSButton(title: "Go live", systemImage: "dot.radiowaves.left.and.right", kind: .primary) {
                Task { await app.goLive() }
            }
            .disabled(!app.camera.runState.isRunning)
        }
    }

    private var connectingCard: some View {
        VStack(spacing: 10) {
            ProgressView().tint(PSTheme.accent)
            Text(app.streaming.phase == .starting ? "Creating broadcast session…" : "Waiting for signaling…")
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(PSTheme.textPrimary)
            Text("The viewer link appears in Connections when the server is ready.")
                .font(.system(size: 11))
                .foregroundStyle(PSTheme.textSecondary)
                .multilineTextAlignment(.center)
        }
        .padding(16)
        .background(.ultraThinMaterial)
        .background(PSTheme.surface.opacity(0.86))
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(PSTheme.strokeStrong, lineWidth: 1)
        )
        .padding(.horizontal, 30)
    }

    private var cameraIssuePanel: some View {
        VStack(spacing: 12) {
            Image(systemName: cameraIssueIcon)
                .font(.system(size: 28, weight: .light))
                .foregroundStyle(PSTheme.warning)
            Text(cameraIssueTitle)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(PSTheme.textPrimary)
            Text(cameraIssueMessage)
                .font(.system(size: 12))
                .foregroundStyle(PSTheme.textSecondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            HStack(spacing: 10) {
                if app.camera.authorization == .denied || app.camera.authorization == .restricted {
                    PSButton(title: "Open Settings", systemImage: "gear", kind: .secondary) {
                        app.openSystemSettings()
                    }
                }
                PSButton(title: "Retry camera", systemImage: "arrow.clockwise", kind: .primary) {
                    app.camera.start()
                }
            }
            if app.camera.runState.isRunning == false, app.camera.authorization == .unknown {
                Text("Permissions are requested only when the camera starts.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)
            }
        }
        .padding(18)
        .background(.ultraThinMaterial)
        .background(PSTheme.surface.opacity(0.9))
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(PSTheme.strokeStrong, lineWidth: 1)
        )
    }

    // MARK: - Helpers

    private func metadataChip(_ text: String) -> some View {
        Text(text)
            .font(.psMono(10))
            .foregroundStyle(PSTheme.textPrimary)
            .padding(.horizontal, 8)
            .frame(height: 26)
            .background(PSTheme.background.opacity(0.52))
            .clipShape(Capsule())
            .overlay(Capsule().stroke(PSTheme.stroke.opacity(0.6), lineWidth: 1))
    }

    private func revealFocus(at point: CGPoint) {
        withAnimation(.spring(response: 0.25, dampingFraction: 0.7)) {
            focusPoint = point
            focusVisible = true
        }
        Task {
            try? await Task.sleep(nanoseconds: 1_800_000_000)
            withAnimation(.easeOut(duration: 0.2)) { focusVisible = false }
        }
    }

    private var streamStatusLabel: String {
        if app.streaming.isPaused { return "Paused" }
        if app.streaming.isBroadcasting { return "Live · \(PSFormat.bitrate(app.streaming.diagnostics.bitrateKbps))" }
        if app.streaming.isStarting { return "Connecting" }
        return "Not sending"
    }

    private var phaseTone: PSBadgeTone {
        switch app.streaming.phase {
        case .live: return .success
        case .paused: return .warning
        case .starting, .connecting, .reconnecting: return .accent
        case .stopping: return .warning
        case .idle: return .neutral
        }
    }

    private var micIcon: String {
        app.streaming.isMuted || !app.settings.audioEnabled ? "mic.slash" : "mic"
    }

    private var batteryIcon: String {
        let level = app.device.batteryLevel
        guard level >= 0 else { return "battery.0" }
        switch level {
        case ..<0.2: return "battery.25"
        case ..<0.45: return "battery.25"
        case ..<0.7: return "battery.50"
        case ..<0.9: return "battery.75"
        default: return "battery.100"
        }
    }

    private var cameraIssueIcon: String {
        if app.camera.authorization == .denied || app.camera.authorization == .restricted { return "camera.fill" }
        if case .unavailable = app.camera.runState { return "iphone.slash" }
        return "exclamationmark.triangle"
    }

    private var cameraIssueTitle: String {
        if app.camera.authorization == .denied { return "Camera access is off" }
        if app.camera.authorization == .restricted { return "Camera access is restricted" }
        if case .unavailable = app.camera.runState { return "Camera unavailable" }
        if case .failed = app.camera.runState { return "Camera could not start" }
        return "Preparing camera"
    }

    private var cameraIssueMessage: String {
        if let message = app.camera.runState.message { return message }
        if app.camera.authorization == .unknown { return "Starting the capture session and requesting permission…" }
        return "Use a physical iPhone. The iOS Simulator has no camera hardware."
    }
}

// MARK: - iPad control rail

private struct CameraControlRail: View {
    @EnvironmentObject private var app: AppState
    @Binding var showControls: Bool
    @Binding var showLensPicker: Bool

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                PSSectionHeader(
                    "Camera",
                    eyebrow: "Control room",
                    subtitle: "Professional viewfinder controls. Unsupported controls are shown disabled, never simulated."
                )

                PSCard {
                    VStack(alignment: .leading, spacing: 12) {
                        HStack {
                            PSEyebrow(text: "Broadcast")
                            Spacer()
                            PSBadge(text: app.streaming.phase.label.uppercased(), tone: app.streaming.phase == .live ? .success : .neutral, dot: true)
                        }
                        HStack(spacing: 8) {
                            railStat("Viewers", "\(app.streaming.viewerCount)", "/\(app.streaming.viewerLimit)")
                            railStat("Bitrate", PSFormat.bitrate(app.streaming.diagnostics.bitrateKbps), "")
                        }
                        HStack(spacing: 8) {
                            railStat("RTT", "\(app.streaming.diagnostics.rttMs)", "ms")
                            railStat("FPS", String(format: "%.0f", app.streaming.diagnostics.fps), "")
                        }
                        if app.streaming.isBroadcasting {
                            HStack(spacing: 8) {
                                PSButton(title: app.streaming.phase == .paused ? "Resume" : "Pause", kind: .secondary) {
                                    app.streaming.phase == .paused ? app.resumeBroadcast() : app.pauseBroadcast()
                                }
                                PSButton(title: "Connections", kind: .ghost) {
                                    app.selectedTab = .connections
                                }
                            }
                        } else {
                            PSButton(title: "Start broadcast", systemImage: "dot.radiowaves.left.and.right", fullWidth: true) {
                                Task { await app.goLive() }
                            }
                            .disabled(!app.camera.runState.isRunning)
                        }
                    }
                }

                PSCard {
                    VStack(alignment: .leading, spacing: 12) {
                        HStack {
                            PSEyebrow(text: "Lens")
                            Spacer()
                            Text("\(app.camera.capabilities.lenses.count) detected")
                                .font(.system(size: 10))
                                .foregroundStyle(PSTheme.textTertiary)
                        }
                        ForEach(app.camera.capabilities.lenses.filter { $0.facing == app.settings.facing }) { lens in
                            Button {
                                app.selectLens(lens)
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(lens.name)
                                            .font(.system(size: 13, weight: .medium))
                                            .foregroundStyle(PSTheme.textPrimary)
                                        Text("\(lens.typeLabel) · \(String(format: "%.1f", lens.minZoom))–\(String(format: "%.1f", lens.maxZoom))×")
                                            .font(.system(size: 10))
                                            .foregroundStyle(PSTheme.textTertiary)
                                    }
                                    Spacer()
                                    if lens.id == app.camera.capabilities.activeLensID {
                                        Image(systemName: "checkmark.circle.fill")
                                            .foregroundStyle(PSTheme.accent)
                                    }
                                }
                                .padding(.vertical, 3)
                            }
                            .buttonStyle(PSPressableStyle())
                        }
                        Button { showLensPicker = true } label: {
                            Label("Choose lens", systemImage: "camera.rotate")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundStyle(PSTheme.accent)
                        }
                    }
                }

                PSCard {
                    VStack(alignment: .leading, spacing: 14) {
                        PSEyebrow(text: "Exposure & focus")
                        PSSliderRow(
                            title: "Zoom",
                            valueLabel: String(format: "%.1f×", app.camera.zoomFactor),
                            value: Binding(
                                get: { Double(app.camera.zoomFactor) },
                                set: { app.setZoom(CGFloat($0)) }
                            ),
                            range: 1...Double(max(2, app.camera.capabilities.maxZoom))
                        )
                        PSSliderRow(
                            title: "Exposure bias",
                            valueLabel: String(format: "%+.1f EV", app.camera.exposureBias),
                            value: Binding(
                                get: { Double(app.camera.exposureBias) },
                                set: { app.setExposureBias(Float($0)) }
                            ),
                            range: exposureRange
                        )
                        HStack(spacing: 8) {
                            controlChip("Focus lock", active: app.camera.focusLocked, supported: app.camera.capabilities.supportsFocusLock) {
                                app.camera.setFocusLocked(!app.camera.focusLocked)
                            }
                            controlChip("Exposure lock", active: app.camera.exposureLocked, supported: app.camera.capabilities.supportsExposureLock) {
                                app.camera.setExposureLocked(!app.camera.exposureLocked)
                            }
                        }
                        controlChip("White balance lock", active: app.camera.whiteBalanceLocked, supported: app.camera.capabilities.supportsWhiteBalanceLock) {
                            app.camera.setWhiteBalanceLocked(!app.camera.whiteBalanceLocked)
                        }
                    }
                }

                PSCard {
                    VStack(alignment: .leading, spacing: 12) {
                        PSEyebrow(text: "Audio")
                        HStack {
                            Image(systemName: app.settings.audioEnabled ? "mic" : "mic.slash")
                                .foregroundStyle(app.settings.audioEnabled ? PSTheme.success : PSTheme.textTertiary)
                            Text(app.settings.audioEnabled ? "Microphone enabled" : "Microphone off")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundStyle(PSTheme.textPrimary)
                            Spacer()
                            Text("\(Int(app.micLevel * 100))%")
                                .font(.psMono(11))
                                .foregroundStyle(PSTheme.textSecondary)
                        }
                        PSLevelMeter(level: app.micLevel, height: 5)
                        Text(app.audioSession.routeName)
                            .font(.system(size: 10))
                            .foregroundStyle(PSTheme.textTertiary)
                    }
                }

                PSCard {
                    VStack(alignment: .leading, spacing: 10) {
                        PSEyebrow(text: "Outputs")
                        outputRow(icon: "dot.radiowaves.left.and.right", title: "Browser / OBS", value: app.streaming.isBroadcasting ? "\(app.streaming.viewerCount) connected" : "Idle")
                        outputRow(icon: "display", title: "Clean HDMI", value: app.externalDisplay.isHosting ? app.externalDisplay.resolution : "No display")
                        outputRow(icon: "network", title: "NDI", value: app.ndi.isRunning ? "Sending" : (app.ndi.isAvailable ? "Ready" : "Unavailable"))
                        PSButton(title: "Camera settings", systemImage: "slider.horizontal.3", kind: .secondary, fullWidth: true) {
                            showControls = true
                        }
                    }
                }
            }
            .padding(16)
        }
        .background(PSTheme.background)
        .overlay(alignment: .leading) {
            Rectangle().fill(PSTheme.stroke).frame(width: 1)
        }
    }

    private var exposureRange: ClosedRange<Double> {
        let caps = app.camera.capabilities
        if caps.minExposureBias < caps.maxExposureBias {
            return Double(caps.minExposureBias)...Double(caps.maxExposureBias)
        }
        return -2...2
    }

    private func railStat(_ label: String, _ value: String, _ suffix: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(label.uppercased())
                .font(.psEyebrow())
                .foregroundStyle(PSTheme.textTertiary)
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                Text(value)
                    .font(.psMono(17, weight: .semibold))
                    .foregroundStyle(PSTheme.textPrimary)
                if !suffix.isEmpty {
                    Text(suffix)
                        .font(.system(size: 10))
                        .foregroundStyle(PSTheme.textTertiary)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(PSTheme.backgroundRaised)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    private func controlChip(_ title: String, active: Bool, supported: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 10, weight: .semibold))
                .foregroundStyle(active ? PSTheme.accent : PSTheme.textSecondary)
                .padding(.horizontal, 9)
                .frame(height: 30)
                .frame(maxWidth: .infinity)
                .background(active ? PSTheme.accentSoft : PSTheme.backgroundRaised)
                .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .stroke(active ? PSTheme.accent.opacity(0.4) : PSTheme.stroke, lineWidth: 1)
                )
                .opacity(supported ? 1 : 0.35)
        }
        .buttonStyle(PSPressableStyle())
        .disabled(!supported)
    }

    private func outputRow(icon: String, title: String, value: String) -> some View {
        HStack(spacing: 9) {
            Image(systemName: icon)
                .font(.system(size: 13))
                .foregroundStyle(PSTheme.textSecondary)
                .frame(width: 20)
            Text(title)
                .font(.system(size: 12))
                .foregroundStyle(PSTheme.textPrimary)
            Spacer()
            Text(value)
                .font(.psMono(10))
                .foregroundStyle(PSTheme.textSecondary)
        }
    }
}

// MARK: - Quick controls

private struct CameraQuickSheet: View {
    @EnvironmentObject private var app: AppState
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    PSCard {
                        VStack(alignment: .leading, spacing: 12) {
                            PSEyebrow(text: "Color")
                            PSFieldLabel(text: "Capture color space", hint: app.camera.capabilities.supportedColorSpaces.joined(separator: ", "))
                            PSSegmented(
                                options: [
                                    (value: HDRMode.standard, label: "Standard"),
                                    (value: HDRMode.hlg, label: "HLG HDR"),
                                ],
                                selection: app.binding(\.hdrMode),
                                disabledValues: app.camera.capabilities.supportsAnyHDR ? [] : [.hlg]
                            )
                            Text("HLG is exposed only when the active lens/format reports HDR support. The WebRTC path converts to 8-bit; the clean HDMI preview shows the device's HDR handling.")
                                .font(.system(size: 10))
                                .foregroundStyle(PSTheme.textTertiary)
                            PSBanner(
                                title: "Native Log is unavailable",
                                message: "AVFoundation does not expose a native Log transfer function through this 8-bit capture pipeline. CamLink never labels a desaturated preview as LOG.",
                                tone: .warning,
                                icon: "exclamationmark.triangle"
                            )
                        }
                    }

                    PSCard {
                        VStack(alignment: .leading, spacing: 12) {
                            PSEyebrow(text: "Monitoring LUT")
                            PSSegmented(
                                options: MonitorLUT.allCases.map { (value: $0, label: $0 == .off ? "Off" : $0.label) },
                                selection: app.binding(\.monitorLUT)
                            )
                            Text("The monitoring LUT affects this preview only. It is never baked into WebRTC, photos, NDI or clean HDMI.")
                                .font(.system(size: 10))
                                .foregroundStyle(PSTheme.textTertiary)
                        }
                    }

                    PSCard {
                        VStack(alignment: .leading, spacing: 12) {
                            PSEyebrow(text: "Focus & exposure")
                            Text("Tap the viewfinder to focus and meter at that point, or pinch to zoom.")
                                .font(.system(size: 11))
                                .foregroundStyle(PSTheme.textSecondary)
                            PSToggleRow(
                                title: "Focus lock",
                                detail: "Locks the current focus position.",
                                isOn: Binding(
                                    get: { app.camera.focusLocked },
                                    set: { app.camera.setFocusLocked($0) }
                                ),
                                isDisabled: !app.camera.capabilities.supportsFocusLock
                            )
                            PSToggleRow(
                                title: "Exposure lock",
                                detail: "Locks shutter and ISO.",
                                isOn: Binding(
                                    get: { app.camera.exposureLocked },
                                    set: { app.camera.setExposureLocked($0) }
                                ),
                                isDisabled: !app.camera.capabilities.supportsExposureLock
                            )
                            PSToggleRow(
                                title: "White balance lock",
                                detail: "Locks the current white balance.",
                                isOn: Binding(
                                    get: { app.camera.whiteBalanceLocked },
                                    set: { app.camera.setWhiteBalanceLocked($0) }
                                ),
                                isDisabled: !app.camera.capabilities.supportsWhiteBalanceLock
                            )
                            PSSliderRow(
                                title: "Exposure bias",
                                valueLabel: String(format: "%+.1f EV", app.camera.exposureBias),
                                value: Binding(
                                    get: { Double(app.camera.exposureBias) },
                                    set: { app.setExposureBias(Float($0)) }
                                ),
                                range: exposureRange
                            )
                        }
                    }

                    PSCard {
                        VStack(alignment: .leading, spacing: 12) {
                            PSEyebrow(text: "Composition")
                            PSSegmented(
                                options: GridMode.allCases.map { (value: $0, label: $0.label) },
                                selection: app.binding(\.grid)
                            )
                            PSToggleRow(title: "Safe-area guides", detail: "Action-safe and title-safe borders.", isOn: app.binding(\.safeArea))
                            PSToggleRow(title: "Horizontal level", detail: "Uses the device motion sensor.", isOn: app.binding(\.level), isDisabled: !app.motion.isAvailable)
                            PSToggleRow(title: "Mirror front preview", detail: "Preview only; outgoing video is never mirrored.", isOn: app.binding(\.mirrorFrontPreview))
                        }
                    }

                    PSCard {
                        VStack(alignment: .leading, spacing: 12) {
                            PSEyebrow(text: "Audio & photo")
                            PSToggleRow(
                                title: "Microphone",
                                detail: "WebRTC owns the mic while broadcasting. The AVCapture meter handles standby.",
                                isOn: app.binding(\.audioEnabled)
                            )
                            PSToggleRow(
                                title: "Voice processing",
                                detail: "Uses AVAudioSession voice-chat mode (echo cancellation / processing) when available.",
                                isOn: app.binding(\.voiceProcessing)
                            )
                            PSToggleRow(
                                title: "Save captures to Photos",
                                detail: "Photos permission is requested on the first capture.",
                                isOn: app.binding(\.saveToPhotos)
                            )
                            PSInfoRow(label: "Highest photo resolution", value: "\(app.camera.capabilities.maxPhotoWidth)×\(app.camera.capabilities.maxPhotoHeight)")
                            PSInfoRow(label: "Stream impact of stills", value: "None (photo output is independent)")
                        }
                    }

                    PSBanner(
                        title: "Torch",
                        message: app.camera.capabilities.supportsTorch ? "\(Int(app.camera.torchLevel * 100))% available" : "This lens does not expose a torch.",
                        tone: app.camera.capabilities.supportsTorch ? .accent : .neutral,
                        icon: "bolt"
                    )
                    if app.camera.capabilities.supportsTorch {
                        PSButton(title: app.camera.isTorchOn ? "Turn torch off" : "Turn torch on", systemImage: "bolt.fill", kind: .secondary) {
                            app.toggleTorch()
                        }
                    }
                }
                .padding(16)
            }
            .background(PSTheme.background.ignoresSafeArea())
            .navigationTitle("Camera controls")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                        .foregroundStyle(PSTheme.accent)
                }
            }
        }
        .preferredColorScheme(.dark)
    }

    private var exposureRange: ClosedRange<Double> {
        let caps = app.camera.capabilities
        if caps.minExposureBias < caps.maxExposureBias {
            return Double(caps.minExposureBias)...Double(caps.maxExposureBias)
        }
        return -2...2
    }
}

// MARK: - Lens picker

private struct LensPickerSheet: View {
    @EnvironmentObject private var app: AppState
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                ForEach([CameraFacing.back, .front], id: \.rawValue) { facing in
                    let lenses = app.camera.capabilities.lenses.filter { $0.facing == facing }
                    if !lenses.isEmpty {
                        Section {
                            ForEach(lenses) { lens in
                                Button {
                                    app.selectLens(lens)
                                    dismiss()
                                } label: {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(lens.name)
                                                .foregroundStyle(PSTheme.textPrimary)
                                            Text("\(lens.typeLabel) · \(lens.hasTorch ? "torch" : "no torch") · \(String(format: "%.1f", lens.minZoom))–\(String(format: "%.1f", lens.maxZoom))×")
                                                .font(.system(size: 11))
                                                .foregroundStyle(PSTheme.textTertiary)
                                        }
                                        Spacer()
                                        if lens.id == app.camera.capabilities.activeLensID {
                                            Image(systemName: "checkmark.circle.fill")
                                                .foregroundStyle(PSTheme.accent)
                                        }
                                    }
                                }
                            }
                        } header: {
                            Text(facing == .back ? "Rear cameras" : "Front cameras")
                        }
                    }
                }
                if app.camera.capabilities.lenses.isEmpty {
                    Section {
                        Text("No camera lenses are available. Use a physical iPhone.")
                            .foregroundStyle(PSTheme.textSecondary)
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(PSTheme.background)
            .navigationTitle("Camera lens")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}
