import Foundation
import Combine

@MainActor
final class SettingsStore: ObservableObject {
    @Published private(set) var settings: AppSettings

    private let defaults: UserDefaults
    private let storageKey = "camlink.ios.settings.v1"

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        if let data = defaults.data(forKey: storageKey),
           let decoded = try? JSONDecoder().decode(AppSettings.self, from: data) {
            self.settings = decoded.sanitized
        } else {
            self.settings = .factoryDefaults
        }
    }

    func patch(_ mutate: (inout AppSettings) -> Void) {
        var next = settings
        mutate(&next)
        next = next.sanitized
        guard next != settings else { return }
        settings = next
        persist()
    }

    func replace(with value: AppSettings) {
        let next = value.sanitized
        guard next != settings else { return }
        settings = next
        persist()
    }

    func reset() {
        settings = .factoryDefaults
        persist()
    }

    private func persist() {
        guard let data = try? JSONEncoder().encode(settings) else { return }
        defaults.set(data, forKey: storageKey)
    }
}
