import Foundation

// MARK: - Broadcast state sent to viewers

struct BroadcastState: Codable, Equatable {
    var resolution: String?
    var fps: Int?
    var bitrateKbps: Int?
    var droppedFrames: Int?
    var latencyMs: Int?
    var audioEnabled: Bool?
    var paused: Bool?
    var codec: String?
    var network: String?
    var battery: Int?
    var thermal: String?
}

// MARK: - Signaling payloads

struct SDPPayload: Codable, Equatable {
    let type: String
    let sdp: String
}

struct ICECandidatePayload: Codable, Equatable {
    let candidate: String
    let sdpMid: String?
    let sdpMLineIndex: Int32?
    let usernameFragment: String?
}

enum OutboundSignalData: Encodable, Equatable {
    case offer(SDPPayload)
    case answer(SDPPayload)
    case candidate(ICECandidatePayload)

    private enum CodingKeys: String, CodingKey {
        case type
        case sdp
        case candidate
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        switch self {
        case .offer(let payload):
            try container.encode("offer", forKey: .type)
            try container.encode(payload, forKey: .sdp)
        case .answer(let payload):
            try container.encode("answer", forKey: .type)
            try container.encode(payload, forKey: .sdp)
        case .candidate(let payload):
            try container.encode("candidate", forKey: .type)
            try container.encode(payload, forKey: .candidate)
        }
    }
}

enum InboundSignalData: Decodable, Equatable {
    case offer(SDPPayload)
    case answer(SDPPayload)
    case candidate(ICECandidatePayload)

    private enum CodingKeys: String, CodingKey {
        case type
        case sdp
        case candidate
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let type = try container.decode(String.self, forKey: .type)
        switch type {
        case "offer":
            self = .offer(try container.decode(SDPPayload.self, forKey: .sdp))
        case "answer":
            self = .answer(try container.decode(SDPPayload.self, forKey: .sdp))
        case "candidate":
            self = .candidate(try container.decode(ICECandidatePayload.self, forKey: .candidate))
        default:
            throw DecodingError.dataCorruptedError(forKey: .type, in: container, debugDescription: "Unknown signal type \(type)")
        }
    }
}

// MARK: - Outbound messages

struct AuthMessage: Encodable {
    let type = "auth"
    let credential: String
    let displayName: String
}

struct SignalMessage: Encodable {
    let type = "signal"
    let target: String
    let data: OutboundSignalData
}

struct StateMessage: Encodable {
    let type = "state"
    let state: BroadcastState
}

struct PingMessage: Encodable {
    let type = "ping"
    let t: Int64
}

struct ByeMessage: Encodable {
    let type = "bye"
}

// MARK: - Inbound envelope
//
// One optional-field envelope is intentionally simpler and safer than a
// polymorphic decoder when the server adds fields.

struct ServerEnvelope: Decodable {
    let type: String
    let protocolVersion: Int?
    let clientId: String?
    let role: String?
    let session: SessionSummary?
    let policy: SessionPolicy?
    let iceServers: [IceServer]?
    let viewerCount: Int?
    let viewerId: String?
    let displayName: String?
    let from: String?
    let data: InboundSignalData?
    let count: Int?
    let reason: String?
    let code: String?
    let message: String?
    let t: Int64?
}

// MARK: - UI / engine state

enum StreamPhase: String, Equatable {
    case idle
    case starting
    case connecting
    case live
    case paused
    case reconnecting
    case stopping

    var isBusy: Bool {
        self == .starting || self == .connecting || self == .reconnecting || self == .stopping
    }

    var isActive: Bool {
        self == .starting || self == .connecting || self == .live || self == .paused || self == .reconnecting
    }

    var label: String {
        switch self {
        case .idle: return "Standby"
        case .starting: return "Starting"
        case .connecting: return "Connecting"
        case .live: return "Live"
        case .paused: return "Paused"
        case .reconnecting: return "Reconnecting"
        case .stopping: return "Stopping"
        }
    }
}

enum SignalingConnectionState: Equatable {
    case offline
    case connecting
    case authenticating
    case connected
    case reconnecting(attempt: Int)
    case failed(String)

    var label: String {
        switch self {
        case .offline: return "Offline"
        case .connecting: return "Connecting"
        case .authenticating: return "Authenticating"
        case .connected: return "Connected"
        case .reconnecting(let attempt): return "Reconnecting (\(attempt))"
        case .failed: return "Failed"
        }
    }

    var isConnected: Bool {
        if case .connected = self { return true }
        return false
    }
}

enum ConnectionQuality: String, Equatable {
    case excellent
    case good
    case fair
    case poor
    case unknown

    var label: String { rawValue.capitalized }
}

struct ViewerTelemetry: Identifiable, Equatable {
    let id: String
    var displayName: String
    var connectionState: String
    var iceState: String
    var bitrateKbps: Int
    var fps: Double
    var droppedFrames: Int
    var rttMs: Int
    var audioLevel: Float
    var connectedAt: Date?

    var isConnected: Bool {
        connectionState == "connected" || connectionState == "completed"
    }
}

struct StreamDiagnostics: Equatable {
    var bitrateKbps: Int = 0
    var audioBitrateKbps: Int = 0
    var fps: Double = 0
    var droppedFrames: Int = 0
    var rttMs: Int = 0
    var jitterMs: Int = 0
    var quality: ConnectionQuality = .unknown
    var limitation: String = "none"
    var codec: String = "—"
    var network: String = "Unknown"
    var signalingRTTms: Int = 0
    var audioLevel: Float = 0
    var viewerCount: Int = 0
    var targetBitrateKbps: Int = 0

    static let empty = StreamDiagnostics()

    var bitrateLabel: String {
        if bitrateKbps >= 1000 {
            return String(format: "%.1f Mbps", Double(bitrateKbps) / 1000)
        }
        return "\(bitrateKbps) kbps"
    }
}

/// Aggregate produced by WebRTCStreamer and merged by StreamingEngine.
struct WebRTCStatsSnapshot {
    var bitrateKbps: Int
    var audioBitrateKbps: Int
    var fps: Double
    var droppedFrames: Int
    var rttMs: Int
    var jitterMs: Int
    var limitation: String
    var codec: String
    var audioLevel: Float
    var viewers: [ViewerTelemetry]
}
