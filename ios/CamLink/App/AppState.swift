import SwiftUI
import Combine
import Photos
import UIKit

enum AppTab: String, CaseIterable, Identifiable {
    case camera
    case connections
    case presets
    case gallery
    case settings

    var id: String { rawValue }

    var title: String {
        switch self {
        case .camera: return "Camera"
        case .connections: return "Connect"
        case .presets: return "Presets"
        case .gallery: return "Gallery"
        case .settings: return "Settings"
        }
    }

    var icon: String {
        switch self {
        case .camera: return "camera"
        case .connections: return "dot.radiowaves.left.and.right"
        case .presets: return "bookmark"
        case .gallery: return "photo.on.rectangle"
        case .settings: return "gearshape"
        }
    }
}

enum HealthState: Equatable {
    case idle
    case loading
    case healthy
    case failed(String)

    var label: String {
        switch self {
        case .idle: return "Not checked"
        case .loading: return "Checking"
        case .healthy: return "Online"
        case .failed: return "Unreachable"
        }
    }
}

@MainActor
final class AppState: ObservableObject {
    let settingsStore: SettingsStore
    let camera: CameraEngine
    let audioSession: AudioSessionManager
    let streaming: StreamingEngine
    let photoStore: PhotoStore
    let presets: PresetStore
    let externalDisplay: ExternalDisplayManager
    let ndi: NDIOutputManager
    let network: NetworkMonitor
    let device: DeviceMonitor
    let motion: MotionLevelProvider
    let toast: ToastCenter

    @Published var selectedTab: AppTab = .camera
    @Published private(set) var health: HealthResponse?
    @Published private(set) var healthState: HealthState = .idle
    @Published private(set) var isCheckingHealth: Bool = false
    @Published private(set) var isCapturingPhoto: Bool = false

    private var cancellables = Set<AnyCancellable>()
    private var backgroundTask: UIBackgroundTaskIdentifier = .invalid
    private var backgroundTimer: Timer?
    private var pausedForBackground = false
    private var didStartCamera = false
    private var didInitialHealthCheck = false

    init() {
        let settingsStore = SettingsStore()
        let audioSession = AudioSessionManager()
        let network = NetworkMonitor()
        let device = DeviceMonitor()
        let camera = CameraEngine(audioSession: audioSession)
        let photoStore = PhotoStore()
        let presets = PresetStore(settings: settingsStore.settings)
        let streaming = StreamingEngine(
            camera: camera,
            audioSession: audioSession,
            networkMonitor: network,
            deviceMonitor: device
        )
        let externalDisplay = ExternalDisplayManager()
        let ndi = NDIOutputManager(camera: camera)
        let motion = MotionLevelProvider()
        let toast = ToastCenter()

        self.settingsStore = settingsStore
        self.audioSession = audioSession
        self.network = network
        self.device = device
        self.camera = camera
        self.photoStore = photoStore
        self.presets = presets
        self.streaming = streaming
        self.externalDisplay = externalDisplay
        self.ndi = ndi
        self.motion = motion
        self.toast = toast

        camera.apply(settingsStore.settings)
        streaming.apply(settings: settingsStore.settings)
        externalDisplay.aspectFill = settingsStore.settings.hdmiAspectFill
        externalDisplay.attach(session: camera.session)
        if settingsStore.settings.ndiEnabled {
            ndi.setEnabled(true)
        }
        if settingsStore.settings.level { motion.start() }

        settingsStore.$settings
            .dropFirst()
            .receive(on: RunLoop.main)
            .sink { [weak self] settings in
                Task { @MainActor in self?.settingsDidChange(settings) }
            }
            .store(in: &cancellables)

        streaming.$phase
            .receive(on: RunLoop.main)
            .sink { [weak self] phase in
                Task { @MainActor in self?.phaseDidChange(phase) }
            }
            .store(in: &cancellables)
    }

    // MARK: - Accessors

    var settings: AppSettings { settingsStore.settings }

    var micLevel: Float {
        streaming.isBroadcasting && streaming.isAudioActive ? streaming.audioLevel : camera.audioLevel
    }

    var viewerURLString: String? {
        streaming.active?.resolvedViewerURL?.absoluteString
    }

    var isUsingLoopbackServer: Bool {
        guard let url = ServerEndpoint.normalizedBaseURL(from: settings.serverURL) else { return false }
        return url.host == "127.0.0.1" || url.host == "localhost"
    }

    func binding<T>(_ keyPath: WritableKeyPath<AppSettings, T>) -> Binding<T> {
        Binding(
            get: { self.settingsStore.settings[keyPath: keyPath] },
            set: { value in self.settingsStore.patch { $0[keyPath: keyPath] = value } }
        )
    }

    func patchSettings(_ mutate: (inout AppSettings) -> Void) {
        settingsStore.patch(mutate)
    }

    // MARK: - Startup

    func startup() {
        startCameraIfNeeded()
        if !didInitialHealthCheck {
            didInitialHealthCheck = true
            Task { await refreshHealth() }
        }
    }

    func startCameraIfNeeded() {
        camera.apply(settings)
        didStartCamera = true
        camera.start()
    }

    private func settingsDidChange(_ settings: AppSettings) {
        camera.apply(settings)
        streaming.apply(settings: settings)
        externalDisplay.aspectFill = settings.hdmiAspectFill
        if settings.level { motion.start() } else { motion.stop() }
        if settings.ndiEnabled {
            ndi.setEnabled(true)
        } else {
            ndi.setEnabled(false)
        }
    }

    private func phaseDidChange(_ phase: StreamPhase) {
        UIApplication.shared.isIdleTimerDisabled = phase.isActive
        ndi.setWebRTCActive(streaming.isAudioActive && phase.isActive)
        if phase == .idle {
            pausedForBackground = false
        }
    }

    // MARK: - Broadcast actions

    func goLive() async {
        guard !streaming.isBroadcasting, !streaming.isStarting else { return }
        guard camera.runState.isRunning else {
            toast.show("Wait for the camera to finish starting, then go live.", tone: .warning)
            startCameraIfNeeded()
            return
        }
        guard ServerEndpoint.normalizedBaseURL(from: settings.serverURL) != nil else {
            toast.show("Set a valid CamLink server URL in Settings.", tone: .error)
            selectedTab = .settings
            return
        }
        await streaming.start(settings: settings)
        if let message = streaming.errorMessage {
            toast.show(message, tone: .error)
        } else if streaming.isStarting || streaming.isBroadcasting {
            toast.show("Broadcast session created. Connecting signaling…", tone: .success)
        }
        if streaming.isBroadcasting {
            UIApplication.shared.isIdleTimerDisabled = true
            ndi.setWebRTCActive(streaming.isAudioActive)
        }
    }

    func endBroadcast() async {
        await streaming.stop(revoke: true)
        UIApplication.shared.isIdleTimerDisabled = false
        ndi.setWebRTCActive(false)
        toast.show("Broadcast ended.", tone: .info)
    }

    func resumeStoredBroadcast() async {
        await streaming.resumeStoredSession(settings: settings)
        if let message = streaming.errorMessage {
            toast.show(message, tone: .error)
        } else if streaming.isStarting || streaming.isBroadcasting {
            toast.show("Rejoining the previous broadcast…", tone: .success)
        }
    }

    func discardRestoredBroadcast() {
        streaming.discardRestoredSession()
        toast.show("Previous session discarded.", tone: .info)
    }

    func pauseBroadcast() {
        streaming.pause()
        toast.show("Video paused. Photo capture and camera controls still work.", tone: .info)
    }

    func resumeBroadcast() {
        streaming.resume()
        toast.show("Stream resumed.", tone: .success)
    }

    func toggleMute() {
        if streaming.isBroadcasting {
            streaming.toggleMute()
            if !streaming.isAudioActive {
                toast.show("Broadcast audio is unavailable; microphone access is off.", tone: .warning)
            }
        } else {
            let enabled = !settings.audioEnabled
            settingsStore.patch { $0.audioEnabled = enabled }
            if enabled {
                Task { _ = await camera.ensureMicrophoneAccess() }
            }
            toast.show(enabled ? "Microphone enabled." : "Microphone muted.", tone: .info)
        }
    }

    func rotateLink() async {
        await streaming.rotateLink()
        if let message = streaming.errorMessage {
            toast.show(message, tone: .error)
        } else {
            toast.show("Viewer link rotated.", tone: .success)
        }
    }

    // MARK: - Camera controls

    func selectLens(_ lens: LensDescriptor) {
        settingsStore.patch {
            $0.lensUniqueID = lens.id
            $0.facing = lens.facing
        }
        toast.show("\(lens.name) selected.", tone: .info)
    }

    func selectFacing(_ facing: CameraFacing) {
        settingsStore.patch {
            $0.facing = facing
            $0.lensUniqueID = ""
        }
    }

    func toggleTorch() {
        guard camera.capabilities.supportsTorch else {
            toast.show("This lens has no torch.", tone: .warning)
            return
        }
        camera.setTorch(!camera.isTorchOn, level: camera.torchLevel)
    }

    func focus(atDevicePoint point: CGPoint) {
        camera.setFocusAndExposure(atDevicePoint: point)
    }

    func setZoom(_ factor: CGFloat) {
        camera.setZoom(factor)
    }

    func setExposureBias(_ value: Float) {
        camera.setExposureBias(value)
    }

    // MARK: - Photos

    func capturePhoto() {
        guard !isCapturingPhoto else { return }
        isCapturingPhoto = true
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        camera.capturePhoto { [weak self] result in
            Task { @MainActor in
                guard let self else { return }
                self.isCapturingPhoto = false
                switch result {
                case .success(let capture):
                    do {
                        let outcome = try await self.photoStore.save(
                            capture,
                            saveToLibrary: self.settings.saveToPhotos
                        )
                        if outcome.savedToLibrary {
                            self.toast.show("Captured \(outcome.photo.resolutionLabel) · saved to Photos.", tone: .success)
                        } else if self.settings.saveToPhotos {
                            self.toast.show("Captured \(outcome.photo.resolutionLabel). Photos access is off; saved in CamLink.", tone: .warning)
                        } else {
                            self.toast.show("Captured \(outcome.photo.resolutionLabel) · saved in CamLink.", tone: .success)
                        }
                    } catch {
                        self.toast.show(error.localizedDescription, tone: .error)
                    }
                case .failure(let error):
                    self.toast.show(error.localizedDescription, tone: .error)
                }
            }
        }
    }

    func requestPhotoLibraryAccess() async {
        let granted = await photoStore.requestLibraryAccess()
        toast.show(
            granted ? "Photo library access granted." : "Photo library access is off. Captures stay inside CamLink.",
            tone: granted ? .success : .warning
        )
    }

    func clearGallery() {
        photoStore.clear()
        toast.show("In-app gallery cleared.", tone: .info)
    }

    // MARK: - Presets

    func applyPreset(_ preset: CameraPreset) {
        var snapshot = preset.snapshot
        var adjusted = false
        let supported = camera.capabilities.supportedResolutionIDs
        if !supported.isEmpty, !supported.contains(snapshot.resolutionID) {
            if let fallback = supported.filter({ $0.width <= camera.capabilities.maxPhotoWidth }).max(by: { $0.width < $1.width }) ?? supported.first {
                snapshot.resolutionID = fallback
                adjusted = true
            }
        }
        settingsStore.patch { snapshot.apply(to: &$0) }
        if streaming.isBroadcasting {
            toast.show("Preset applied. The encoder will renegotiate briefly.", tone: .warning)
        } else {
            toast.show(adjusted ? "Preset applied with \(snapshot.resolutionID.shortLabel) (unsupported resolution)." : "Preset applied.", tone: .success)
        }
    }

    func savePreset(name: String, description: String, icon: PresetIcon) {
        let preset = presets.add(
            name: name,
            description: description,
            icon: icon,
            snapshot: PresetSnapshot(settings: settings)
        )
        toast.show("Preset “\(preset.name)” saved.", tone: .success)
    }

    // MARK: - Server

    func refreshHealth() async {
        guard !isCheckingHealth else { return }
        guard let base = ServerEndpoint.normalizedBaseURL(from: settings.serverURL) else {
            healthState = .failed("Invalid server URL.")
            return
        }
        isCheckingHealth = true
        healthState = .loading
        do {
            let response = try await APIClient(baseURL: base).health()
            health = response
            healthState = .healthy
        } catch {
            health = nil
            healthState = .failed((error as? LocalizedError)?.errorDescription ?? error.localizedDescription)
        }
        isCheckingHealth = false
    }

    // MARK: - Scene lifecycle

    func handleScenePhase(_ phase: ScenePhase) {
        switch phase {
        case .active:
            endBackgroundTask()
            if didStartCamera, !camera.runState.isRunning {
                camera.start()
            }
            if pausedForBackground {
                pausedForBackground = false
                if streaming.phase == .paused {
                    streaming.resume()
                }
            }
            if streaming.isBroadcasting, !streaming.signalingConnected {
                streaming.retrySignaling()
            }
        case .background:
            guard streaming.isBroadcasting else { return }
            // iOS suspends camera capture when the app is backgrounded. Pause
            // the outbound video before the system interrupts the session.
            pausedForBackground = streaming.phase == .live
            if pausedForBackground {
                streaming.pause()
            }
            beginBackgroundTask()
        case .inactive:
            break
        @unknown default:
            break
        }
    }

    private func beginBackgroundTask() {
        guard backgroundTask == .invalid else { return }
        backgroundTask = UIApplication.shared.beginBackgroundTask(withName: "CamLink broadcast wrap-up") { [weak self] in
            Task { @MainActor in self?.endBackgroundTask() }
        }
        backgroundTimer?.invalidate()
        let timer = Timer(timeInterval: 8, repeats: false) { [weak self] _ in
            Task { @MainActor in self?.endBackgroundTask() }
        }
        backgroundTimer = timer
        RunLoop.main.add(timer, forMode: .common)
    }

    private func endBackgroundTask() {
        backgroundTimer?.invalidate()
        backgroundTimer = nil
        if backgroundTask != .invalid {
            UIApplication.shared.endBackgroundTask(backgroundTask)
            backgroundTask = .invalid
        }
    }

    func openSystemSettings() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
    }

    func copyViewerLink() {
        guard let link = viewerURLString else {
            toast.show("No viewer link is available yet.", tone: .warning)
            return
        }
        UIPasteboard.general.string = link
        toast.show("Viewer link copied.", tone: .success)
    }
}
