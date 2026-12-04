import Foundation
import Combine
import UIKit

/// Broadcast state machine: REST session creation, WebSocket signaling, one
/// RTCPeerConnection per viewer, reconnection, diagnostics and session expiry.
@MainActor
final class StreamingEngine: ObservableObject {
    @Published private(set) var phase: StreamPhase = .idle
    @Published private(set) var active: ActiveBroadcast?
    @Published private(set) var restoredSession: ActiveBroadcast?
    @Published private(set) var viewerCount: Int = 0
    @Published private(set) var viewers: [ViewerTelemetry] = []
    @Published private(set) var diagnostics: StreamDiagnostics = .empty
    @Published private(set) var signalingState: SignalingConnectionState = .offline
    @Published private(set) var errorMessage: String?
    @Published private(set) var infoMessage: String?
    @Published private(set) var isMuted: Bool = false
    @Published private(set) var isPaused: Bool = false
    @Published private(set) var isAudioActive: Bool = false
    @Published private(set) var audioLevel: Float = 0
    @Published private(set) var startedAt: Date?
    @Published private(set) var sessionExpiresAt: Date?
    @Published private(set) var signalingRTTms: Int = 0
    @Published private(set) var targetBitrateKbps: Int = 6000
    @Published private(set) var isRestoring: Bool = false

    private let camera: CameraEngine
    private let audioSession: AudioSessionManager
    private let networkMonitor: NetworkMonitor
    private let deviceMonitor: DeviceMonitor
    private let repository = SessionRepository()
    private let streamer = WebRTCStreamer()
    private let signaling = SignalingClient()

    private var settings: AppSettings = .factoryDefaults
    private var api: APIClient?
    private var statsTimer: Timer?
    private var expiryTimer: Timer?
    private var readyTimeout: DispatchWorkItem?
    private var reconnectWorkItem: DispatchWorkItem?
    private var reconnectAttempts = 0
    private var manualStop = false
    private var readyReceived = false
    private var lastStateSentAt = Date.distantPast
    private var thermalReduced = false
    private var sessionEnded = false

    init(camera: CameraEngine, audioSession: AudioSessionManager, networkMonitor: NetworkMonitor, deviceMonitor: DeviceMonitor) {
        self.camera = camera
        self.audioSession = audioSession
        self.networkMonitor = networkMonitor
        self.deviceMonitor = deviceMonitor

        signaling.delegate = self
        streamer.onLocalSignal = { [weak self] viewerId, data in
            Task { @MainActor in
                self?.signaling.send(SignalMessage(target: viewerId, data: data))
            }
        }
        streamer.onPeerStateChange = { [weak self] in
            Task { @MainActor in
                self?.peerStateDidChange()
            }
        }
        streamer.onEngineError = { [weak self] message in
            Task { @MainActor in
                self?.errorMessage = message
            }
        }

        // The capturer is thread-safe and accepts frames directly on the camera
        // video queue. Capture the streamer locally; no main-actor hop per frame.
        let streamer = self.streamer
        _ = camera.addVideoFrameConsumer { frame in
            streamer.capture(frame)
        }

        restoredSession = repository.load()
    }

    // MARK: - State helpers

    var isBroadcasting: Bool {
        phase == .live || phase == .paused || phase == .reconnecting
    }

    var isStarting: Bool {
        phase == .starting || phase == .connecting
    }

    var viewerLimit: Int {
        active?.session.maxViewers ?? settings.maxViewers
    }

    var signalingConnected: Bool {
        signalingState.isConnected
    }

    func apply(settings: AppSettings) {
        let previous = self.settings
        self.settings = settings.sanitized
        targetBitrateKbps = settings.bitrateKbps
        diagnostics.targetBitrateKbps = settings.bitrateKbps
        if isBroadcasting {
            streamer.setBitrate(kbps: settings.bitrateKbps)
            streamer.updateOutputFormat(
                width: settings.resolutionID.width,
                height: settings.resolutionID.height,
                fps: settings.fps
            )
            if previous.audioEnabled != settings.audioEnabled {
                infoMessage = "Audio changes take effect on the next broadcast."
            }
        }
    }

    // MARK: - Start / resume

    func start(settings: AppSettings) async {
        guard !phase.isActive else { return }
        let clean = settings.sanitized
        self.settings = clean
        errorMessage = nil
        infoMessage = nil
        sessionEnded = false
        manualStop = false
        reconnectAttempts = 0
        thermalReduced = false
        isPaused = false
        isMuted = false
        viewerCount = 0
        viewers = []
        diagnostics = .empty

        guard camera.runState.isRunning else {
            errorMessage = "The camera is not ready yet. Wait for the viewfinder, then try again."
            phase = .idle
            return
        }
        guard ServerEndpoint.normalizedBaseURL(from: clean.serverURL) != nil else {
            errorMessage = CamLinkError.invalidServerURL.errorDescription
            phase = .idle
            return
        }

        phase = .starting
        let audioAllowed = clean.audioEnabled ? await camera.ensureMicrophoneAccess() : false
        if clean.audioEnabled && !audioAllowed {
            infoMessage = "Microphone access is off. Broadcasting video without audio."
        }

        do {
            let session = try await createSession(clean)
            guard !manualStop else { return }
            active = session
            targetBitrateKbps = clean.bitrateKbps
            diagnostics.targetBitrateKbps = clean.bitrateKbps
            sessionExpiresAt = session.expiresAt
            restoredSession = nil
            do {
                try repository.save(session)
            } catch {
                infoMessage = "This broadcast cannot be restored after relaunch: \(error.localizedDescription)"
            }

            if audioAllowed {
                camera.suspendAudioCaptureForWebRTC()
                // Give AVCapture time to relinquish the microphone before the
                // WebRTC audio device module activates it.
                try? await Task.sleep(nanoseconds: 180_000_000)
                audioSession.activate(voiceProcessing: clean.voiceProcessing)
            }
            isAudioActive = audioAllowed
            streamer.prepare(
                iceServers: session.iceServers,
                bitrateKbps: clean.bitrateKbps,
                includeAudio: audioAllowed,
                paused: false,
                muted: false
            )
            streamer.updateOutputFormat(
                width: clean.resolutionID.width,
                height: clean.resolutionID.height,
                fps: clean.fps
            )
            phase = .connecting
            startedAt = Date()
            connectSignaling(session)
            startTimers()
            scheduleReadyTimeout()
        } catch {
            if (error as? CamLinkError) == .cancelled { return }
            errorMessage = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
            phase = .idle
            stopTimers()
        }
    }

    private func createSession(_ settings: AppSettings) async throws -> ActiveBroadcast {
        guard let base = ServerEndpoint.normalizedBaseURL(from: settings.serverURL) else {
            throw CamLinkError.invalidServerURL
        }
        let client = APIClient(baseURL: base)
        api = client
        let response = try await client.createSession(settings.createRequest)
        return ActiveBroadcast(response: response, serverURL: base)
    }

    func resumeStoredSession(settings: AppSettings) async {
        guard !phase.isActive else { return }
        guard let stored = restoredSession ?? repository.load() else {
            restoredSession = nil
            errorMessage = "No previous broadcast is available to resume."
            return
        }
        guard !stored.isExpired else {
            repository.clear()
            restoredSession = nil
            errorMessage = CamLinkError.sessionExpired.errorDescription
            return
        }
        guard camera.runState.isRunning else {
            errorMessage = "The camera is not ready yet. Wait for the viewfinder, then try again."
            return
        }
        guard let base = ServerEndpoint.normalizedBaseURL(from: stored.serverURL) else {
            errorMessage = CamLinkError.invalidServerURL.errorDescription
            return
        }

        isRestoring = true
        errorMessage = nil
        self.settings = settings.sanitized
        let client = APIClient(baseURL: base)
        api = client
        do {
            let status = try await client.sessionStatus(id: stored.session.id, broadcasterKey: stored.broadcasterKey)
            guard status.sessionState != "expired", status.sessionState != "revoked" else {
                repository.clear()
                restoredSession = nil
                errorMessage = "The previous session is no longer active."
                isRestoring = false
                return
            }
            var restored = stored
            restored.session = status.session
            restored.serverURL = base.absoluteString
            active = restored
            restoredSession = nil
            sessionExpiresAt = restored.expiresAt
            targetBitrateKbps = settings.bitrateKbps
            diagnostics.targetBitrateKbps = settings.bitrateKbps
            isPaused = false
            isMuted = false
            manualStop = false
            reconnectAttempts = 0
            phase = .connecting
            startedAt = Date()

            let audioAllowed = settings.audioEnabled ? await camera.ensureMicrophoneAccess() : false
            if audioAllowed {
                camera.suspendAudioCaptureForWebRTC()
                try? await Task.sleep(nanoseconds: 180_000_000)
                audioSession.activate(voiceProcessing: settings.voiceProcessing)
            }
            isAudioActive = audioAllowed
            streamer.prepare(
                iceServers: restored.iceServers,
                bitrateKbps: settings.bitrateKbps,
                includeAudio: audioAllowed,
                paused: false,
                muted: false
            )
            streamer.updateOutputFormat(
                width: settings.resolutionID.width,
                height: settings.resolutionID.height,
                fps: settings.fps
            )
            try? repository.save(restored)
            connectSignaling(restored)
            startTimers()
            scheduleReadyTimeout()
        } catch {
            errorMessage = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
            isRestoring = false
        }
        isRestoring = false
    }

    func discardRestoredSession() {
        repository.clear()
        restoredSession = nil
    }

    // MARK: - Signaling connection

    private func connectSignaling(_ session: ActiveBroadcast) {
        guard let base = ServerEndpoint.normalizedBaseURL(from: session.serverURL),
              let url = ServerEndpoint.webSocketURL(base: base) else {
            errorMessage = CamLinkError.invalidServerURL.errorDescription
            return
        }
        readyReceived = false
        signalingState = .connecting
        signaling.connect(to: url, credential: session.broadcasterKey, displayName: session.session.displayName)
    }

    private func scheduleReadyTimeout() {
        readyTimeout?.cancel()
        let item = DispatchWorkItem { [weak self] in
            Task { @MainActor in
                guard let self, !self.readyReceived, self.phase == .connecting else { return }
                self.errorMessage = "The signaling server did not acknowledge the broadcaster. Check the server URL and try again."
                self.signalingState = .failed("Ready timeout")
                self.signaling.disconnect(notify: false)
                self.phase = .reconnecting
                self.scheduleReconnect()
            }
        }
        readyTimeout = item
        DispatchQueue.main.asyncAfter(deadline: .now() + 18, execute: item)
    }

    private func scheduleReconnect() {
        guard !manualStop, !sessionEnded, active != nil else { return }
        guard settings.autoReconnect else {
            errorMessage = "Signaling disconnected. Reconnect to continue broadcasting."
            phase = .reconnecting
            signalingState = .failed("Disconnected")
            return
        }
        reconnectAttempts += 1
        guard reconnectAttempts <= 8 else {
            errorMessage = "Could not reconnect to signaling after several attempts. Check your network, then retry."
            phase = .reconnecting
            signalingState = .failed("Reconnect limit reached")
            return
        }
        let delay = min(10.0, 0.5 * pow(2.0, Double(reconnectAttempts - 1)))
        signalingState = .reconnecting(attempt: reconnectAttempts)
        phase = .reconnecting
        reconnectWorkItem?.cancel()
        let item = DispatchWorkItem { [weak self] in
            Task { @MainActor in
                guard let self, !self.manualStop, self.active != nil else { return }
                self.connectSignaling(self.active!)
            }
        }
        reconnectWorkItem = item
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: item)
    }

    func retrySignaling() {
        guard active != nil else { return }
        manualStop = false
        reconnectAttempts = 0
        signalingState = .connecting
        phase = .reconnecting
        startTimers()
        connectSignaling(active!)
    }

    private func handleSocketOpen() {
        guard !manualStop else { return }
        signalingState = .authenticating
    }

    // MARK: - Server messages

    private func handle(_ message: ServerEnvelope) {
        switch message.type {
        case "ready":
            readyTimeout?.cancel()
            readyTimeout = nil
            readyReceived = true
            reconnectAttempts = 0
            signalingState = .connected
            if let session = message.session { active?.session = session }
            if let policy = message.policy { active?.policy = policy }
            if let iceServers = message.iceServers, !iceServers.isEmpty {
                active?.iceServers = iceServers
                streamer.updateIceServers(iceServers)
            }
            if let count = message.viewerCount { viewerCount = count }
            if let active {
                sessionExpiresAt = active.expiresAt
                try? repository.save(active)
            }
            if phase != .paused {
                phase = isPaused ? .paused : .live
            }
            errorMessage = nil
            lastStateSentAt = .distantPast
            sendState()
        case "viewer-joined":
            if let count = message.viewerCount { viewerCount = count }
            if let viewerId = message.viewerId {
                streamer.addViewer(id: viewerId, displayName: message.displayName ?? "Viewer")
                viewers = viewers + [ViewerTelemetry(
                    id: viewerId,
                    displayName: message.displayName ?? "Viewer",
                    connectionState: "new",
                    iceState: "new",
                    bitrateKbps: 0,
                    fps: 0,
                    droppedFrames: 0,
                    rttMs: 0,
                    audioLevel: 0,
                    connectedAt: nil
                )]
            }
        case "viewer-left":
            if let count = message.viewerCount { viewerCount = count }
            if let viewerId = message.viewerId {
                streamer.removeViewer(id: viewerId)
                viewers.removeAll { $0.id == viewerId }
            }
        case "viewer-count":
            if let count = message.count { viewerCount = count }
        case "signal":
            guard let from = message.from, let data = message.data else { break }
            streamer.handleRemoteSignal(from: from, data: data)
        case "session-revoked":
            let reason = message.reason ?? "revoked"
            endRemotely(reason: reason)
        case "broadcaster-left":
            if message.reason == "replaced" {
                fail("Another broadcaster connected to this session.")
            }
        case "auth-error":
            fail(message.message ?? "Signaling authentication failed.")
            sessionEnded = true
            repository.clear()
            restoredSession = nil
        case "error":
            if message.code != "target_not_found" {
                errorMessage = message.message ?? "Signaling error."
            }
        case "pong":
            if let t = message.t {
                let now = Int64(Date().timeIntervalSince1970 * 1000)
                signalingRTTms = max(0, Int(now - t))
            }
        case "state", "broadcaster-ready":
            break
        default:
            break
        }
    }

    private func peerStateDidChange() {
        // Stats polling updates the visible per-viewer state. This hook keeps
        // UI responsive while ICE is still gathering.
        objectWillChange.send()
    }

    private func fail(_ message: String) {
        errorMessage = message
        phase = .reconnecting
        signalingState = .failed(message)
        signaling.disconnect(notify: false)
        streamer.closeAllPeers()
        viewerCount = 0
        viewers = []
        stopTimers()
    }

    private func endRemotely(reason: String) {
        sessionEnded = true
        manualStop = true
        let text: String
        switch reason {
        case "rotated": text = "The viewer link was rotated. Start or rejoin the broadcast to continue."
        case "expired": text = "This broadcast session expired."
        default: text = "This broadcast session was ended by the server."
        }
        errorMessage = text
        signalingState = .failed(text)
        signaling.disconnect(notify: false)
        streamer.closeAllPeers()
        stopTimers()
        viewerCount = 0
        viewers = []
        active = nil
        repository.clear()
        restoredSession = nil
        sessionExpiresAt = nil
        startedAt = nil
        phase = .idle
        camera.resumeAudioCaptureAfterWebRTC()
        isAudioActive = false
    }

    // MARK: - Viewer control

    func pause() {
        guard phase == .live else { return }
        isPaused = true
        streamer.setPaused(true)
        phase = .paused
        sendState()
    }

    func resume() {
        guard phase == .paused else { return }
        isPaused = false
        streamer.setPaused(false)
        phase = .live
        sendState()
    }

    func toggleMute() {
        guard active != nil else { return }
        guard isAudioActive else {
            infoMessage = "Broadcast audio is unavailable because microphone permission is off."
            return
        }
        isMuted.toggle()
        streamer.setMuted(isMuted)
        sendState()
    }

    func stop(revoke: Bool = true) async {
        guard phase.isActive || active != nil else {
            resetLocalState()
            return
        }
        manualStop = true
        phase = .stopping
        readyTimeout?.cancel()
        readyTimeout = nil
        reconnectWorkItem?.cancel()
        reconnectWorkItem = nil
        stopTimers()
        signaling.send(ByeMessage())
        signaling.disconnect(notify: false)

        if revoke, let active, let api {
            do {
                _ = try await api.revokeSession(id: active.session.id, broadcasterKey: active.broadcasterKey)
            } catch {
                infoMessage = "The session could not be revoked on the server. It will expire automatically."
            }
        }
        streamer.stop()
        repository.clear()
        self.active = nil
        self.restoredSession = nil
        resetLocalState()
        camera.resumeAudioCaptureAfterWebRTC()
        audioSession.refresh()
    }

    private func resetLocalState() {
        phase = .idle
        viewerCount = 0
        viewers = []
        diagnostics = .empty
        errorMessage = nil
        isMuted = false
        isPaused = false
        isAudioActive = false
        audioLevel = 0
        startedAt = nil
        sessionExpiresAt = nil
        signalingState = .offline
        signalingRTTms = 0
        readyReceived = false
        sessionEnded = false
        manualStop = true
    }

    func rotateLink() async {
        guard let active, let api else {
            errorMessage = CamLinkError.notStreaming.errorDescription
            return
        }
        do {
            let rotated = try await api.rotateSession(id: active.session.id, broadcasterKey: active.broadcasterKey)
            self.active?.session = rotated.session
            self.active?.viewerToken = rotated.viewerToken
            self.active?.viewerUrl = rotated.viewerUrl
            if let updated = self.active {
                try? repository.save(updated)
            }
            streamer.closeAllPeers()
            viewerCount = 0
            viewers = []
            infoMessage = "Viewer link rotated. Every viewer must scan or open the new link."
        } catch {
            errorMessage = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
        }
    }

    // MARK: - Timers

    private func startTimers() {
        stopTimers()
        let stats = Timer(timeInterval: 1.0, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.collectStats() }
        }
        statsTimer = stats
        RunLoop.main.add(stats, forMode: .common)

        let expiry = Timer(timeInterval: 10.0, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.checkExpiry() }
        }
        expiryTimer = expiry
        RunLoop.main.add(expiry, forMode: .common)
    }

    private func stopTimers() {
        statsTimer?.invalidate()
        statsTimer = nil
        expiryTimer?.invalidate()
        expiryTimer = nil
    }

    private func collectStats() {
        guard isBroadcasting || isStarting else { return }
        streamer.collectStats { [weak self] snapshot in
            Task { @MainActor in
                self?.merge(snapshot)
            }
        }
    }

    private func merge(_ snapshot: WebRTCStatsSnapshot) {
        diagnostics.bitrateKbps = snapshot.bitrateKbps
        diagnostics.audioBitrateKbps = snapshot.audioBitrateKbps
        diagnostics.fps = snapshot.fps
        diagnostics.droppedFrames = snapshot.droppedFrames
        diagnostics.rttMs = snapshot.rttMs
        diagnostics.jitterMs = snapshot.jitterMs
        diagnostics.limitation = snapshot.limitation
        diagnostics.codec = snapshot.codec == "—" ? diagnostics.codec : snapshot.codec
        diagnostics.audioLevel = snapshot.audioLevel
        diagnostics.network = networkMonitor.interfaceLabel
        diagnostics.signalingRTTms = signalingRTTms
        diagnostics.viewerCount = viewerCount
        diagnostics.quality = Self.quality(
            rtt: snapshot.rttMs,
            limitation: snapshot.limitation,
            dropped: snapshot.droppedFrames
        )
        if isAudioActive {
            audioLevel = snapshot.audioLevel
        }
        if !snapshot.viewers.isEmpty {
            viewers = snapshot.viewers
        }
        if Date().timeIntervalSince(lastStateSentAt) >= 5 {
            sendState()
        }
        applyThermalGuardIfNeeded()
    }

    private func applyThermalGuardIfNeeded() {
        guard settings.thermalGuard, !thermalReduced else { return }
        guard deviceMonitor.thermalState == .serious || deviceMonitor.thermalState == .critical else { return }
        guard targetBitrateKbps > 1500 else { return }
        thermalReduced = true
        targetBitrateKbps = max(1200, Int(Double(targetBitrateKbps) * 0.8))
        streamer.setBitrate(kbps: targetBitrateKbps)
        diagnostics.targetBitrateKbps = targetBitrateKbps
        infoMessage = "Thermal pressure detected: upload bitrate reduced to \(targetBitrateKbps) kbps."
    }

    private func checkExpiry() {
        if let expiresAt = active?.expiresAt, expiresAt <= Date(), active != nil {
            fail("This broadcast session expired. Start a new session to go live.")
            manualStop = true
            signaling.disconnect(notify: false)
            active = nil
            repository.clear()
            restoredSession = nil
            phase = .idle
            camera.resumeAudioCaptureAfterWebRTC()
            isAudioActive = false
        }
    }

    private static func quality(rtt: Int, limitation: String, dropped: Int) -> ConnectionQuality {
        if limitation == "bandwidth" || rtt > 280 || dropped > 20 { return .poor }
        if limitation == "cpu" || rtt > 160 || dropped > 5 { return .fair }
        if rtt > 0 && rtt < 70 && dropped == 0 { return .excellent }
        return .good
    }

    private func sendState() {
        guard active != nil else { return }
        lastStateSentAt = Date()
        let state = BroadcastState(
            resolution: "\(settings.resolutionID.width)x\(settings.resolutionID.height)",
            fps: settings.fps,
            bitrateKbps: diagnostics.bitrateKbps,
            droppedFrames: diagnostics.droppedFrames,
            latencyMs: diagnostics.rttMs,
            audioEnabled: isAudioActive && !isMuted,
            paused: isPaused,
            codec: diagnostics.codec,
            network: networkMonitor.interfaceLabel,
            battery: deviceMonitor.batteryPercent,
            thermal: deviceMonitor.thermalWireValue
        )
        signaling.send(StateMessage(state: state))
    }
}

// MARK: - Signaling delegate

extension StreamingEngine: SignalingClientDelegate {
    nonisolated func signalingClientDidOpen(_ client: SignalingClient) {
        Task { @MainActor [weak self] in
            self?.handleSocketOpen()
        }
    }

    nonisolated func signalingClient(_ client: SignalingClient, didReceive message: ServerEnvelope) {
        Task { @MainActor [weak self] in
            self?.handle(message)
        }
    }

    nonisolated func signalingClient(
        _ client: SignalingClient,
        didCloseWith code: URLSessionWebSocketTask.CloseCode,
        reason: String?,
        error: Error?
    ) {
        Task { @MainActor [weak self] in
            self?.handleSocketClosed(code: code, reason: reason, error: error)
        }
    }

    @MainActor
    private func handleSocketClosed(
        code: URLSessionWebSocketTask.CloseCode,
        reason: String?,
        error: Error?
    ) {
        guard !manualStop, !sessionEnded, active != nil else { return }
        signalingState = .failed(error?.localizedDescription ?? reason ?? "Signaling closed")
        streamer.closeAllPeers()
        viewerCount = 0
        viewers = []
        scheduleReconnect()
    }
}
