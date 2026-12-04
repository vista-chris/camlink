import SwiftUI
import UIKit

struct ConnectionsScreen: View {
    @EnvironmentObject private var app: AppState
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    @State private var showQR = false
    @State private var showRotateConfirm = false
    @State private var showEndConfirm = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                PSPageHeader(
                    eyebrow: "Distribution",
                    title: "Connections",
                    subtitle: "Create a viewer link, hand it to OBS or a browser, and monitor the WebRTC path. CamLink never hides a failed connection."
                ) {
                    if app.streaming.isBroadcasting {
                        PSBadge(text: app.streaming.phase.label.uppercased(), tone: app.streaming.phase == .live ? .success : .warning, dot: true)
                    }
                }

                if let error = app.streaming.errorMessage {
                    PSBanner(
                        title: "Broadcast needs attention",
                        message: error,
                        tone: .danger,
                        icon: "exclamationmark.octagon"
                    )
                }
                if let info = app.streaming.infoMessage {
                    PSBanner(title: "Broadcast notice", message: info, tone: .accent, icon: "info.circle")
                }
                if app.streaming.isBroadcasting && !app.streaming.signalingConnected {
                    PSBanner(
                        title: "Signaling disconnected",
                        message: "Video already negotiated may keep flowing. New viewers cannot join until signaling reconnects.",
                        tone: .warning,
                        icon: "antenna.radiowaves.left.and.right.slash"
                    )
                }

                if app.streaming.isBroadcasting || app.streaming.isStarting {
                    liveSection
                } else {
                    setupSection
                }

                outputsSection
                serverSection
            }
            .frame(maxWidth: 1120, alignment: .leading)
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .center)
        }
        .background(PSTheme.background)
        .confirmationDialog("Rotate the viewer link?", isPresented: $showRotateConfirm, titleVisibility: .visible) {
            Button("Rotate link", role: .destructive) {
                Task { await app.rotateLink() }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Every connected viewer is disconnected. The old link becomes invalid immediately.")
        }
        .confirmationDialog("End this broadcast?", isPresented: $showEndConfirm, titleVisibility: .visible) {
            Button("End broadcast", role: .destructive) {
                Task { await app.endBroadcast() }
            }
            Button("Keep broadcasting", role: .cancel) {}
        } message: {
            Text("The session is revoked on the server and the viewer link stops working.")
        }
        .sheet(isPresented: $showQR) {
            QRSheet()
                .environmentObject(app)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
    }

    // MARK: - Setup

    private var setupSection: some View {
        VStack(alignment: .leading, spacing: 16) {
            if let restored = app.streaming.restoredSession {
                PSCard(fill: PSTheme.surfaceRaised) {
                    VStack(alignment: .leading, spacing: 12) {
                        HStack {
                            PSEyebrow(text: "Recoverable session", color: PSTheme.warning)
                            Spacer()
                            PSBadge(text: "Expires in \(PSFormat.timeRemaining(restored.expiresAt))", tone: .warning, icon: "clock")
                        }
                        Text(restored.session.displayName)
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(PSTheme.textPrimary)
                        Text("CamLink kept the broadcaster key in the keychain. Rejoin to recreate a peer connection for every currently connected viewer.")
                            .font(.system(size: 12))
                            .foregroundStyle(PSTheme.textSecondary)
                        HStack(spacing: 8) {
                            PSButton(title: "Resume broadcast", systemImage: "arrow.clockwise", kind: .primary) {
                                Task { await app.resumeStoredBroadcast() }
                            }
                            PSButton(title: "Discard", kind: .ghost) {
                                app.discardRestoredBroadcast()
                            }
                        }
                    }
                }
            }

            if horizontalSizeClass == .regular {
                HStack(alignment: .top, spacing: 16) {
                    createCard
                    healthCard
                }
            } else {
                createCard
                healthCard
            }
        }
    }

    private var createCard: some View {
        PSCard {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    PSEyebrow(text: "New broadcast")
                    Spacer()
                    PSBadge(text: "WebRTC / OBS", tone: .accent, icon: "dot.radiowaves.left.and.right")
                }
                Text("Create a viewer session")
                    .font(.system(size: 20, weight: .bold))
                    .foregroundStyle(PSTheme.textPrimary)
                Text("The server returns a broadcaster key, a viewer URL and TURN/STUN servers. The viewer URL carries a secret token — treat it like a password.")
                    .font(.system(size: 12))
                    .foregroundStyle(PSTheme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)

                PSFieldLabel(text: "Display name")
                PSTextField(placeholder: "CamLink Camera", text: app.binding(\.displayName))

                PSFieldLabel(text: "Visibility")
                PSSegmented(
                    options: SessionVisibility.allCases.map { (value: $0, label: $0.label) },
                    selection: app.binding(\.visibility)
                )
                if app.settings.visibility == .privateStream {
                    PSFieldLabel(text: "Password", hint: "At least 6 characters")
                    PSTextField(placeholder: "Stream password", text: app.binding(\.password), isSecure: true)
                }

                HStack(alignment: .top, spacing: 16) {
                    VStack(alignment: .leading, spacing: 8) {
                        PSFieldLabel(text: "Viewer limit")
                        PSSegmented(
                            options: [1, 2, 4, 6, 8].map { (value: $0, label: "\($0)") },
                            selection: app.binding(\.maxViewers)
                        )
                    }
                    VStack(alignment: .leading, spacing: 8) {
                        PSFieldLabel(text: "Session length")
                        HStack {
                            Text("8 hours")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundStyle(PSTheme.textPrimary)
                            Spacer()
                            Text("server max")
                                .font(.system(size: 10))
                                .foregroundStyle(PSTheme.textTertiary)
                        }
                        .padding(.horizontal, 12)
                        .frame(height: 34)
                        .background(PSTheme.backgroundRaised)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                }

                if app.isUsingLoopbackServer {
                    PSBanner(
                        title: "Loopback server URL",
                        message: "127.0.0.1 only works in the Simulator or on the same device. On a physical iPhone, enter your Mac's LAN IP or an HTTPS host.",
                        tone: .warning,
                        icon: "wifi.exclamationmark"
                    )
                }

                HStack(spacing: 10) {
                    PSButton(
                        title: app.streaming.isStarting ? "Starting…" : "Create session & go live",
                        systemImage: "dot.radiowaves.left.and.right",
                        kind: .primary,
                        isLoading: app.streaming.isStarting,
                        fullWidth: true
                    ) {
                        Task { await app.goLive() }
                    }
                    .disabled(!app.camera.runState.isRunning || app.streaming.isStarting)
                    Button {
                        app.selectedTab = .settings
                    } label: {
                        Image(systemName: "slider.horizontal.3")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(PSTheme.textSecondary)
                            .frame(width: 44, height: 44)
                            .background(PSTheme.surfaceHighlight)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                }
                if !app.camera.runState.isRunning {
                    Text("Camera is not ready. Wait for the viewfinder or grant camera access.")
                        .font(.system(size: 10))
                        .foregroundStyle(PSTheme.warning)
                }
            }
        }
    }

    private var healthCard: some View {
        PSCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    PSEyebrow(text: "Server")
                    Spacer()
                    healthBadge
                }
                PSFieldLabel(text: "Server URL", hint: "http(s) origin")
                PSTextField(
                    placeholder: "https://stream.example.com",
                    text: app.binding(\.serverURL),
                    keyboard: .URL
                )
                Text("The WebSocket is derived as /ws on the same origin. REST calls use /api on this base.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)
                PSButton(
                    title: "Test connection",
                    systemImage: "antenna.radiowaves.left.and.right",
                    kind: .secondary,
                    isLoading: app.isCheckingHealth,
                    fullWidth: true
                ) {
                    Task { await app.refreshHealth() }
                }
                Divider().overlay(PSTheme.stroke)
                if let health = app.health {
                    PSInfoRow(label: "Status", value: health.status.uppercased(), valueColor: PSTheme.success)
                    PSInfoRow(label: "Server version", value: health.version)
                    PSInfoRow(label: "Protocol", value: "v\(health.protocolVersion)")
                    PSInfoRow(label: "Active sessions", value: "\(health.activeSessions)")
                    PSInfoRow(
                        label: "TURN relay",
                        value: health.turnConfigured ? "Configured" : "STUN only",
                        valueColor: health.turnConfigured ? PSTheme.success : PSTheme.warning
                    )
                } else if case .failed(let message) = app.healthState {
                    Text(message)
                        .font(.system(size: 11))
                        .foregroundStyle(PSTheme.danger)
                } else {
                    Text("Run the CamLink server and test again. For restrictive networks, configure TURN in the server environment.")
                        .font(.system(size: 11))
                        .foregroundStyle(PSTheme.textTertiary)
                }
                HStack(spacing: 6) {
                    Image(systemName: "lock.shield")
                    Text("Broadcaster key stays in the keychain")
                }
                .font(.system(size: 10))
                .foregroundStyle(PSTheme.textTertiary)
            }
        }
    }

    // MARK: - Live

    private var liveSection: some View {
        VStack(alignment: .leading, spacing: 16) {
            if horizontalSizeClass == .regular {
                HStack(alignment: .top, spacing: 16) {
                    liveMain
                    liveSidebar
                        .frame(width: 330)
                }
            } else {
                liveMain
                liveSidebar
            }
        }
    }

    private var liveMain: some View {
        VStack(alignment: .leading, spacing: 16) {
            PSCard(fill: PSTheme.surfaceRaised) {
                VStack(alignment: .leading, spacing: 14) {
                    HStack {
                        HStack(spacing: 9) {
                            ZStack {
                                Circle().fill(PSTheme.success.opacity(0.14)).frame(width: 38, height: 38)
                                Image(systemName: "dot.radiowaves.left.and.right")
                                    .foregroundStyle(PSTheme.success)
                            }
                            VStack(alignment: .leading, spacing: 2) {
                                Text(app.streaming.phase == .paused ? "Camera paused" : "Camera is live")
                                    .font(.system(size: 18, weight: .semibold))
                                    .foregroundStyle(PSTheme.textPrimary)
                                Text("\(app.streaming.viewerCount) connected receiver\(app.streaming.viewerCount == 1 ? "" : "s")")
                                    .font(.system(size: 11))
                                    .foregroundStyle(PSTheme.textSecondary)
                            }
                        }
                        Spacer()
                        PSBadge(text: app.streaming.phase.label.uppercased(), tone: app.streaming.phase == .live ? .success : .warning, dot: true)
                    }

                    if let url = app.viewerURLString {
                        HStack(spacing: 8) {
                            Text(url)
                                .font(.psMono(10))
                                .foregroundStyle(PSTheme.textSecondary)
                                .lineLimit(2)
                                .truncationMode(.middle)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            Button {
                                app.copyViewerLink()
                            } label: {
                                Image(systemName: "doc.on.doc")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundStyle(PSTheme.textPrimary)
                                    .frame(width: 34, height: 34)
                                    .background(PSTheme.backgroundRaised)
                                    .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                            }
                        }
                        .padding(10)
                        .background(PSTheme.backgroundRaised)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(PSTheme.stroke, lineWidth: 1))

                        HStack(spacing: 8) {
                            PSButton(title: "Copy link", systemImage: "doc.on.doc", kind: .secondary) {
                                app.copyViewerLink()
                            }
                            if let url = URL(string: url) {
                                ShareLink(item: url) {
                                    Label("Share", systemImage: "square.and.arrow.up")
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundStyle(PSTheme.textPrimary)
                                        .padding(.horizontal, 14)
                                        .frame(height: 44)
                                        .background(PSTheme.surfaceHighlight)
                                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                }
                                PSButton(title: "Open receiver", systemImage: "safari", kind: .ghost) {
                                    UIApplication.shared.open(url)
                                }
                            }
                        }
                    }

                    HStack(spacing: 8) {
                        PSBadge(text: app.streaming.active?.session.visibility == .privateStream ? "Password protected" : "Public link", tone: .neutral, icon: app.streaming.active?.session.hasPassword == true ? "lock" : "globe")
                        PSBadge(text: "Expires in \(PSFormat.timeRemaining(app.streaming.sessionExpiresAt))", tone: .warning, icon: "clock")
                        Spacer()
                        Button { showQR = true } label: {
                            Label("QR", systemImage: "qrcode")
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(PSTheme.accent)
                        }
                    }
                }
            }

            statsGrid
            obsCard
            diagnosticsCard
            viewersCard
        }
    }

    private var statsGrid: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 135), spacing: 8)], spacing: 8) {
            PSStatTile(label: "Viewers", value: "\(app.streaming.viewerCount)", detail: "limit \(app.streaming.viewerLimit)")
            PSStatTile(label: "Duration", value: durationString)
            PSStatTile(label: "Upload", value: PSFormat.bitrate(app.streaming.diagnostics.bitrateKbps))
            PSStatTile(label: "Round trip", value: "\(app.streaming.diagnostics.rttMs)", unit: "ms")
            PSStatTile(label: "Encoding FPS", value: String(format: "%.0f", app.streaming.diagnostics.fps))
            PSStatTile(label: "Dropped", value: "\(app.streaming.diagnostics.droppedFrames)")
            PSStatTile(label: "Codec", value: app.streaming.diagnostics.codec)
            PSStatTile(label: "Quality", value: app.streaming.diagnostics.quality.label, valueColor: qualityColor)
        }
    }

    private var obsCard: some View {
        PSCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    PSEyebrow(text: "OBS Browser Source")
                    Spacer()
                    PSBadge(text: "Recommended", tone: .accent)
                }
                step(1, "In OBS, add a **Browser** source.")
                step(2, "Paste the copied viewer URL. For a 16:9 canvas use 1920 × 1080.")
                step(3, "Enable **Shutdown source when not visible** if you want OBS to reconnect cleanly.")
                step(4, "Use the receiver settings gear for aspect ratio, fit and transparent background.")
                HStack {
                    Text("The viewer URL carries a secret token — rotating it invalidates every old link.")
                        .font(.system(size: 10))
                        .foregroundStyle(PSTheme.textTertiary)
                    Spacer()
                    PSBadge(text: app.streaming.signalingConnected ? "signaling ok" : "signaling down", tone: app.streaming.signalingConnected ? .success : .danger, dot: true)
                }
            }
        }
    }

    private var diagnosticsCard: some View {
        PSCard {
            VStack(alignment: .leading, spacing: 10) {
                PSEyebrow(text: "Connection diagnostics")
                diagnosticRow("Signaling", value: app.streaming.signalingState.label, tone: app.streaming.signalingConnected ? .success : (app.streaming.phase == .reconnecting ? .warning : .danger))
                diagnosticRow("WebRTC path", value: app.streaming.viewerCount > 0 ? "\(app.streaming.viewerCount) peer connection(s)" : "Waiting for receiver", tone: app.streaming.viewerCount > 0 ? .success : .warning)
                diagnosticRow("Signaling RTT", value: "\(app.streaming.signalingRTTms) ms", tone: .neutral)
                diagnosticRow("Quality limitation", value: app.streaming.diagnostics.limitation, tone: app.streaming.diagnostics.limitation == "none" ? .success : .warning)
                diagnosticRow("Audio", value: !app.streaming.isAudioActive ? "Unavailable" : (app.streaming.isMuted ? "Muted" : "On"), tone: app.streaming.isMuted || !app.streaming.isAudioActive ? .warning : .success)
                diagnosticRow("Network", value: app.network.interfaceLabel, tone: .neutral)
                diagnosticRow("Thermal", value: app.device.thermalLabel, tone: app.device.thermalState == .nominal ? .success : .warning)
            }
        }
    }

    private var viewersCard: some View {
        PSCard {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    PSEyebrow(text: "Viewers")
                    Spacer()
                    Text("\(app.streaming.viewers.count) tracked")
                        .font(.system(size: 10))
                        .foregroundStyle(PSTheme.textTertiary)
                }
                if app.streaming.viewers.isEmpty {
                    Text(app.streaming.viewerCount == 0 ? "No viewers connected. Share the link or scan the QR code from OBS." : "Viewers are connecting…")
                        .font(.system(size: 12))
                        .foregroundStyle(PSTheme.textSecondary)
                        .padding(.vertical, 4)
                } else {
                    ForEach(app.streaming.viewers) { viewer in
                        HStack(spacing: 9) {
                            PSStatusDot(color: viewer.isConnected ? PSTheme.success : PSTheme.warning)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(viewer.displayName)
                                    .font(.system(size: 12, weight: .medium))
                                    .foregroundStyle(PSTheme.textPrimary)
                                Text("\(viewer.connectionState) · \(viewer.iceState) · \(PSFormat.bitrate(viewer.bitrateKbps))")
                                    .font(.system(size: 10))
                                    .foregroundStyle(PSTheme.textTertiary)
                            }
                            Spacer()
                            Text("\(viewer.rttMs) ms")
                                .font(.psMono(10))
                                .foregroundStyle(PSTheme.textSecondary)
                        }
                        .padding(.vertical, 3)
                    }
                }
            }
        }
    }

    private var liveSidebar: some View {
        VStack(spacing: 16) {
            PSCard {
                VStack(alignment: .leading, spacing: 12) {
                    PSEyebrow(text: "Session actions")
                    PSButton(title: app.streaming.phase == .paused ? "Resume video" : "Pause video", systemImage: app.streaming.phase == .paused ? "play.fill" : "pause.fill", kind: .secondary, fullWidth: true) {
                        app.streaming.phase == .paused ? app.resumeBroadcast() : app.pauseBroadcast()
                    }
                    PSButton(title: "Rotate viewer link", systemImage: "arrow.triangle.2.circlepath", kind: .secondary, fullWidth: true) {
                        showRotateConfirm = true
                    }
                    PSButton(title: "End broadcast", systemImage: "stop.fill", kind: .danger, fullWidth: true) {
                        showEndConfirm = true
                    }
                    PSButton(title: "Back to viewfinder", systemImage: "camera", kind: .ghost, fullWidth: true) {
                        app.selectedTab = .camera
                    }
                    if app.streaming.phase == .reconnecting {
                        PSButton(title: "Retry signaling now", systemImage: "antenna.radiowaves.left.and.right", kind: .primary, fullWidth: true) {
                            app.streaming.retrySignaling()
                        }
                    }
                }
            }

            PSCard {
                VStack(spacing: 10) {
                    PSQRCodeView(text: app.viewerURLString ?? "Session not ready")
                        .frame(maxWidth: 230)
                    Text("SCAN TO OPEN RECEIVER")
                        .font(.psEyebrow())
                        .tracking(1.4)
                        .foregroundStyle(PSTheme.textTertiary)
                    Text("Any viewer URL contains a secret token. Rotate it if it leaks.")
                        .font(.system(size: 10))
                        .foregroundStyle(PSTheme.textTertiary)
                        .multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
            }
        }
    }

    // MARK: - Outputs

    private var outputsSection: some View {
        PSCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    PSEyebrow(text: "Other outputs")
                    Spacer()
                    Text("Capability-gated")
                        .font(.system(size: 10))
                        .foregroundStyle(PSTheme.textTertiary)
                }
                HStack(alignment: .top, spacing: 14) {
                    outputIcon("network")
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text("NDI")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(PSTheme.textPrimary)
                            PSBadge(
                                text: app.ndi.isRunning ? "Sending" : (app.ndi.isAvailable ? "Available" : "Unavailable"),
                                tone: app.ndi.isRunning ? .success : (app.ndi.isAvailable ? .accent : .neutral)
                            )
                        }
                        Text(app.ndi.isAvailable ? "Official NDI SDK sender. Video only while WebRTC owns the microphone." : app.ndi.unavailableReason)
                            .font(.system(size: 11))
                            .foregroundStyle(PSTheme.textSecondary)
                        if let error = app.ndi.lastError {
                            Text(error).font(.system(size: 10)).foregroundStyle(PSTheme.danger)
                        }
                    }
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { app.settings.ndiEnabled },
                        set: { enabled in
                            if enabled && !app.ndi.isAvailable {
                                app.toast.show("NDI is not compiled into this build. See native/ndi/ios/README.md.", tone: .warning)
                                return
                            }
                            app.patchSettings { $0.ndiEnabled = enabled }
                        }
                    ))
                    .labelsHidden()
                    .tint(PSTheme.accent)
                    .disabled(!app.ndi.isAvailable)
                }
                Divider().overlay(PSTheme.stroke)
                HStack(alignment: .top, spacing: 14) {
                    outputIcon("display")
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text("Clean HDMI / external display")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(PSTheme.textPrimary)
                            PSBadge(
                                text: app.externalDisplay.isHosting ? "Outputting" : (app.externalDisplay.isConnected ? "Connected" : "No display"),
                                tone: app.externalDisplay.isHosting ? .success : .neutral
                            )
                        }
                        Text(app.externalDisplay.isConnected
                             ? "\(app.externalDisplay.resolution) · second UIWindow with a clean preview layer. No overlays or system chrome."
                             : "Connect a USB-C DisplayPort adapter or AirPlay external display. Lightning adapters are limited to lower resolutions and may enforce HDCP.")
                            .font(.system(size: 11))
                            .foregroundStyle(PSTheme.textSecondary)
                        if app.externalDisplay.isConnected {
                            PSToggleRow(
                                title: "Fill external screen",
                                detail: "Off letterboxes the camera aspect. On may crop.",
                                isOn: Binding(
                                    get: { app.settings.hdmiAspectFill },
                                    set: { newValue in app.patchSettings { $0.hdmiAspectFill = newValue } }
                                )
                            )
                        }
                    }
                    Spacer()
                }
            }
        }
    }

    private var serverSection: some View {
        PSCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    PSEyebrow(text: "Signaling")
                    Spacer()
                    PSBadge(text: app.streaming.signalingState.label, tone: app.streaming.signalingConnected ? .success : .neutral, dot: app.streaming.signalingConnected)
                }
                PSInfoRow(label: "Server", value: app.settings.serverURL)
                PSInfoRow(label: "WebSocket role", value: "broadcaster")
                PSInfoRow(label: "Protocol version", value: "1")
                PSInfoRow(label: "Session ID", value: app.streaming.active?.session.id ?? "—")
                Text("The server relays offers, answers and ICE candidates; it never originates offers. CamLink creates one peer connection per viewer.")
                    .font(.system(size: 10))
                    .foregroundStyle(PSTheme.textTertiary)
            }
        }
    }

    private var healthBadge: some View {
        switch app.healthState {
        case .idle:
            return PSBadge(text: "Not checked", tone: .neutral)
        case .loading:
            return PSBadge(text: "Checking", tone: .accent, icon: "arrow.triangle.2.circlepath")
        case .healthy:
            return PSBadge(text: "Online", tone: .success, dot: true)
        case .failed:
            return PSBadge(text: "Unreachable", tone: .danger, dot: true)
        }
    }

    private var durationString: String {
        guard let startedAt = app.streaming.startedAt else { return "—" }
        return PSFormat.duration(Int(Date().timeIntervalSince(startedAt)))
    }

    private var qualityColor: Color {
        switch app.streaming.diagnostics.quality {
        case .excellent, .good: return PSTheme.success
        case .fair: return PSTheme.warning
        case .poor: return PSTheme.danger
        case .unknown: return PSTheme.textPrimary
        }
    }

    private func step(_ number: Int, _ markdown: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Text("\(number)")
                .font(.psMono(10, weight: .semibold))
                .foregroundStyle(PSTheme.textSecondary)
                .frame(width: 20, height: 20)
                .background(PSTheme.surfaceHighlight)
                .clipShape(Circle())
            Text(markdown)
                .font(.system(size: 12))
                .foregroundStyle(PSTheme.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func diagnosticRow(_ label: String, value: String, tone: PSBadgeTone) -> some View {
        HStack {
            Text(label)
                .font(.system(size: 12))
                .foregroundStyle(PSTheme.textSecondary)
            Spacer()
            PSBadge(text: value, tone: tone)
        }
    }

    private func outputIcon(_ name: String) -> some View {
        Image(systemName: name)
            .font(.system(size: 16, weight: .medium))
            .foregroundStyle(PSTheme.textSecondary)
            .frame(width: 34, height: 34)
            .background(PSTheme.surfaceHighlight)
            .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
    }
}

private struct QRSheet: View {
    @EnvironmentObject private var app: AppState
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                if let url = app.viewerURLString {
                    PSQRCodeView(text: url)
                        .frame(maxWidth: 300)
                    Text(url)
                        .font(.psMono(10))
                        .foregroundStyle(PSTheme.textSecondary)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal)
                    PSButton(title: "Copy viewer link", systemImage: "doc.on.doc", fullWidth: true) {
                        app.copyViewerLink()
                    }
                    if let parsed = URL(string: url) {
                        ShareLink(item: parsed) {
                            Label("Share link", systemImage: "square.and.arrow.up")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(PSTheme.textPrimary)
                                .frame(maxWidth: .infinity)
                                .frame(height: 44)
                                .background(PSTheme.surfaceHighlight)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                    }
                } else {
                    PSEmptyState(
                        icon: "qrcode",
                        title: "No viewer link yet",
                        message: "Start a broadcast to generate a session URL and QR code."
                    )
                }
                Spacer()
            }
            .padding(20)
            .background(PSTheme.background.ignoresSafeArea())
            .navigationTitle("Viewer QR")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}
