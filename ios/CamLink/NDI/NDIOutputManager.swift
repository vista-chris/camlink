import Foundation
import AVFoundation
import Combine

/// Bridges the compile-time NDI adapter. Without the official NDI SDK this
/// class reports unavailable and never pretends to send.
final class NDIOutputManager: ObservableObject {
    @Published private(set) var isAvailable: Bool = false
    @Published private(set) var isRunning: Bool = false
    @Published private(set) var statusText: String = "NDI SDK not linked"
    @Published private(set) var unavailableReason: String = ""
    @Published private(set) var lastError: String?
    @Published private(set) var audioState: String = "Idle"

    private let sender: PSNDISender
    private weak var camera: CameraEngine
    private let sendQueue = DispatchQueue(label: "studio.camlink.ndi.send", qos: .userInitiated)
    private var videoConsumer: UUID?
    private var audioConsumer: UUID?
    private var webRTCActive = false
    private var desiredEnabled = false

    init(camera: CameraEngine) {
        self.camera = camera
        self.sender = PSNDISender()
        self.isAvailable = sender.isAvailable
        self.unavailableReason = sender.unavailableReason
        self.statusText = sender.isAvailable ? "Ready" : "Unavailable in this build"
        if !sender.isAvailable {
            self.statusText = sender.unavailableReason.isEmpty ? "NDI SDK not linked" : sender.unavailableReason
        }
    }

    func setEnabled(_ enabled: Bool) {
        desiredEnabled = enabled
        guard enabled else {
            stop()
            return
        }
        guard sender.isAvailable else {
            statusText = sender.unavailableReason
            return
        }
        guard !isRunning else { return }
        start()
    }

    func setWebRTCActive(_ active: Bool) {
        webRTCActive = active
        audioState = active && isRunning ? "WebRTC owns microphone" : (isRunning ? "AVCapture audio" : "Idle")
        if isRunning && active {
            // The microphone can only be captured by one pipeline. NDI sends
            // video while WebRTC owns audio; the UI states this plainly.
            detachAudioConsumer()
        } else if isRunning && !active && desiredEnabled {
            attachAudioConsumerIfPossible()
        }
    }

    func stop() {
        if let camera, let videoConsumer {
            camera.removeVideoFrameConsumer(videoConsumer)
        }
        if let camera, let audioConsumer {
            camera.removeAudioSampleConsumer(audioConsumer)
        }
        videoConsumer = nil
        audioConsumer = nil
        sender.stop()
        isRunning = false
        statusText = sender.isAvailable ? "Stopped" : sender.unavailableReason
        audioState = "Idle"
    }

    private func start() {
        do {
            try sender.start(withName: "CamLink Camera")
            isRunning = true
            statusText = "Sending NDI"
            lastError = nil
            attachVideoConsumer()
            if !webRTCActive {
                attachAudioConsumerIfPossible()
            }
        } catch {
            isRunning = false
            lastError = error.localizedDescription
            statusText = "NDI failed to start"
        }
    }

    private func attachVideoConsumer() {
        guard let camera, videoConsumer == nil else { return }
        videoConsumer = camera.addVideoFrameConsumer { [weak self] frame in
            self?.sendQueue.async {
                self?.sendVideo(frame)
            }
        }
    }

    private func attachAudioConsumerIfPossible() {
        guard !webRTCActive, let camera, audioConsumer == nil else {
            audioState = webRTCActive ? "WebRTC owns microphone" : "No audio"
            return
        }
        audioConsumer = camera.addAudioSampleConsumer { [weak self] sampleBuffer in
            self?.sendQueue.async {
                self?.sender.sendAudioSampleBuffer(sampleBuffer)
            }
        }
        audioState = "AVCapture audio"
    }

    private func detachAudioConsumer() {
        if let camera, let audioConsumer {
            camera.removeAudioSampleConsumer(audioConsumer)
        }
        audioConsumer = nil
        audioState = "WebRTC owns microphone"
    }

    private func sendVideo(_ frame: CameraFrame) {
        guard isRunning else { return }
        let duration = CMSampleBufferGetDuration(frame.sampleBuffer)
        let fps = duration.isValid && duration.seconds > 0 ? 1 / duration.seconds : 30
        sender.sendVideoPixelBuffer(
            CMSampleBufferGetImageBuffer(frame.sampleBuffer),
            timecode: frame.timestampNs / 100,
            frameRateNumerator: Int32(max(1, fps.rounded())),
            frameRateDenominator: 1
        )
    }
}
