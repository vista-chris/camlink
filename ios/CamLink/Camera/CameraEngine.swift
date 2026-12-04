import Foundation
import AVFoundation
import UIKit
import Combine

// MARK: - Public camera state

enum CameraAuthorizationState: Equatable {
    case unknown
    case denied
    case restricted
    case authorized

    var isAuthorized: Bool { self == .authorized }

    var label: String {
        switch self {
        case .unknown: return "Not requested"
        case .denied: return "Denied"
        case .restricted: return "Restricted"
        case .authorized: return "Granted"
        }
    }

    init(_ status: AVAuthorizationStatus) {
        switch status {
        case .authorized: self = .authorized
        case .denied: self = .denied
        case .restricted: self = .restricted
        case .notDetermined: self = .unknown
        @unknown default: self = .unknown
        }
    }
}

enum CameraRunState: Equatable {
    case idle
    case configuring
    case running
    case interrupted(String)
    case failed(String)
    case unavailable(String)

    var isRunning: Bool { self == .running }

    var isFailure: Bool {
        switch self {
        case .failed, .unavailable: return true
        default: return false
        }
    }

    var label: String {
        switch self {
        case .idle: return "Idle"
        case .configuring: return "Starting"
        case .running: return "Running"
        case .interrupted: return "Interrupted"
        case .failed: return "Error"
        case .unavailable: return "Unavailable"
        }
    }

    var message: String? {
        switch self {
        case .interrupted(let message), .failed(let message), .unavailable(let message):
            return message
        default:
            return nil
        }
    }
}

struct CameraSnapshot: Equatable {
    var width: Int = 0
    var height: Int = 0
    var measuredFPS: Double = 0
    var lensName: String = "—"
    var colorSpace: String = "—"
    var isHDR: Bool = false
    var iso: Float = 0
    var shutterSeconds: Double = 0

    var resolutionLabel: String {
        width > 0 ? "\(width)×\(height)" : "—"
    }

    var shutterLabel: String {
        guard shutterSeconds > 0 else { return "—" }
        if shutterSeconds >= 1 { return String(format: "%.1fs", shutterSeconds) }
        return "1/\(Int((1 / shutterSeconds).rounded()))"
    }
}

struct CameraFrame {
    let sampleBuffer: CMSampleBuffer
    let rotationDegrees: Int
    let timestampNs: Int64
}

struct CapturedPhotoData {
    let data: Data
    let pixelWidth: Int
    let pixelHeight: Int
    let createdAt: Date
    let lensName: String
    let isHDR: Bool
}

// MARK: - Camera engine

/// AVFoundation capture pipeline. This class owns the AVCaptureSession used by
/// the viewfinder, WebRTC, photos and the external HDMI window.
///
/// Published state is always mutated on the main thread. Session mutation is
/// serialized on `sessionQueue`; frame consumers are invoked on `videoQueue`.
final class CameraEngine: NSObject, ObservableObject {
    let session = AVCaptureSession()
    let audioSession: AudioSessionManager

    @Published private(set) var runState: CameraRunState = .idle
    @Published private(set) var authorization: CameraAuthorizationState = .unknown
    @Published private(set) var microphoneAuthorization: CameraAuthorizationState = .unknown
    @Published private(set) var capabilities: CameraCapabilities = .unavailable
    @Published private(set) var snapshot: CameraSnapshot = CameraSnapshot()
    @Published private(set) var audioLevel: Float = 0
    @Published private(set) var isTorchOn: Bool = false
    @Published private(set) var torchLevel: Float = 1
    @Published private(set) var zoomFactor: CGFloat = 1
    @Published private(set) var exposureBias: Float = 0
    @Published private(set) var focusLocked: Bool = false
    @Published private(set) var exposureLocked: Bool = false
    @Published private(set) var whiteBalanceLocked: Bool = false
    @Published private(set) var isCapturingPhoto: Bool = false
    @Published private(set) var videoRotationDegrees: Int = 90
    @Published private(set) var audioCaptureSuspended: Bool = false
    @Published private(set) var lastError: String?
    @Published private(set) var usingHDR: Bool = false

    private let sessionQueue = DispatchQueue(label: "studio.camlink.camera.session", qos: .userInitiated)
    private let videoQueue = DispatchQueue(label: "studio.camlink.camera.video", qos: .userInteractive)
    private let audioQueue = DispatchQueue(label: "studio.camlink.camera.audio", qos: .userInitiated)

    private let videoOutput = AVCaptureVideoDataOutput()
    private let audioOutput = AVCaptureAudioDataOutput()
    private let photoOutput = AVCapturePhotoOutput()

    private var videoInput: AVCaptureDeviceInput?
    private var audioInput: AVCaptureDeviceInput?
    private var currentDevice: AVCaptureDevice?
    private var appliedSettings: AppSettings = .factoryDefaults
    private var configuredFingerprint: String = ""
    private var didConfigure = false
    private var isStarting = false

    private let consumersLock = NSLock()
    private var videoConsumers: [UUID: (CameraFrame) -> Void] = [:]
    private var audioConsumers: [UUID: (CMSampleBuffer) -> Void] = [:]

    private var frameCount = 0
    private var fpsWindowStart = Date()
    private var lastLevelPublish = Date.distantPast
    private var lastSnapshotPublish = Date.distantPast

    private var photoCompletion: ((Result<CapturedPhotoData, Error>) -> Void)?
    private var notificationObservers: [NSObjectProtocol] = []

    init(audioSession: AudioSessionManager) {
        self.audioSession = audioSession
        super.init()
        authorization = CameraAuthorizationState(AVCaptureDevice.authorizationStatus(for: .video))
        microphoneAuthorization = CameraAuthorizationState(AVCaptureDevice.authorizationStatus(for: .audio))
        registerNotifications()
        updateRotation()
        configureOutputsOnce()
    }

    deinit {
        notificationObservers.forEach { NotificationCenter.default.removeObserver($0) }
        if session.isRunning {
            session.stopRunning()
        }
    }

    // MARK: - Lifecycle

    func start() {
        guard !isStarting else { return }
        if case .running = runState { return }
        isStarting = true
        runState = .configuring
        lastError = nil

        Task { [weak self] in
            guard let self else { return }
            let videoGranted = await Self.requestAccess(for: .video)
            let micGranted = await Self.requestAccess(for: .audio)
            await MainActor.run {
                self.authorization = CameraAuthorizationState(AVCaptureDevice.authorizationStatus(for: .video))
                self.microphoneAuthorization = CameraAuthorizationState(AVCaptureDevice.authorizationStatus(for: .audio))
                if !videoGranted {
                    self.isStarting = false
                    self.runState = .failed("Camera access is off. Enable it in Settings to broadcast.")
                    return
                }
                if micGranted {
                    self.audioSession.activate(voiceProcessing: self.appliedSettings.voiceProcessing)
                }
                self.sessionQueue.async {
                    self.configureSession(initial: !self.didConfigure)
                }
            }
        }
    }

    func stop() {
        sessionQueue.async {
            if self.session.isRunning { self.session.stopRunning() }
            DispatchQueue.main.async {
                self.runState = .idle
                self.audioLevel = 0
            }
        }
    }

    /// Reconfigures only when a capture-relevant setting changed. Called for
    /// every settings update; cheap when nothing relevant changed.
    func apply(_ settings: AppSettings) {
        appliedSettings = settings.sanitized
        let fingerprint = Self.fingerprint(for: appliedSettings, suspended: audioCaptureSuspended)
        guard didConfigure, fingerprint != configuredFingerprint else { return }
        sessionQueue.async {
            self.configureSession(initial: false)
        }
    }

    func ensureMicrophoneAccess() async -> Bool {
        let granted = await Self.requestAccess(for: .audio)
        await MainActor.run {
            self.microphoneAuthorization = CameraAuthorizationState(AVCaptureDevice.authorizationStatus(for: .audio))
            if granted {
                self.audioSession.activate(voiceProcessing: self.appliedSettings.voiceProcessing)
            }
        }
        return granted
    }

    func suspendAudioCaptureForWebRTC() {
        guard !audioCaptureSuspended else { return }
        audioCaptureSuspended = true
        sessionQueue.async {
            self.setAudioCapture(enabled: false)
        }
    }

    func resumeAudioCaptureAfterWebRTC() {
        guard audioCaptureSuspended else { return }
        audioCaptureSuspended = false
        sessionQueue.async {
            if self.appliedSettings.audioEnabled {
                self.setAudioCapture(enabled: true)
            }
        }
    }

    // MARK: - Format / lens configuration

    private static func fingerprint(for settings: AppSettings, suspended: Bool) -> String {
        [
            settings.facing.rawValue,
            settings.lensUniqueID,
            settings.resolutionID.rawValue,
            String(settings.fps),
            settings.hdrMode.rawValue,
            String(settings.audioEnabled),
            String(suspended),
        ].joined(separator: "|")
    }

    private func configureSession(initial: Bool) {
        _ = initial
        let settings = appliedSettings

        guard CameraAuthorizationState(AVCaptureDevice.authorizationStatus(for: .video)).isAuthorized else {
            publishFailure("Camera access is off. Enable it in Settings to broadcast.")
            return
        }

        let devices = discoverDevices()
        let lenses = devices.map(LensDescriptor.init(device:))
        guard let device = selectDevice(for: settings, from: devices) else {
            DispatchQueue.main.async {
                self.capabilities = .unavailable
                self.runState = .unavailable("No camera hardware was detected. Use a physical iPhone; the iOS Simulator has no camera.")
                self.isStarting = false
            }
            return
        }

        currentDevice = device
        session.beginConfiguration()
        session.sessionPreset = .inputPriority

        // Swap the video input.
        if let existing = videoInput {
            session.removeInput(existing)
            videoInput = nil
        }
        do {
            let input = try AVCaptureDeviceInput(device: device)
            guard session.canAddInput(input) else {
                session.commitConfiguration()
                publishFailure("This camera cannot be added to the capture session.")
                return
            }
            session.addInput(input)
            videoInput = input
        } catch {
            session.commitConfiguration()
            publishFailure("The camera could not be opened: \(error.localizedDescription)")
            return
        }

        let formatError = configureDevice(device, settings: settings)
        configureVideoOutput()
        configurePhotoOutput(device: device)

        if settings.audioEnabled && !audioCaptureSuspended {
            configureAudioOutputsIfNeeded()
        } else {
            removeAudioCapture()
        }

        session.commitConfiguration()

        if !session.isRunning {
            session.startRunning()
        }

        let snapshot = snapshot(for: device)
        let capabilities = CameraCapabilities.make(device: device, allLenses: lenses)
        let rotation = Self.rotationDegrees()
        DispatchQueue.main.async {
            self.didConfigure = true
            self.configuredFingerprint = Self.fingerprint(for: settings, suspended: self.audioCaptureSuspended)
            self.capabilities = capabilities
            self.snapshot = snapshot
            self.usingHDR = device.isVideoHDREnabled
            self.isTorchOn = device.torchMode == .on
            self.videoRotationDegrees = rotation
            self.zoomFactor = device.videoZoomFactor
            self.exposureBias = device.exposureTargetBias
            self.isStarting = false
            self.lastError = formatError
            self.runState = .running
            self.updatePhotoOrientation()
        }
    }

    private func configureDevice(_ device: AVCaptureDevice, settings: AppSettings) -> String? {
        let wantsHDR = settings.hdrMode == .hlg
        var selectedFormat = CameraCapabilities.bestFormat(
            for: device,
            resolution: settings.resolutionID,
            fps: settings.fps,
            hdr: wantsHDR
        )
        if selectedFormat == nil {
            selectedFormat = CameraCapabilities.bestFormat(
                for: device,
                resolution: settings.resolutionID,
                fps: settings.fps,
                hdr: false
            )
        }

        // Fall back to a supported lower resolution rather than pretending the
        // selected one exists.
        if selectedFormat == nil {
            for fallback in [ResolutionID.hd1080, .hd720, .sd480] where fallback != settings.resolutionID {
                selectedFormat = CameraCapabilities.bestFormat(for: device, resolution: fallback, fps: min(settings.fps, 30), hdr: false)
                if selectedFormat != nil { break }
            }
        }
        if selectedFormat == nil {
            selectedFormat = device.activeFormat
        }
        guard let format = selectedFormat else {
            return "No video format is available for this camera."
        }

        let ranges = format.videoSupportedFrameRateRanges
        let requested = Double(settings.fps)
        let supportedFPS = ranges.contains { $0.minFrameRate <= requested && $0.maxFrameRate + 0.01 >= requested }
        let fps = supportedFPS ? requested : (ranges.map(\.maxFrameRate).max() ?? 30)

        do {
            try device.lockForConfiguration()
        } catch {
            return "Camera controls are unavailable: \(error.localizedDescription)"
        }
        defer { device.unlockForConfiguration() }

        if device.activeFormat != format {
            device.activeFormat = format
        }
        let duration = CMTime(value: 1, timescale: CMTimeScale(max(1, Int(fps.rounded()))))
        device.activeVideoMinFrameDuration = duration
        device.activeVideoMaxFrameDuration = duration

        let hdrSupported = format.isVideoHDRSupported
        if hdrSupported {
            device.automaticallyAdjustsVideoHDREnabled = false
        }

        var hdrMessage: String?
        if wantsHDR {
            if hdrSupported && format.supportedColorSpaces.contains(.HLG_BT2020) {
                device.isVideoHDREnabled = true
                device.activeColorSpace = .HLG_BT2020
            } else {
                if hdrSupported { device.isVideoHDREnabled = false }
                setStandardColorSpace(device, format: format)
                hdrMessage = "HLG HDR is not exposed by this lens/format. Capturing SDR instead."
            }
        } else {
            if hdrSupported && device.isVideoHDREnabled {
                device.isVideoHDREnabled = false
            }
            setStandardColorSpace(device, format: format)
        }

        device.videoZoomFactor = min(max(device.videoZoomFactor, device.minAvailableVideoZoomFactor), device.maxAvailableVideoZoomFactor)
        return hdrMessage
    }

    private func setStandardColorSpace(_ device: AVCaptureDevice, format: AVCaptureDevice.Format) {
        if format.supportedColorSpaces.contains(.sRGB) {
            device.activeColorSpace = .sRGB
        } else if format.supportedColorSpaces.contains(.P3_D65) {
            device.activeColorSpace = .P3_D65
        }
    }

    private func configureVideoOutput() {
        if videoOutput.delegate == nil {
            videoOutput.alwaysDiscardsLateVideoFrames = true
            videoOutput.videoSettings = [
                kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange,
            ]
            videoOutput.setSampleBufferDelegate(self, queue: videoQueue)
        }

        if !session.outputs.contains(videoOutput) && session.canAddOutput(videoOutput) {
            session.addOutput(videoOutput)
        }

        // Pick a pixel format supported by the newly selected device format.
        let available = videoOutput.availableVideoPixelFormatTypes
        let preferred: [OSType] = [
            kCVPixelFormatType_420YpCbCr8BiPlanarFullRange,
            kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
            kCVPixelFormatType_32BGRA,
        ]
        if let chosen = preferred.first(where: { available.contains($0) }) {
            videoOutput.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: chosen]
        }

        if let connection = videoOutput.connection(with: .video) {
            connection.isVideoMirrored = false
            connection.videoOrientation = captureVideoOrientation
        }
    }

    private func configurePhotoOutput(device: AVCaptureDevice) {
        if !session.outputs.contains(photoOutput) && session.canAddOutput(photoOutput) {
            session.addOutput(photoOutput)
        }
        let dimensions = device.activeFormat.supportedMaxPhotoDimensions
        if let largest = dimensions.max(by: { Int($0.width) * Int($0.height) < Int($1.width) * Int($1.height) }) {
            photoOutput.maxPhotoDimensions = largest
        }
        photoOutput.maxPhotoQualityPrioritization = .quality
        if let connection = photoOutput.connection(with: .video) {
            connection.videoOrientation = captureVideoOrientation
            connection.isVideoMirrored = false
        }
    }

    // MARK: - Audio capture

    private func configureAudioOutputsIfNeeded() {
        guard !audioCaptureSuspended,
              CameraAuthorizationState(AVCaptureDevice.authorizationStatus(for: .audio)).isAuthorized,
              let microphone = AVCaptureDevice.default(for: .audio) else { return }

        if audioInput == nil {
            if let input = try? AVCaptureDeviceInput(device: microphone), session.canAddInput(input) {
                session.addInput(input)
                audioInput = input
            }
        }

        if audioOutput.delegate == nil {
            audioOutput.audioSettings = [
                AVFormatIDKey: kAudioFormatLinearPCM,
                AVSampleRateKey: 48_000,
                AVNumberOfChannelsKey: 1,
                AVLinearPCMBitDepthKey: 32,
                AVLinearPCMIsFloatKey: true,
                AVLinearPCMIsBigEndianKey: false,
                AVLinearPCMIsNonInterleaved: false,
            ]
            audioOutput.setSampleBufferDelegate(self, queue: audioQueue)
        }
        if !session.outputs.contains(audioOutput) && session.canAddOutput(audioOutput) {
            session.addOutput(audioOutput)
        }
    }

    private func setAudioCapture(enabled: Bool) {
        session.beginConfiguration()
        if enabled {
            configureAudioOutputsIfNeeded()
        } else {
            removeAudioCapture()
        }
        session.commitConfiguration()
        let suspended = !enabled
        DispatchQueue.main.async {
            self.audioCaptureSuspended = suspended
            if suspended { self.audioLevel = 0 }
        }
    }

    private func removeAudioCapture() {
        if let audioInput {
            session.removeInput(audioInput)
            self.audioInput = nil
        }
        if session.outputs.contains(audioOutput) {
            session.removeOutput(audioOutput)
        }
    }

    // MARK: - Runtime controls

    func setFocusAndExposure(atDevicePoint point: CGPoint) {
        guard let device = currentDevice else { return }
        let clamped = CGPoint(x: min(max(point.x, 0), 1), y: min(max(point.y, 0), 1))
        do {
            try device.lockForConfiguration()
            defer { device.unlockForConfiguration() }
            if device.isFocusPointOfInterestSupported {
                device.focusPointOfInterest = clamped
                if device.isFocusModeSupported(.autoFocus) {
                    device.focusMode = .autoFocus
                } else if device.isFocusModeSupported(.continuousAutoFocus) {
                    device.focusMode = .continuousAutoFocus
                }
            }
            if device.isExposurePointOfInterestSupported {
                device.exposurePointOfInterest = clamped
                if device.isExposureModeSupported(.autoExpose) {
                    device.exposureMode = .autoExpose
                } else if device.isExposureModeSupported(.continuousAutoExposure) {
                    device.exposureMode = .continuousAutoExposure
                }
            }
            DispatchQueue.main.async {
                self.focusLocked = false
                self.exposureLocked = false
            }
        } catch {
            publishError("Focus could not be changed: \(error.localizedDescription)")
        }
    }

    func setFocusLocked(_ locked: Bool) {
        guard let device = currentDevice else { return }
        guard device.isFocusModeSupported(locked ? .locked : .continuousAutoFocus) else { return }
        do {
            try device.lockForConfiguration()
            device.focusMode = locked ? .locked : .continuousAutoFocus
            device.unlockForConfiguration()
            DispatchQueue.main.async { self.focusLocked = locked }
        } catch {
            publishError("Focus lock is unavailable: \(error.localizedDescription)")
        }
    }

    func setExposureLocked(_ locked: Bool) {
        guard let device = currentDevice else { return }
        guard device.isExposureModeSupported(locked ? .locked : .continuousAutoExposure) else { return }
        do {
            try device.lockForConfiguration()
            device.exposureMode = locked ? .locked : .continuousAutoExposure
            device.unlockForConfiguration()
            DispatchQueue.main.async { self.exposureLocked = locked }
        } catch {
            publishError("Exposure lock is unavailable: \(error.localizedDescription)")
        }
    }

    func setWhiteBalanceLocked(_ locked: Bool) {
        guard let device = currentDevice else { return }
        guard device.isWhiteBalanceModeSupported(locked ? .locked : .continuousAutoWhiteBalance) else { return }
        do {
            try device.lockForConfiguration()
            device.whiteBalanceMode = locked ? .locked : .continuousAutoWhiteBalance
            device.unlockForConfiguration()
            DispatchQueue.main.async { self.whiteBalanceLocked = locked }
        } catch {
            publishError("White balance lock is unavailable: \(error.localizedDescription)")
        }
    }

    func setExposureBias(_ value: Float) {
        guard let device = currentDevice, device.minExposureTargetBias < device.maxExposureTargetBias else { return }
        let clamped = min(max(value, device.minExposureTargetBias), device.maxExposureTargetBias)
        do {
            try device.lockForConfiguration()
            device.setExposureTargetBias(clamped)
            device.unlockForConfiguration()
            DispatchQueue.main.async { self.exposureBias = clamped }
        } catch {
            publishError("Exposure compensation is unavailable: \(error.localizedDescription)")
        }
    }

    func setZoom(_ factor: CGFloat, animated: Bool = false) {
        guard let device = currentDevice else { return }
        let clamped = min(max(factor, device.minAvailableVideoZoomFactor), device.maxAvailableVideoZoomFactor)
        do {
            try device.lockForConfiguration()
            if animated {
                device.ramp(toVideoZoomFactor: clamped, withRate: 8)
            } else {
                device.videoZoomFactor = clamped
            }
            device.unlockForConfiguration()
            DispatchQueue.main.async { self.zoomFactor = clamped }
        } catch {
            publishError("Zoom is unavailable: \(error.localizedDescription)")
        }
    }

    func setTorch(_ enabled: Bool, level: Float = 1) {
        guard let device = currentDevice, device.hasTorch, device.isTorchModeSupported(enabled ? .on : .off) else {
            return
        }
        do {
            try device.lockForConfiguration()
            if enabled {
                let clamped = min(max(level, 0.1), 1.0)
                try device.setTorchModeOn(level: clamped)
                let actual = device.torchLevel
                device.unlockForConfiguration()
                DispatchQueue.main.async {
                    self.isTorchOn = true
                    self.torchLevel = actual
                }
            } else {
                device.torchMode = .off
                device.unlockForConfiguration()
                DispatchQueue.main.async {
                    self.isTorchOn = false
                }
            }
        } catch {
            if device.isLockedForConfiguration { device.unlockForConfiguration() }
            publishError("Torch is unavailable: \(error.localizedDescription)")
        }
    }

    // MARK: - Photo capture

    func capturePhoto(completion: @escaping (Result<CapturedPhotoData, Error>) -> Void) {
        guard case .running = runState, session.isRunning else {
            completion(.failure(CamLinkError.cameraUnavailable("The camera is not running yet.")))
            return
        }
        guard !isCapturingPhoto else {
            completion(.failure(CamLinkError.cameraUnavailable("A photograph is already being captured.")))
            return
        }
        guard let device = currentDevice else {
            completion(.failure(CamLinkError.cameraUnavailable("No camera is active.")))
            return
        }

        isCapturingPhoto = true
        photoCompletion = completion
        updatePhotoOrientation()

        let settings = AVCapturePhotoSettings()
        settings.photoQualityPrioritization = .quality
        settings.flashMode = .off
        let dimensions = device.activeFormat.supportedMaxPhotoDimensions
        if let largest = dimensions.max(by: { Int($0.width) * Int($0.height) < Int($1.width) * Int($1.height) }) {
            settings.maxPhotoDimensions = largest
        }

        sessionQueue.async {
            guard self.photoOutput.connection(with: .video) != nil else {
                self.finishPhoto(.failure(CamLinkError.cameraUnavailable("The photo output is not connected.")))
                return
            }
            self.photoOutput.capturePhoto(with: settings, delegate: self)
        }
    }

    private func finishPhoto(_ result: Result<CapturedPhotoData, Error>) {
        let completion = photoCompletion
        photoCompletion = nil
        DispatchQueue.main.async {
            self.isCapturingPhoto = false
            completion?(result)
        }
    }

    // MARK: - Orientation

    private var captureVideoOrientation: AVCaptureVideoOrientation {
        switch videoRotationDegrees {
        case 0: return .landscapeRight
        case 90: return .portrait
        case 180: return .landscapeLeft
        case 270: return .portraitUpsideDown
        default: return .portrait
        }
    }

    func updateOrientation() {
        updateRotation()
        sessionQueue.async {
            if let connection = self.videoOutput.connection(with: .video) {
                connection.videoOrientation = self.captureVideoOrientation
            }
            self.updatePhotoOrientation()
        }
    }

    private func updatePhotoOrientation() {
        if let connection = photoOutput.connection(with: .video) {
            connection.videoOrientation = captureVideoOrientation
            connection.isVideoMirrored = false
        }
    }

    private func updateRotation() {
        switch UIDevice.current.orientation {
        case .portrait: videoRotationDegrees = 90
        case .portraitUpsideDown: videoRotationDegrees = 270
        case .landscapeLeft: videoRotationDegrees = 180
        case .landscapeRight: videoRotationDegrees = 0
        default: break
        }
    }

    private static func rotationDegrees() -> Int {
        switch UIDevice.current.orientation {
        case .portrait: return 90
        case .portraitUpsideDown: return 270
        case .landscapeLeft: return 180
        case .landscapeRight: return 0
        default: return 90
        }
    }

    // MARK: - Consumers

    @discardableResult
    func addVideoFrameConsumer(_ handler: @escaping (CameraFrame) -> Void) -> UUID {
        let id = UUID()
        consumersLock.lock()
        videoConsumers[id] = handler
        consumersLock.unlock()
        return id
    }

    func removeVideoFrameConsumer(_ id: UUID) {
        consumersLock.lock()
        videoConsumers.removeValue(forKey: id)
        consumersLock.unlock()
    }

    @discardableResult
    func addAudioSampleConsumer(_ handler: @escaping (CMSampleBuffer) -> Void) -> UUID {
        let id = UUID()
        consumersLock.lock()
        audioConsumers[id] = handler
        consumersLock.unlock()
        return id
    }

    func removeAudioSampleConsumer(_ id: UUID) {
        consumersLock.lock()
        audioConsumers.removeValue(forKey: id)
        consumersLock.unlock()
    }

    // MARK: - Discovery

    private func discoverDevices() -> [AVCaptureDevice] {
        var types: [AVCaptureDevice.DeviceType] = [
            .builtInUltraWideCamera,
            .builtInWideAngleCamera,
            .builtInTelephotoCamera,
        ]
        if #available(iOS 13.0, *) {
            types.append(contentsOf: [.builtInDualCamera, .builtInDualWideCamera, .builtInTripleCamera])
        }
        types.append(.builtInTrueDepthCamera)
        let discovery = AVCaptureDevice.DiscoverySession(
            deviceTypes: types,
            mediaType: .video,
            position: .unspecified
        )
        let devices = discovery.devices.filter { $0.position == .back || $0.position == .front }
        return devices.sorted { lhs, rhs in
            if lhs.position != rhs.position { return lhs.position.rawValue < rhs.position.rawValue }
            return rank(lhs.deviceType) < rank(rhs.deviceType)
        }
    }

    private func rank(_ type: AVCaptureDevice.DeviceType) -> Int {
        switch type {
        case .builtInUltraWideCamera: return 0
        case .builtInWideAngleCamera: return 1
        case .builtInTelephotoCamera: return 2
        case .builtInDualCamera: return 3
        case .builtInDualWideCamera: return 4
        case .builtInTripleCamera: return 5
        case .builtInTrueDepthCamera: return 6
        default: return 7
        }
    }

    private func selectDevice(for settings: AppSettings, from devices: [AVCaptureDevice]) -> AVCaptureDevice? {
        let position: AVCaptureDevice.Position = settings.facing == .front ? .front : .back

        if !settings.lensUniqueID.isEmpty,
           let match = devices.first(where: { $0.uniqueID == settings.lensUniqueID && $0.position == position }) {
            return match
        }

        if let wide = devices.first(where: { $0.position == position && $0.deviceType == .builtInWideAngleCamera }) {
            return wide
        }
        if let candidate = devices.first(where: { $0.position == position }) {
            return candidate
        }
        return AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position)
            ?? AVCaptureDevice.default(for: .video)
    }

    private func snapshot(for device: AVCaptureDevice) -> CameraSnapshot {
        let dimensions = CMVideoFormatDescriptionGetDimensions(device.activeFormat.formatDescription)
        let duration = device.activeVideoMinFrameDuration
        let fps = duration.seconds > 0 && duration.seconds.isFinite ? 1 / duration.seconds : 0
        return CameraSnapshot(
            width: Int(dimensions.width),
            height: Int(dimensions.height),
            measuredFPS: fps,
            lensName: device.localizedName,
            colorSpace: CameraCapabilities.displayName(for: device.activeColorSpace),
            isHDR: device.isVideoHDREnabled,
            iso: device.iso,
            shutterSeconds: device.exposureDuration.seconds
        )
    }

    // MARK: - Notifications

    private func registerNotifications() {
        let center = NotificationCenter.default
        let sessionObject = session
        notificationObservers.append(center.addObserver(
            forName: .AVCaptureSessionWasInterrupted,
            object: sessionObject,
            queue: .main
        ) { [weak self] notification in
            let raw = notification.userInfo?[AVCaptureSessionInterruptionReasonKey] as? Int
            let reason = raw.flatMap { AVCaptureSession.InterruptionReason(rawValue: $0) }.map(Self.describe(interruption:)) ?? "Camera interrupted."
            self?.runState = .interrupted(reason)
        })
        notificationObservers.append(center.addObserver(
            forName: .AVCaptureSessionInterruptionEnded,
            object: sessionObject,
            queue: .main
        ) { [weak self] _ in
            guard let self else { return }
            self.sessionQueue.async {
                if !self.session.isRunning { self.session.startRunning() }
                DispatchQueue.main.async {
                    if case .running = self.runState { return }
                    self.runState = .running
                    self.lastError = nil
                }
            }
        })
        notificationObservers.append(center.addObserver(
            forName: .AVCaptureSessionRuntimeError,
            object: sessionObject,
            queue: .main
        ) { [weak self] notification in
            guard let self else { return }
            let error = notification.userInfo?[AVCaptureSessionErrorKey] as? NSError
            if error?.code == AVError.Code.mediaServicesWereReset.rawValue {
                self.lastError = "Media services reset. Rebuilding the camera pipeline."
                self.sessionQueue.async {
                    self.didConfigure = false
                    self.configureSession(initial: true)
                }
            } else {
                self.runState = .failed(error?.localizedDescription ?? "The capture session stopped unexpectedly.")
            }
        })
        notificationObservers.append(center.addObserver(
            forName: UIDevice.orientationDidChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.updateOrientation()
        })
    }

    private static func describe(interruption reason: AVCaptureSession.InterruptionReason) -> String {
        switch reason {
        case .videoDeviceNotAvailableInBackground:
            return "The camera stops while CamLink is in the background."
        case .audioDeviceInUseByAnotherClient:
            return "Another app is using the microphone."
        case .videoDeviceInUseByAnotherClient:
            return "Another app is using the camera."
        case .videoDeviceNotAvailableWithMultipleForegroundApps:
            return "The camera is unavailable while another app is on screen."
        case .videoDeviceNotAvailableDueToSystemPressure:
            return "The camera stopped because the device is under thermal or system pressure."
        @unknown default:
            return "Camera interrupted."
        }
    }

    private func configureOutputsOnce() {
        videoOutput.setSampleBufferDelegate(self, queue: videoQueue)
        videoOutput.alwaysDiscardsLateVideoFrames = true
        audioOutput.setSampleBufferDelegate(self, queue: audioQueue)
    }

    // MARK: - Publication helpers

    private func publishFailure(_ message: String) {
        DispatchQueue.main.async {
            self.lastError = message
            self.runState = .failed(message)
            self.isStarting = false
        }
    }

    private func publishError(_ message: String) {
        DispatchQueue.main.async {
            self.lastError = message
        }
    }

    private static func requestAccess(for mediaType: AVMediaType) async -> Bool {
        switch AVCaptureDevice.authorizationStatus(for: mediaType) {
        case .authorized:
            return true
        case .notDetermined:
            return await withCheckedContinuation { continuation in
                AVCaptureDevice.requestAccess(for: mediaType) { granted in
                    continuation.resume(returning: granted)
                }
            }
        default:
            return false
        }
    }
}

// MARK: - Video frames

extension CameraEngine: AVCaptureVideoDataOutputSampleBufferDelegate, AVCaptureAudioDataOutputSampleBufferDelegate {
    func captureOutput(
        _ output: AVCaptureOutput,
        didOutput sampleBuffer: CMSampleBuffer,
        from connection: AVCaptureConnection
    ) {
        if output === videoOutput {
            handleVideoSample(sampleBuffer)
        } else if output === audioOutput {
            handleAudioSample(sampleBuffer)
        }
    }

    private func handleVideoSample(_ sampleBuffer: CMSampleBuffer) {
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
        let seconds = CMTimeGetSeconds(pts)
        let timestampNs = seconds.isFinite ? Int64(seconds * 1_000_000_000) : Int64(Date().timeIntervalSince1970 * 1_000_000_000)
        let frame = CameraFrame(
            sampleBuffer: sampleBuffer,
            rotationDegrees: videoRotationDegrees,
            timestampNs: timestampNs
        )

        consumersLock.lock()
        let consumers = Array(videoConsumers.values)
        consumersLock.unlock()
        for consumer in consumers {
            consumer(frame)
        }

        frameCount += 1
        let now = Date()
        if now.timeIntervalSince(fpsWindowStart) >= 1.0 {
            let measured = Double(frameCount) / now.timeIntervalSince(fpsWindowStart)
            frameCount = 0
            fpsWindowStart = now
            if now.timeIntervalSince(lastSnapshotPublish) >= 1.0 {
                lastSnapshotPublish = now
                let dimensions: CMVideoDimensions
                if let format = CMSampleBufferGetFormatDescription(sampleBuffer) {
                    dimensions = CMVideoFormatDescriptionGetDimensions(format)
                } else {
                    dimensions = CMVideoDimensions(width: 0, height: 0)
                }
                let device = currentDevice
                let iso = device?.iso ?? 0
                let shutter = device?.exposureDuration.seconds ?? 0
                DispatchQueue.main.async {
                    self.snapshot.width = Int(dimensions.width)
                    self.snapshot.height = Int(dimensions.height)
                    self.snapshot.measuredFPS = measured
                    self.snapshot.iso = iso
                    self.snapshot.shutterSeconds = shutter
                    self.snapshot.isHDR = device?.isVideoHDREnabled ?? false
                }
            }
        }

        _ = pixelBuffer
    }

    private func handleAudioSample(_ sampleBuffer: CMSampleBuffer) {
        let level = Self.rmsLevel(of: sampleBuffer)
        let now = Date()
        if now.timeIntervalSince(lastLevelPublish) >= 0.08 {
            lastLevelPublish = now
            DispatchQueue.main.async {
                self.audioLevel = level
            }
        }

        consumersLock.lock()
        let consumers = Array(audioConsumers.values)
        consumersLock.unlock()
        for consumer in consumers {
            consumer(sampleBuffer)
        }
    }

    private static func rmsLevel(of sampleBuffer: CMSampleBuffer) -> Float {
        var blockBuffer: CMBlockBuffer?
        var audioBufferList = AudioBufferList()
        let status = CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(
            sampleBuffer,
            bufferListSizeNeededOut: nil,
            bufferListOut: &audioBufferList,
            bufferListSize: MemoryLayout<AudioBufferList>.size,
            blockBufferAllocator: nil,
            blockBufferMemoryAllocator: nil,
            flags: kCMSampleBufferFlag_AudioBufferList_Assure16ByteAlignment,
            blockBufferOut: &blockBuffer
        )
        guard status == noErr else { return 0 }
        let buffers = UnsafeMutableAudioBufferListPointer(&audioBufferList)
        var sum: Double = 0
        var sampleCount = 0
        for buffer in buffers {
            guard let data = buffer.mData else { continue }
            let count = Int(buffer.mDataByteSize) / MemoryLayout<Float>.size
            let pointer = data.assumingMemoryBound(to: Float.self)
            for index in 0..<count {
                let sample = Double(pointer[index])
                sum += sample * sample
            }
            sampleCount += count
        }
        guard sampleCount > 0 else { return 0 }
        let rms = sqrt(sum / Double(sampleCount))
        // Map a quiet-to-loud microphone range onto 0...1 with a gentle curve.
        let normalized = min(1, max(0, (20 * log10(max(rms, 0.000_01)) + 60) / 60))
        return Float(normalized)
    }
}

// MARK: - Photos

extension CameraEngine: AVCapturePhotoCaptureDelegate {
    func photoOutput(
        _ output: AVCapturePhotoOutput,
        didFinishProcessingPhoto photo: AVCapturePhoto,
        error: Error?
    ) {
        if let error {
            finishPhoto(.failure(error))
            return
        }
        guard let data = photo.fileDataRepresentation() else {
            finishPhoto(.failure(CamLinkError.cameraUnavailable("The photo could not be encoded.")))
            return
        }
        let dimensions = photo.resolvedSettings.photoDimensions
        finishPhoto(.success(CapturedPhotoData(
            data: data,
            pixelWidth: Int(dimensions.width),
            pixelHeight: Int(dimensions.height),
            createdAt: Date(),
            lensName: currentDevice?.localizedName ?? "Camera",
            isHDR: currentDevice?.isVideoHDREnabled ?? false
        )))
    }

    func photoOutput(
        _ output: AVCapturePhotoOutput,
        didFinishCaptureFor resolvedSettings: AVCaptureResolvedPhotoSettings,
        error: Error?
    ) {
        if let error, photoCompletion != nil {
            finishPhoto(.failure(error))
        }
    }
}
