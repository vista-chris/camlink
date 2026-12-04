import Foundation
import WebRTC

/// Owns the single WebRTC peer connection factory and one RTCPeerConnection per
/// viewer. The broadcaster always creates the offer; the server only relays
/// SDP and ICE.
final class WebRTCStreamer: NSObject {
    let capturer: CamLinkVideoCapturer

    var onLocalSignal: ((String, OutboundSignalData) -> Void)?
    var onPeerStateChange: (() -> Void)?
    var onEngineError: ((String) -> Void)?

    private let factory: RTCPeerConnectionFactory
    private let videoSource: RTCVideoSource
    private let videoTrack: RTCVideoTrack
    private let audioTrack: RTCAudioTrack
    private var peers: [String: Peer] = [:]
    private var iceServers: [IceServer] = []
    private var bitrateKbps: Int = 6000
    private var includeAudio: Bool = false
    private var paused: Bool = false
    private var muted: Bool = false

    private let frameLock = NSLock()
    private var _acceptsFrames = false

    var acceptsFrames: Bool {
        frameLock.lock()
        defer { frameLock.unlock() }
        return _acceptsFrames
    }

    override init() {
        let encoder = RTCDefaultVideoEncoderFactory()
        let decoder = RTCDefaultVideoDecoderFactory()
        factory = RTCPeerConnectionFactory(encoderFactory: encoder, decoderFactory: decoder)
        videoSource = factory.videoSource()
        videoTrack = factory.videoTrack(with: videoSource, trackId: "camlink-video")
        audioTrack = factory.audioTrack(withTrackId: "camlink-audio")
        capturer = CamLinkVideoCapturer(videoSource: videoSource)
        super.init()
    }

    // MARK: - Lifecycle

    func prepare(iceServers: [IceServer], bitrateKbps: Int, includeAudio: Bool, paused: Bool, muted: Bool) {
        closeAllPeers()
        self.iceServers = iceServers
        self.bitrateKbps = bitrateKbps
        self.includeAudio = includeAudio
        self.paused = paused
        self.muted = muted
        self.audioTrack.isEnabled = includeAudio && !muted
        frameLock.lock()
        _acceptsFrames = true
        frameLock.unlock()
    }

    func stop() {
        frameLock.lock()
        _acceptsFrames = false
        frameLock.unlock()
        closeAllPeers()
    }

    func capture(_ frame: CameraFrame) {
        guard acceptsFrames else { return }
        capturer.capture(frame.sampleBuffer, rotationDegrees: frame.rotationDegrees, timestampNs: frame.timestampNs)
    }

    func updateIceServers(_ servers: [IceServer]) {
        iceServers = servers
    }

    func updateOutputFormat(width: Int, height: Int, fps: Int) {
        guard width > 0, height > 0, fps > 0 else { return }
        videoSource.adaptOutputFormat(toWidth: Int32(width), height: Int32(height), fps: Int32(fps))
    }

    func setBitrate(kbps: Int) {
        bitrateKbps = max(300, kbps)
        for peer in peers.values {
            applyBitrate(to: peer)
        }
    }

    func setPaused(_ paused: Bool) {
        self.paused = paused
        for peer in peers.values {
            peer.applyPaused(paused, videoTrack: videoTrack)
        }
    }

    func setMuted(_ muted: Bool) {
        self.muted = muted
        audioTrack.isEnabled = includeAudio && !muted
    }

    // MARK: - Viewers

    func addViewer(id: String, displayName: String) {
        guard peers[id] == nil else { return }
        let peer = Peer(id: id, displayName: displayName, owner: self)
        guard let pc = makePeerConnection(delegate: peer) else {
            onEngineError?("WebRTC could not create a peer connection.")
            return
        }
        peer.attach(pc: pc)
        peers[id] = peer

        let streamId = "camlink"
        if let sender = pc.add(videoTrack, streamIds: [streamId]) {
            peer.videoSender = sender
            applyBitrate(to: peer)
            if paused {
                sender.track = nil
            }
        }
        if includeAudio, let sender = pc.add(audioTrack, streamIds: [streamId]) {
            peer.audioSender = sender
        }
        makeOffer(for: peer)
    }

    func removeViewer(id: String) {
        guard let peer = peers.removeValue(forKey: id) else { return }
        peer.close()
        onPeerStateChange?()
    }

    func closeAllPeers() {
        let current = peers
        peers.removeAll()
        for peer in current.values {
            peer.close()
        }
        onPeerStateChange?()
    }

    func handleRemoteSignal(from viewerId: String, data: InboundSignalData) {
        guard let peer = peers[viewerId] else { return }
        switch data {
        case .answer(let sdp):
            guard let pc = peer.pc else { return }
            let description = RTCSessionDescription(type: .answer, sdp: sdp.sdp)
            pc.setRemoteDescription(description) { [weak self, weak peer] error in
                DispatchQueue.main.async {
                    guard let self, let peer else { return }
                    if let error {
                        self.onEngineError?("Viewer answer could not be applied: \(error.localizedDescription)")
                        return
                    }
                    peer.remoteDescriptionSet = true
                    peer.flushPendingCandidates()
                    self.onPeerStateChange?()
                }
            }
        case .candidate(let candidate):
            peer.addRemoteCandidate(candidate)
        case .offer:
            // The contract makes the broadcaster the offerer. Ignore offers.
            break
        }
    }

    func restartIce(viewerId: String) {
        guard let peer = peers[viewerId], let pc = peer.pc, !peer.isClosed else { return }
        pc.restartIce()
        makeOffer(for: peer)
    }

    func viewerStates() -> [String: (connection: String, ice: String)] {
        var result: [String: (String, String)] = [:]
        for (id, peer) in peers {
            result[id] = (peer.connectionState, peer.iceState)
        }
        return result
    }

    func collectStats(completion: @escaping (WebRTCStatsSnapshot) -> Void) {
        let current = Array(peers.values)
        guard !current.isEmpty else {
            completion(WebRTCStatsSnapshot(
                bitrateKbps: 0,
                audioBitrateKbps: 0,
                fps: 0,
                droppedFrames: 0,
                rttMs: 0,
                jitterMs: 0,
                limitation: "none",
                codec: "—",
                audioLevel: 0,
                viewers: []
            ))
            return
        }

        let group = DispatchGroup()
        let lock = NSLock()
        var samples: [PeerStatsSample] = []

        for peer in current {
            guard let pc = peer.pc, !peer.isClosed else { continue }
            group.enter()
            pc.statistics { report in
                let sample = Self.parse(report: report, peer: peer, now: Date())
                lock.lock()
                samples.append(sample)
                lock.unlock()
                group.leave()
            }
        }

        group.notify(queue: .main) {
            lock.lock()
            let collected = samples
            lock.unlock()
            completion(Self.aggregate(collected))
        }
    }

    // MARK: - Peer connection creation

    private func makePeerConnection(delegate: RTCPeerConnectionDelegate) -> RTCPeerConnection? {
        let configuration = RTCConfiguration()
        configuration.iceServers = iceServers.map {
            RTCIceServer(urlStrings: $0.urls, username: $0.username, credential: $0.credential)
        }
        configuration.sdpSemantics = .unifiedPlan
        configuration.bundlePolicy = .maxBundle
        configuration.rtcpMuxPolicy = .require
        configuration.continualGatheringPolicy = .gatherContinually
        configuration.tcpCandidatePolicy = .enabled
        configuration.iceCandidatePoolSize = 0
        let constraints = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
        return factory.peerConnection(with: configuration, constraints: constraints, delegate: delegate)
    }

    private func makeOffer(for peer: Peer) {
        guard !peer.isClosed, let pc = peer.pc else { return }
        let constraints = RTCMediaConstraints(
            mandatoryConstraints: [
                "OfferToReceiveAudio": "false",
                "OfferToReceiveVideo": "false",
            ],
            optionalConstraints: nil
        )
        pc.offer(for: constraints) { [weak self, weak peer] sdp, error in
            guard let self, let peer else { return }
            DispatchQueue.main.async {
                guard self.peers[peer.id] === peer else { return }
                if let error {
                    self.onEngineError?("Offer could not be created: \(error.localizedDescription)")
                    return
                }
                guard let sdp else {
                    self.onEngineError?("WebRTC returned an empty offer.")
                    return
                }
                pc.setLocalDescription(sdp) { [weak self] error in
                    DispatchQueue.main.async {
                        guard let self else { return }
                        if let error {
                            self.onEngineError?("Offer could not be applied: \(error.localizedDescription)")
                            return
                        }
                        self.onLocalSignal?(peer.id, .offer(SDPPayload(type: "offer", sdp: sdp.sdp)))
                        self.applyBitrate(to: peer)
                        self.onPeerStateChange?()
                    }
                }
            }
        }
    }

    private func applyBitrate(to peer: Peer) {
        guard let sender = peer.videoSender else { return }
        let parameters = sender.parameters
        guard !parameters.encodings.isEmpty else { return }
        for encoding in parameters.encodings {
            encoding.maxBitrateBps = NSNumber(value: bitrateKbps * 1000)
        }
        parameters.degradationPreference = NSNumber(value: RTCDegradationPreference.balanced.rawValue)
        sender.parameters = parameters
    }

    fileprivate func sendCandidate(_ candidate: RTCIceCandidate, for peer: Peer) {
        let payload = ICECandidatePayload(
            candidate: candidate.sdp,
            sdpMid: candidate.sdpMid,
            sdpMLineIndex: Int32(candidate.sdpMLineIndex),
            usernameFragment: nil
        )
        onLocalSignal?(peer.id, .candidate(payload))
    }

    fileprivate func peerDidChangeState(_ peer: Peer) {
        onPeerStateChange?()
        if peer.connectionState == "failed", !peer.iceRestartScheduled {
            peer.iceRestartScheduled = true
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.0) { [weak self, weak peer] in
                guard let self, let peer, !peer.isClosed, self.peers[peer.id] === peer else { return }
                if peer.connectionState == "failed" {
                    self.restartIce(viewerId: peer.id)
                }
                peer.iceRestartScheduled = false
            }
        }
    }

    fileprivate func peerConnectionClosed(_ peer: Peer) {
        if peers[peer.id] === peer {
            peers.removeValue(forKey: peer.id)
        }
        onPeerStateChange?()
    }
}

// MARK: - Peer

fileprivate final class Peer: NSObject, RTCPeerConnectionDelegate {
    let id: String
    var displayName: String
    weak var owner: WebRTCStreamer?
    private(set) var pc: RTCPeerConnection?

    var videoSender: RTCRtpSender?
    var audioSender: RTCRtpSender?
    var remoteDescriptionSet = false
    var pendingCandidates: [ICECandidatePayload] = []
    var isClosed = false
    var iceRestartScheduled = false
    var connectedAt: Date?

    var connectionState: String = "new"
    var iceState: String = "new"

    // Stats deltas are per peer and only touched on WebRTC callback threads
    // under the streamer's parse path. These fields are additionally updated
    // from the main thread when parsing, so they are marked nonisolated state.
    var lastBytesSent: Int64 = 0
    var lastAudioBytesSent: Int64 = 0
    var lastStatsAt: Date?
    var lastBitrateKbps: Int = 0
    var lastAudioBitrateKbps: Int = 0
    var lastFPS: Double = 0
    var lastDropped: Int = 0
    var lastRTT: Int = 0
    var lastJitter: Int = 0
    var lastLimitation: String = "none"
    var lastCodec: String = "—"
    var lastAudioLevel: Float = 0

    init(id: String, displayName: String, owner: WebRTCStreamer) {
        self.id = id
        self.displayName = displayName
        self.owner = owner
        super.init()
    }

    func attach(pc: RTCPeerConnection) {
        self.pc = pc
        pc.delegate = self
    }

    func close() {
        guard !isClosed else { return }
        isClosed = true
        pc?.delegate = nil
        pc?.close()
        pc = nil
        pendingCandidates.removeAll()
    }

    func applyPaused(_ paused: Bool, videoTrack: RTCVideoTrack) {
        videoSender?.track = paused ? nil : videoTrack
    }

    func addRemoteCandidate(_ candidate: ICECandidatePayload) {
        guard let pc, !isClosed else { return }
        guard remoteDescriptionSet else {
            pendingCandidates.append(candidate)
            return
        }
        let ice = RTCIceCandidate(
            sdp: candidate.candidate,
            sdpMLineIndex: candidate.sdpMLineIndex ?? 0,
            sdpMid: candidate.sdpMid
        )
        pc.add(ice)
    }

    func flushPendingCandidates() {
        let pending = pendingCandidates
        pendingCandidates.removeAll()
        for candidate in pending {
            addRemoteCandidate(candidate)
        }
    }

    // MARK: RTCPeerConnectionDelegate

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {}

    func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {
        iceState = Self.label(for: newState)
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.owner?.peerDidChangeState(self)
        }
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        DispatchQueue.main.async { [weak self] in
            guard let self, let owner = self.owner else { return }
            owner.sendCandidate(candidate, for: self)
        }
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCPeerConnectionState) {
        connectionState = Self.label(for: newState)
        if newState == .connected, connectedAt == nil {
            connectedAt = Date()
        }
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.owner?.peerDidChangeState(self)
        }
    }

    func peerConnection(
        _ peerConnection: RTCPeerConnection,
        didAdd receiver: RTCRtpReceiver,
        streams: [RTCMediaStream]
    ) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove receiver: RTCRtpReceiver) {}

    private static func label(for state: RTCIceConnectionState) -> String {
        switch state {
        case .new: return "new"
        case .checking: return "checking"
        case .connected: return "connected"
        case .completed: return "completed"
        case .failed: return "failed"
        case .disconnected: return "disconnected"
        case .closed: return "closed"
        default: return "unknown"
        }
    }

    private static func label(for state: RTCPeerConnectionState) -> String {
        switch state {
        case .new: return "new"
        case .connecting: return "connecting"
        case .connected: return "connected"
        case .disconnected: return "disconnected"
        case .failed: return "failed"
        case .closed: return "closed"
        @unknown default: return "unknown"
        }
    }
}

// MARK: - Statistics

fileprivate struct PeerStatsSample {
    let viewerId: String
    let displayName: String
    let connectionState: String
    let iceState: String
    let bitrateKbps: Int
    let audioBitrateKbps: Int
    let fps: Double
    let droppedFrames: Int
    let rttMs: Int
    let jitterMs: Int
    let limitation: String
    let codec: String
    let audioLevel: Float
    let connectedAt: Date?
}

extension WebRTCStreamer {
    fileprivate static func parse(report: RTCStatisticsReport, peer: Peer, now: Date) -> PeerStatsSample {
        var bytesSent: Int64 = 0
        var audioBytesSent: Int64 = 0
        var fps: Double = 0
        var dropped: Int = 0
        var rttMs: Int = 0
        var jitterMs: Int = 0
        var limitation = "none"
        var codec = "—"
        var audioLevel: Float = 0

        let statistics = report.statistics

        for statistic in statistics.values {
            switch statistic.type {
            case "outbound-rtp":
                let kind = (statistic.values["kind"] as? String) ?? (statistic.values["mediaType"] as? String) ?? ""
                if kind == "video" {
                    bytesSent = max(bytesSent, Int64(number(statistic.values["bytesSent"]) ?? 0))
                    if let value = number(statistic.values["framesPerSecond"]) { fps = value }
                    if let value = number(statistic.values["framesDropped"]) { dropped = Int(value) }
                    if let value = statistic.values["qualityLimitationReason"] as? String, value != "none" {
                        limitation = value
                    }
                    if let codecId = statistic.values["codecId"] as? String,
                       let codecStatistic = statistics[codecId] {
                        let mime = (codecStatistic.values["mimeType"] as? String)
                            ?? (codecStatistic.values["mime_type"] as? String)
                            ?? ""
                        if !mime.isEmpty {
                            codec = mime.replacingOccurrences(of: "video/", with: "").uppercased()
                        }
                    }
                } else if kind == "audio" {
                    audioBytesSent = max(audioBytesSent, Int64(number(statistic.values["bytesSent"]) ?? 0))
                    if let value = number(statistic.values["audioLevel"]) {
                        audioLevel = max(audioLevel, Float(value))
                    }
                }
            case "media-source":
                let kind = (statistic.values["kind"] as? String) ?? ""
                if kind == "audio", let value = number(statistic.values["audioLevel"]) {
                    audioLevel = max(audioLevel, Float(value))
                }
            case "candidate-pair":
                let state = (statistic.values["state"] as? String) ?? ""
                let nominated = (statistic.values["nominated"] as? Bool) ?? false
                if state == "succeeded" || nominated {
                    if let value = number(statistic.values["currentRoundTripTime"]) {
                        rttMs = max(rttMs, Int(value * 1000))
                    }
                    if let value = number(statistic.values["jitter"]) {
                        jitterMs = max(jitterMs, Int(value * 1000))
                    }
                }
            default:
                break
            }
        }

        let elapsed = peer.lastStatsAt.map { now.timeIntervalSince($0) } ?? 0
        var bitrate = 0
        var audioBitrate = 0
        if elapsed > 0.2 {
            bitrate = max(0, Int(Double(bytesSent - peer.lastBytesSent) * 8 / 1000 / elapsed))
            audioBitrate = max(0, Int(Double(audioBytesSent - peer.lastAudioBytesSent) * 8 / 1000 / elapsed))
        }
        peer.lastBytesSent = bytesSent
        peer.lastAudioBytesSent = audioBytesSent
        peer.lastStatsAt = now
        peer.lastBitrateKbps = bitrate
        peer.lastAudioBitrateKbps = audioBitrate
        peer.lastFPS = fps
        peer.lastDropped = dropped
        peer.lastRTT = rttMs
        peer.lastJitter = jitterMs
        peer.lastLimitation = limitation
        peer.lastCodec = codec
        peer.lastAudioLevel = audioLevel

        return PeerStatsSample(
            viewerId: peer.id,
            displayName: peer.displayName,
            connectionState: peer.connectionState,
            iceState: peer.iceState,
            bitrateKbps: bitrate,
            audioBitrateKbps: audioBitrate,
            fps: fps,
            droppedFrames: dropped,
            rttMs: rttMs,
            jitterMs: jitterMs,
            limitation: limitation,
            codec: codec,
            audioLevel: audioLevel,
            connectedAt: peer.connectedAt
        )
    }

    fileprivate static func aggregate(_ samples: [PeerStatsSample]) -> WebRTCStatsSnapshot {
        guard !samples.isEmpty else {
            return WebRTCStatsSnapshot(
                bitrateKbps: 0, audioBitrateKbps: 0, fps: 0, droppedFrames: 0,
                rttMs: 0, jitterMs: 0, limitation: "none", codec: "—",
                audioLevel: 0, viewers: []
            )
        }

        var totalBitrate = 0
        var totalAudio = 0
        var totalFPS = 0.0
        var dropped = 0
        var rtt = 0
        var jitter = 0
        var limitation = "none"
        var codec = "—"
        var audioLevel: Float = 0

        for sample in samples {
            totalBitrate += sample.bitrateKbps
            totalAudio += sample.audioBitrateKbps
            totalFPS += sample.fps
            dropped += sample.droppedFrames
            rtt = max(rtt, sample.rttMs)
            jitter = max(jitter, sample.jitterMs)
            audioLevel = max(audioLevel, sample.audioLevel)
            if sample.limitation != "none" { limitation = sample.limitation }
            if codec == "—" && sample.codec != "—" { codec = sample.codec }
        }

        let viewers = samples.map { sample in
            ViewerTelemetry(
                id: sample.viewerId,
                displayName: sample.displayName,
                connectionState: sample.connectionState,
                iceState: sample.iceState,
                bitrateKbps: sample.bitrateKbps,
                fps: sample.fps,
                droppedFrames: sample.droppedFrames,
                rttMs: sample.rttMs,
                audioLevel: sample.audioLevel,
                connectedAt: sample.connectedAt
            )
        }

        return WebRTCStatsSnapshot(
            bitrateKbps: totalBitrate,
            audioBitrateKbps: totalAudio,
            fps: totalFPS / Double(samples.count),
            droppedFrames: dropped,
            rttMs: rtt,
            jitterMs: jitter,
            limitation: limitation,
            codec: codec,
            audioLevel: audioLevel,
            viewers: viewers.sorted { $0.displayName < $1.displayName }
        )
    }

    private static func number(_ value: NSObject?) -> Double? {
        if let number = value as? NSNumber { return number.doubleValue }
        if let value = value as? Double { return value }
        if let value = value as? Int { return Double(value) }
        if let value = value as? Int64 { return Double(value) }
        return nil
    }
}
