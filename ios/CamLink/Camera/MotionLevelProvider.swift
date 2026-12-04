import CoreMotion
import Foundation
import Combine

/// Device-motion horizon used by the viewfinder level. CoreMotion device
/// motion does not require a privacy prompt.
final class MotionLevelProvider: ObservableObject {
    @Published private(set) var rollDegrees: Double = 0
    @Published private(set) var pitchDegrees: Double = 0
    @Published private(set) var isAvailable: Bool = false
    @Published private(set) var isRunning: Bool = false

    private let manager = CMMotionManager()

    init() {
        isAvailable = manager.isDeviceMotionAvailable
    }

    func start() {
        guard isAvailable, !manager.isDeviceMotionActive else { return }
        manager.deviceMotionUpdateInterval = 1.0 / 30.0
        manager.startDeviceMotionUpdates(to: .main) { [weak self] motion, _ in
            guard let self, let motion else { return }
            let roll = motion.attitude.roll * 180 / .pi
            let pitch = motion.attitude.pitch * 180 / .pi
            self.rollDegrees = roll
            self.pitchDegrees = pitch
            self.isRunning = true
        }
    }

    func stop() {
        manager.stopDeviceMotionUpdates()
        isRunning = false
    }

    deinit {
        manager.stopDeviceMotionUpdates()
    }
}
