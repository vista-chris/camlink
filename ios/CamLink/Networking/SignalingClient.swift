import Foundation

protocol SignalingClientDelegate: AnyObject {
    func signalingClientDidOpen(_ client: SignalingClient)
    func signalingClient(_ client: SignalingClient, didReceive message: ServerEnvelope)
    func signalingClient(
        _ client: SignalingClient,
        didCloseWith code: URLSessionWebSocketTask.CloseCode,
        reason: String?,
        error: Error?
    )
}

/// URLSession WebSocket transport for the CamLink broadcaster role.
/// Authentication is the first text frame; every frame is a JSON object.
final class SignalingClient: NSObject {
    weak var delegate: SignalingClientDelegate?

    private lazy var session: URLSession = {
        let configuration = URLSessionConfiguration.default
        configuration.waitsForConnectivity = false
        configuration.timeoutIntervalForRequest = 20
        configuration.httpAdditionalHeaders = ["User-Agent": "CamLink-iOS/0.1.0"]
        return URLSession(configuration: configuration, delegate: self, delegateQueue: .main)
    }()

    private var task: URLSessionWebSocketTask?
    private var credential: String?
    private var displayName: String = "CamLink Camera"
    private var pingTimer: Timer?
    private var closeReported = false
    private var manualDisconnect = false

    private let encoder = JSONEncoder()

    deinit {
        pingTimer?.invalidate()
        task?.cancel(with: .goingAway, reason: nil)
        session.invalidateAndCancel()
    }

    func connect(to url: URL, credential: String, displayName: String) {
        disconnect(notify: false)
        self.credential = credential
        self.displayName = displayName
        self.manualDisconnect = false
        self.closeReported = false

        let task = session.webSocketTask(with: url)
        self.task = task
        task.resume()
    }

    func disconnect(notify: Bool) {
        manualDisconnect = true
        pingTimer?.invalidate()
        pingTimer = nil
        let current = task
        task = nil
        current?.cancel(with: .normalClosure, reason: nil)
        if notify {
            delegate?.signalingClient(self, didCloseWith: .normalClosure, reason: nil, error: nil)
        }
    }

    func send<T: Encodable>(_ message: T) {
        guard let task else { return }
        do {
            let data = try encoder.encode(message)
            guard let text = String(data: data, encoding: .utf8) else { return }
            task.send(.string(text)) { [weak self] error in
                guard let self, let error else { return }
                self.delegate?.signalingClient(self, didCloseWith: .abnormalClosure, reason: nil, error: error)
            }
        } catch {
            delegate?.signalingClient(self, didCloseWith: .invalid, reason: nil, error: error)
        }
    }

    func sendPing() {
        send(PingMessage(t: Int64(Date().timeIntervalSince1970 * 1000)))
    }

    // MARK: - Receive

    private func receiveNext() {
        guard let task else { return }
        task.receive { [weak self, weak task] result in
            guard let self, let task, self.task === task else { return }
            switch result {
            case .success(let message):
                self.handle(message)
                self.receiveNext()
            case .failure(let error):
                self.reportClose(code: .abnormalClosure, reason: nil, error: error)
            }
        }
    }

    private func handle(_ message: URLSessionWebSocketTask.Message) {
        let data: Data?
        switch message {
        case .string(let text): data = Data(text.utf8)
        case .data(let payload): data = payload
        @unknown default: data = nil
        }
        guard let data else { return }
        do {
            let envelope = try JSONDecoder().decode(ServerEnvelope.self, from: data)
            delegate?.signalingClient(self, didReceive: envelope)
        } catch {
            // A proxy or a future server version may send frames this build does
            // not understand. Never crash the broadcast for one bad frame.
        }
    }

    private func startPingTimer() {
        pingTimer?.invalidate()
        let timer = Timer(timeInterval: 15, repeats: true) { [weak self] _ in
            self?.sendPing()
        }
        pingTimer = timer
        RunLoop.main.add(timer, forMode: .common)
    }

    private func reportClose(
        code: URLSessionWebSocketTask.CloseCode,
        reason: String?,
        error: Error?
    ) {
        guard !closeReported, !manualDisconnect else { return }
        closeReported = true
        pingTimer?.invalidate()
        pingTimer = nil
        task = nil
        delegate?.signalingClient(self, didCloseWith: code, reason: reason, error: error)
    }
}

// MARK: - URLSessionWebSocketDelegate

extension SignalingClient: URLSessionWebSocketDelegate {
    func urlSession(
        _ session: URLSession,
        webSocketTask: URLSessionWebSocketTask,
        didOpenWithProtocol protocol: String?
    ) {
        guard webSocketTask === task else { return }
        closeReported = false
        receiveNext()
        startPingTimer()
        delegate?.signalingClientDidOpen(self)
        if let credential {
            send(AuthMessage(credential: credential, displayName: displayName))
        }
    }

    func urlSession(
        _ session: URLSession,
        webSocketTask: URLSessionWebSocketTask,
        didCloseWith closeCode: URLSessionWebSocketTask.CloseCode,
        reason: Data?
    ) {
        guard webSocketTask === task else { return }
        let text = reason.flatMap { String(data: $0, encoding: .utf8) }
        reportClose(code: closeCode, reason: text, error: nil)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard task === self.task, let error else { return }
        reportClose(code: .abnormalClosure, reason: nil, error: error)
    }
}
