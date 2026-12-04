import Foundation
import Combine

@MainActor
final class PresetStore: ObservableObject {
    @Published private(set) var presets: [CameraPreset]

    let builtIns: [CameraPreset]
    private let defaults: UserDefaults
    private let storageKey = "camlink.ios.presets.v1"

    init(settings: AppSettings, defaults: UserDefaults = .standard) {
        self.defaults = defaults
        let builtIns = CameraPreset.builtIns(from: settings)
        self.builtIns = builtIns
        let custom = Self.loadCustom(defaults: defaults)
        self.presets = builtIns + custom
    }

    private static func loadCustom(defaults: UserDefaults) -> [CameraPreset] {
        guard let data = defaults.data(forKey: "camlink.ios.presets.v1"),
              let decoded = try? JSONDecoder().decode([CameraPreset].self, from: data) else {
            return []
        }
        return decoded.filter { !$0.isBuiltIn }
    }

    func add(name: String, description: String, icon: PresetIcon, snapshot: PresetSnapshot) -> CameraPreset {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanDescription = description.trimmingCharacters(in: .whitespacesAndNewlines)
        let preset = CameraPreset(
            id: "custom-\(UUID().uuidString)",
            name: cleanName.isEmpty ? "My preset" : String(cleanName.prefix(48)),
            description: cleanDescription.isEmpty ? "Custom CamLink look." : String(cleanDescription.prefix(140)),
            icon: icon,
            snapshot: snapshot,
            createdAt: Date(),
            isBuiltIn: false
        )
        presets.append(preset)
        persistCustom()
        return preset
    }

    func update(_ preset: CameraPreset) {
        guard !preset.isBuiltIn, let index = presets.firstIndex(where: { $0.id == preset.id }) else { return }
        var updated = preset
        updated.isBuiltIn = false
        presets[index] = updated
        persistCustom()
    }

    func updateSnapshot(of preset: CameraPreset, with snapshot: PresetSnapshot) {
        guard !preset.isBuiltIn else { return }
        var updated = preset
        updated.snapshot = snapshot
        update(updated)
    }

    func duplicate(_ preset: CameraPreset) -> CameraPreset {
        let copy = CameraPreset(
            id: "custom-\(UUID().uuidString)",
            name: "\(preset.name) copy",
            description: preset.description,
            icon: preset.icon,
            snapshot: preset.snapshot,
            createdAt: Date(),
            isBuiltIn: false
        )
        presets.append(copy)
        persistCustom()
        return copy
    }

    func delete(_ preset: CameraPreset) {
        guard !preset.isBuiltIn else { return }
        presets.removeAll { $0.id == preset.id && !$0.isBuiltIn }
        persistCustom()
    }

    func resetCustomPresets() {
        presets = builtIns
        defaults.removeObject(forKey: storageKey)
    }

    private func persistCustom() {
        let custom = presets.filter { !$0.isBuiltIn }
        guard let data = try? JSONEncoder().encode(custom) else { return }
        defaults.set(data, forKey: storageKey)
    }
}
