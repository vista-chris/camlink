import Foundation
import UIKit
import Combine

/// Battery, thermal and low-power facts surfaced in the viewfinder and
/// broadcast state. These are real system readings, not estimates.
final class DeviceMonitor: ObservableObject {
    @Published private(set) var batteryLevel: Float = -1
    @Published private(set) var batteryState: UIDevice.BatteryState = .unknown
    @Published private(set) var thermalState: ProcessInfo.ThermalState = .nominal
    @Published private(set) var lowPowerModeEnabled: Bool = ProcessInfo.processInfo.isLowPowerModeEnabled

    private var observers: [NSObjectProtocol] = []

    init() {
        UIDevice.current.isBatteryMonitoringEnabled = true
        batteryLevel = UIDevice.current.batteryLevel
        batteryState = UIDevice.current.batteryState
        thermalState = ProcessInfo.processInfo.thermalState
        lowPowerModeEnabled = ProcessInfo.processInfo.isLowPowerModeEnabled

        let center = NotificationCenter.default
        observers.append(center.addObserver(
            forName: UIDevice.batteryLevelDidChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.batteryLevel = UIDevice.current.batteryLevel
        })
        observers.append(center.addObserver(
            forName: UIDevice.batteryStateDidChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.batteryState = UIDevice.current.batteryState
        })
        observers.append(center.addObserver(
            forName: ProcessInfo.thermalStateDidChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.thermalState = ProcessInfo.processInfo.thermalState
        })
        observers.append(center.addObserver(
            forName: .NSProcessInfoPowerStateDidChange,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.lowPowerModeEnabled = ProcessInfo.processInfo.isLowPowerModeEnabled
        })
    }

    deinit {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
        UIDevice.current.isBatteryMonitoringEnabled = false
    }

    var batteryPercent: Int? {
        guard batteryLevel >= 0 else { return nil }
        return Int((batteryLevel * 100).rounded())
    }

    var thermalLabel: String {
        switch thermalState {
        case .nominal: return "Nominal"
        case .fair: return "Fair"
        case .serious: return "Serious"
        case .critical: return "Critical"
        @unknown default: return "Unknown"
        }
    }

    var thermalWireValue: String {
        switch thermalState {
        case .nominal: return "nominal"
        case .fair: return "fair"
        case .serious: return "serious"
        case .critical: return "critical"
        @unknown default: return "nominal"
        }
    }
}
