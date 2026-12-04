import Foundation

final class APIClient {
    private let baseURL: URL
    private let session: URLSession
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()

    init(baseURL: URL) {
        self.baseURL = baseURL
        let configuration = URLSessionConfiguration.default
        configuration.timeoutIntervalForRequest = 20
        configuration.timeoutIntervalForResource = 30
        configuration.waitsForConnectivity = false
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.httpAdditionalHeaders = [
            "Accept": "application/json",
            "User-Agent": "CamLink-iOS/0.1.0",
        ]
        self.session = URLSession(configuration: configuration)
    }

    func health() async throws -> HealthResponse {
        try await request(path: "/api/health", method: "GET")
    }

    func createSession(_ input: CreateSessionRequest) async throws -> CreateSessionResponse {
        let body = try encoder.encode(input)
        return try await request(path: "/api/sessions", method: "POST", body: body)
    }

    func rotateSession(id: String, broadcasterKey: String) async throws -> RotateSessionResponse {
        try await request(
            path: "/api/sessions/\(encode(id))/rotate",
            method: "POST",
            body: Data("{}".utf8),
            bearer: broadcasterKey
        )
    }

    func revokeSession(id: String, broadcasterKey: String) async throws -> RevokeSessionResponse {
        try await request(
            path: "/api/sessions/\(encode(id))/revoke",
            method: "POST",
            body: Data("{}".utf8),
            bearer: broadcasterKey
        )
    }

    func sessionStatus(id: String, broadcasterKey: String) async throws -> SessionStatusResponse {
        try await request(
            path: "/api/sessions/\(encode(id))/status",
            method: "GET",
            bearer: broadcasterKey
        )
    }

    private func encode(_ value: String) -> String {
        value.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? value
    }

    private func request<T: Decodable>(
        path: String,
        method: String,
        body: Data? = nil,
        bearer: String? = nil
    ) async throws -> T {
        guard let url = ServerEndpoint.apiURL(base: baseURL, path: path) else {
            throw CamLinkError.invalidServerURL
        }

        var request = URLRequest(url: url)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let bearer {
            request.setValue("Bearer \(bearer)", forHTTPHeaderField: "Authorization")
        }
        if let body {
            request.httpBody = body
        }

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch is CancellationError {
            throw CamLinkError.cancelled
        } catch {
            if let urlError = error as? URLError, urlError.code == .cancelled {
                throw CamLinkError.cancelled
            }
            let host = baseURL.host ?? baseURL.absoluteString
            throw CamLinkError.network("Cannot reach the CamLink server at \(host). Check the server URL and network.")
        }

        guard let http = response as? HTTPURLResponse else {
            throw CamLinkError.network("The server returned an unreadable response.")
        }

        guard (200...299).contains(http.statusCode) else {
            if let apiError = try? decoder.decode(APIErrorBody.self, from: data) {
                throw CamLinkError.server(
                    status: http.statusCode,
                    code: apiError.error.code,
                    message: apiError.error.message
                )
            }
            throw CamLinkError.server(
                status: http.statusCode,
                code: "http_\(http.statusCode)",
                message: "The server rejected the request (HTTP \(http.statusCode))."
            )
        }

        do {
            return try decoder.decode(T.self, from: data)
        } catch {
            throw CamLinkError.decoding(error.localizedDescription)
        }
    }
}
