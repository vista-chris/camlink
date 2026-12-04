import AVFoundation
import Combine

/// Owns the single shared AVAudioSession. The camera meter uses it while
/// idle; the WebRTC audio device module uses it while broadcasting. iOS grants
/// the microphone to one capture pipeline at a time, so CameraEngine suspends
/// its AVCapture audio output when WebRTC takes ownership.
final class AudioSessionManager: ObservableObject {
    @Published private(set) var routeName: String = "Unknown"
    @Published private(set) var inputAvailable: Bool = false
    @Published private(set) var isInterrupted: Bool = false
    @Published private(set) var sampleRate: Double = 0
    @Published private(set) var lastError: String?

    private var observers: [NSObjectProtocol] = []

    init() {
        refresh()
        let center = NotificationCenter.default
        observers.append(center.addObserver(
            forName: AVAudioSession.routeChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.refresh()
        })
        observers.append(center.addObserver(
            forName: AVAudioSession.interruptionNotification,
            object: nil,
            queue: .main
        ) { [weak self] notification in
            self?.handleInterruption(notification)
        })
        observers.append(center.addObserver(
            forName: AVAudioSession.mediaServicesWereResetNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.refresh()
        })
    }

    deinit {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    func activate(voiceProcessing: Bool) {
        let session = AVAudioSession.sharedInstance()
        do {
            let options: AVAudioSession.CategoryOptions = [.allowBluetooth, .defaultToSpeaker]
            try session.setCategory(.playAndRecord, mode: voiceProcessing ? .voiceChat : .videoRecording, options: options)
            try session.setPreferredSampleRate(48_000)
            try session.setActive(true)
            lastError = nil
            refresh()
        } catch {
            lastError = "Audio session could not start: \(error.localizedDescription)"
            refresh()
        }
    }

    func deactivate() {
        do {
            try AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        } catch {
            lastError = "Audio session could not stop cleanly: \(error.localizedDescription)"
        }
        refresh()
    }

    func refresh() {
        let session = AVAudioSession.sharedInstance()
        inputAvailable = session.isInputAvailable
        sampleRate = session.sampleRate
        routeName = session.currentRoute.inputs.first?.portName ?? "No input"
    }

    private func handleInterruption(_ notification: Notification) {
        guard let rawType = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
              let type = AVAudioSession.InterruptionType(rawValue: rawType) else { return }
        switch type {
        case .began:
            isInterrupted = true
        case .ended:
            isInterrupted = false
            refresh()
        @unknown default:
            break
        }
    }
}
