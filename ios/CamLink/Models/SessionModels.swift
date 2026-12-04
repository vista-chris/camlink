import Foundation

// MARK: - Wire contract
//
// These types mirror shared/protocol.ts exactly. Field names are kept in
// camelCase so the server's JSON can be decoded without key strategies.

enum SessionVisibility: String, Codable, CaseIterable, Hashable, Identifiable {
    case publicStream = "public"
    case privateStream = "private"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .publicStream: return "Public"
        case .privateStream: return "Private"
        }
    }

    var detail: String {
        switch self {
        case .publicStream: return "Anyone with the viewer link can watch."
        case .privateStream: return "The viewer link also requires a password."
        }
    }
}

struct IceServer: Codable, Equatable, Identifiable {
    let urls: [String]
    let username: String?
    let credential: String?

    var id: String {
        [urls.joined(separator: ","), username ?? "", credential ?? ""].joined(separator: "|")
    }

    init(urls: [String], username: String? = nil, credential: String? = nil) {
        self.urls = urls
        self.username = username
        self.credential = credential
    }

    private enum CodingKeys: String, CodingKey {
        case urls
        case url
        case username
        case credential
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        if let list = try? container.decode([String].self, forKey: .urls) {
            self.urls = list
        } else if let single = try? container.decode(String.self, forKey: .urls) {
            self.urls = [single]
        } else if let single = try? container.decode(String.self, forKey: .url) {
            self.urls = [single]
        } else {
            self.urls = []
        }
        self.username = try container.decodeIfPresent(String.self, forKey: .username)
        self.credential = try container.decodeIfPresent(String.self, forKey: .credential)
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(urls, forKey: .urls)
        try container.encodeIfPresent(username, forKey: .username)
        try container.encodeIfPresent(credential, forKey: .credential)
    }
}

struct SessionSummary: Codable, Equatable, Identifiable {
    let id: String
    let displayName: String
    let visibility: SessionVisibility
    let hasPassword: Bool
    let maxViewers: Int
    let createdAt: String
    let expiresAt: String

    var createdAtDate: Date? { ISO8601.date(from: createdAt) }
    var expiresAtDate: Date? { ISO8601.date(from: expiresAt) }

    var isExpired: Bool {
        guard let expiresAtDate else { return false }
        return expiresAtDate <= Date()
    }

    var remainingSeconds: Int {
        guard let expiresAtDate else { return 0 }
        return max(0, Int(expiresAtDate.timeIntervalSinceNow.rounded()))
    }
}

struct SessionPolicy: Codable, Equatable {
    let maxViewers: Int
    let expiresAt: String
    let allowAudio: Bool
    let requirePassword: Bool
}

struct CreateSessionRequest: Encodable {
    var displayName: String
    var visibility: SessionVisibility
    var password: String?
    var maxViewers: Int
    var expiresInMinutes: Int
}

struct CreateSessionResponse: Decodable {
    let session: SessionSummary
    let broadcasterKey: String
    let viewerToken: String
    let viewerUrl: String
    let iceServers: [IceServer]
    let policy: SessionPolicy
}

struct RotateSessionResponse: Decodable {
    let session: SessionSummary
    let viewerToken: String
    let viewerUrl: String
}

struct RevokeSessionResponse: Decodable {
    let revoked: Bool
}

struct SessionStatusResponse: Decodable {
    let session: SessionSummary
    let sessionState: String
    let broadcasterConnected: Bool
    let viewers: Int
    let viewerLimit: Int
    let uptimeSeconds: Int
}

struct HealthResponse: Decodable, Equatable {
    let status: String
    let version: String
    let protocolVersion: Int
    let uptimeSeconds: Int
    let activeSessions: Int
    let turnConfigured: Bool
}

struct APIErrorBody: Decodable {
    struct Payload: Decodable {
        let code: String
        let message: String
    }
    let error: Payload
}

// MARK: - Local broadcaster state

struct ActiveBroadcast: Codable, Equatable, Identifiable {
    var session: SessionSummary
    /// Secret. Persisted only in the keychain, never UserDefaults.
    var broadcasterKey: String
    var viewerToken: String?
    var viewerUrl: String
    var iceServers: [IceServer]
    var policy: SessionPolicy?
    var serverURL: String
    var startedAt: Date?

    var id: String { session.id }

    init(response: CreateSessionResponse, serverURL: URL) {
        self.session = response.session
        self.broadcasterKey = response.broadcasterKey
        self.viewerToken = response.viewerToken
        self.viewerUrl = response.viewerUrl
        self.iceServers = response.iceServers
        self.policy = response.policy
        self.serverURL = serverURL.absoluteString
        self.startedAt = Date()
    }

    init(
        session: SessionSummary,
        broadcasterKey: String,
        viewerToken: String?,
        viewerUrl: String,
        iceServers: [IceServer],
        policy: SessionPolicy?,
        serverURL: String,
        startedAt: Date?
    ) {
        self.session = session
        self.broadcasterKey = broadcasterKey
        self.viewerToken = viewerToken
        self.viewerUrl = viewerUrl
        self.iceServers = iceServers
        self.policy = policy
        self.serverURL = serverURL
        self.startedAt = startedAt
    }

    var resolvedViewerURL: URL? {
        if let direct = URL(string: viewerUrl), direct.scheme != nil { return direct }
        guard let base = URL(string: serverURL) else { return nil }
        return URL(string: viewerUrl, relativeTo: base)?.absoluteURL
    }

    var expiresAt: Date? { session.expiresAtDate }
    var isExpired: Bool { session.isExpired }
}

// MARK: - Dates

enum ISO8601 {
    static func date(from string: String) -> Date? {
        let withFraction = ISO8601DateFormatter()
        withFraction.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let value = withFraction.date(from: string) { return value }

        let plain = ISO8601DateFormatter()
        plain.formatOptions = [.withInternetDateTime]
        return plain.date(from: string)
    }

    static func string(from date: Date) -> String {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter.string(from: date)
    }
}

// MARK: - Endpoint parsing

enum ServerEndpoint {
    /// Accepts `host:port`, `http://host:port`, and HTTPS origins. A base path
    /// is preserved for REST calls (useful behind a reverse-proxy prefix).
    static func normalizedBaseURL(from raw: String) -> URL? {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return nil }
        if !text.contains("://") { text = "http://" + text }
        guard var components = URLComponents(string: text) else { return nil }
        guard let scheme = components.scheme?.lowercased(), scheme == "http" || scheme == "https" else { return nil }
        guard let host = components.host, !host.isEmpty else { return nil }
        components.scheme = scheme
        components.host = host
        while components.path.count > 1 && components.path.hasSuffix("/") {
            components.path.removeLast()
        }
        if components.path == "/" { components.path = "" }
        components.query = nil
        components.fragment = nil
        return components.url
    }

    /// API calls preserve a base path, e.g. https://example.com/camlink.
    static func apiURL(base: URL, path: String) -> URL? {
        guard var components = URLComponents(url: base, resolvingAgainstBaseURL: false) else { return nil }
        let prefix = components.path.hasSuffix("/") ? String(components.path.dropLast()) : components.path
        let suffix = path.hasPrefix("/") ? path : "/" + path
        components.path = prefix + suffix
        components.query = nil
        return components.url
    }

    /// The signaling contract fixes the WebSocket at the origin's `/ws` path.
    static func webSocketURL(base: URL) -> URL? {
        guard var components = URLComponents(url: base, resolvingAgainstBaseURL: false) else { return nil }
        components.scheme = (components.scheme == "https") ? "wss" : "ws"
        components.path = "/ws"
        components.query = nil
        components.fragment = nil
        return components.url
    }

    static func isValid(_ raw: String) -> Bool {
        normalizedBaseURL(from: raw) != nil
    }
}

// MARK: - Errors

enum CamLinkError: LocalizedError, Equatable {
    case invalidServerURL
    case network(String)
    case server(status: Int, code: String, message: String)
    case decoding(String)
    case cameraUnavailable(String)
    case cameraPermissionDenied
    case microphonePermissionDenied
    case notStreaming
    case sessionExpired
    case cancelled

    var errorDescription: String? {
        switch self {
        case .invalidServerURL:
            return "The server URL is invalid. Use an http(s) origin such as http://192.168.1.20:8787."
        case .network(let message):
            return message
        case .server(_, _, let message):
            return message
        case .decoding(let message):
            return "The server response could not be read: \(message)"
        case .cameraUnavailable(let message):
            return message
        case .cameraPermissionDenied:
            return "Camera access is off. Enable it in Settings to broadcast."
        case .microphonePermissionDenied:
            return "Microphone access is off. Enable it in Settings to send audio."
        case .notStreaming:
            return "There is no active broadcast."
        case .sessionExpired:
            return "This broadcast session has expired. Start a new session to go live."
        case .cancelled:
            return "Cancelled."
        }
    }
}
