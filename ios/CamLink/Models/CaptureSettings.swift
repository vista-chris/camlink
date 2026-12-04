import Foundation

// MARK: - Capture enums

enum CameraFacing: String, Codable, CaseIterable, Hashable, Identifiable {
    case back
    case front

    var id: String { rawValue }
    var label: String { self == .back ? "Rear" : "Front" }
}

enum ResolutionID: String, Codable, CaseIterable, Hashable, Identifiable {
    case sd480 = "480p"
    case hd720 = "720p"
    case hd1080 = "1080p"
    case qhd1440 = "1440p"
    case uhd2160 = "2160p"

    var id: String { rawValue }

    var width: Int {
        switch self {
        case .sd480: return 640
        case .hd720: return 1280
        case .hd1080: return 1920
        case .qhd1440: return 2560
        case .uhd2160: return 3840
        }
    }

    var height: Int {
        switch self {
        case .sd480: return 480
        case .hd720: return 720
        case .hd1080: return 1080
        case .qhd1440: return 1440
        case .uhd2160: return 2160
        }
    }

    var label: String {
        switch self {
        case .sd480: return "480p"
        case .hd720: return "HD 720p"
        case .hd1080: return "Full HD 1080p"
        case .qhd1440: return "2K 1440p"
        case .uhd2160: return "4K 2160p"
        }
    }

    var shortLabel: String {
        switch self {
        case .sd480: return "480p"
        case .hd720: return "720p"
        case .hd1080: return "1080p"
        case .qhd1440: return "1440p"
        case .uhd2160: return "2160p"
        }
    }

    var note: String {
        switch self {
        case .sd480: return "Low bandwidth"
        case .hd720: return "Reliable"
        case .hd1080: return "Recommended"
        case .qhd1440: return "High detail"
        case .uhd2160: return "Studio / heavy"
        }
    }

    var defaultBitrateKbps: Int {
        switch self {
        case .sd480: return 1200
        case .hd720: return 3500
        case .hd1080: return 6000
        case .qhd1440: return 9000
        case .uhd2160: return 16000
        }
    }

    var aspectRatio: Double { Double(width) / Double(height) }
}

enum GridMode: String, Codable, CaseIterable, Hashable, Identifiable {
    case off
    case thirds
    case crosshair

    var id: String { rawValue }
    var label: String { rawValue.capitalized }
}

enum HDRMode: String, Codable, CaseIterable, Hashable, Identifiable {
    case standard
    case hlg

    var id: String { rawValue }
    var label: String {
        switch self {
        case .standard: return "Standard (SDR)"
        case .hlg: return "HLG HDR"
        }
    }
}

enum MonitorLUT: String, Codable, CaseIterable, Hashable, Identifiable {
    case off
    case filmic
    case warm

    var id: String { rawValue }
    var label: String {
        switch self {
        case .off: return "Off"
        case .filmic: return "Filmic contrast"
        case .warm: return "Warm highlight"
        }
    }
}

enum FrameRateOption {
    static let all: [Int] = [24, 25, 30, 50, 60]
}

// MARK: - Settings

struct AppSettings: Codable, Equatable {
    var serverURL: String
    var displayName: String
    var visibility: SessionVisibility
    var password: String
    var maxViewers: Int

    var facing: CameraFacing
    var lensUniqueID: String
    var resolutionID: ResolutionID
    var fps: Int
    var bitrateKbps: Int
    var hdrMode: HDRMode

    var audioEnabled: Bool
    var voiceProcessing: Bool
    var mirrorFrontPreview: Bool
    var grid: GridMode
    var safeArea: Bool
    var level: Bool
    var monitorLUT: MonitorLUT

    var autoReconnect: Bool
    var thermalGuard: Bool
    var saveToPhotos: Bool
    var hdmiAspectFill: Bool
    var ndiEnabled: Bool

    static let factoryDefaults = AppSettings(
        serverURL: "http://127.0.0.1:8787",
        displayName: "CamLink Camera",
        visibility: .publicStream,
        password: "",
        maxViewers: 4,
        facing: .back,
        lensUniqueID: "",
        resolutionID: .hd1080,
        fps: 30,
        bitrateKbps: 6000,
        hdrMode: .standard,
        audioEnabled: true,
        voiceProcessing: true,
        mirrorFrontPreview: false,
        grid: .thirds,
        safeArea: false,
        level: false,
        monitorLUT: .off,
        autoReconnect: true,
        thermalGuard: true,
        saveToPhotos: true,
        hdmiAspectFill: false,
        ndiEnabled: false
    )

    init(
        serverURL: String,
        displayName: String,
        visibility: SessionVisibility,
        password: String,
        maxViewers: Int,
        facing: CameraFacing,
        lensUniqueID: String,
        resolutionID: ResolutionID,
        fps: Int,
        bitrateKbps: Int,
        hdrMode: HDRMode,
        audioEnabled: Bool,
        voiceProcessing: Bool,
        mirrorFrontPreview: Bool,
        grid: GridMode,
        safeArea: Bool,
        level: Bool,
        monitorLUT: MonitorLUT,
        autoReconnect: Bool,
        thermalGuard: Bool,
        saveToPhotos: Bool,
        hdmiAspectFill: Bool,
        ndiEnabled: Bool
    ) {
        self.serverURL = serverURL
        self.displayName = displayName
        self.visibility = visibility
        self.password = password
        self.maxViewers = maxViewers
        self.facing = facing
        self.lensUniqueID = lensUniqueID
        self.resolutionID = resolutionID
        self.fps = fps
        self.bitrateKbps = bitrateKbps
        self.hdrMode = hdrMode
        self.audioEnabled = audioEnabled
        self.voiceProcessing = voiceProcessing
        self.mirrorFrontPreview = mirrorFrontPreview
        self.grid = grid
        self.safeArea = safeArea
        self.level = level
        self.monitorLUT = monitorLUT
        self.autoReconnect = autoReconnect
        self.thermalGuard = thermalGuard
        self.saveToPhotos = saveToPhotos
        self.hdmiAspectFill = hdmiAspectFill
        self.ndiEnabled = ndiEnabled
    }

    private enum CodingKeys: String, CodingKey {
        case serverURL, displayName, visibility, password, maxViewers
        case facing, lensUniqueID, resolutionID, fps, bitrateKbps, hdrMode
        case audioEnabled, voiceProcessing, mirrorFrontPreview, grid, safeArea, level, monitorLUT
        case autoReconnect, thermalGuard, saveToPhotos, hdmiAspectFill, ndiEnabled
    }

    init(from decoder: Decoder) throws {
        let fallback = AppSettings.factoryDefaults
        let container = try decoder.container(keyedBy: CodingKeys.self)
        serverURL = try container.decodeIfPresent(String.self, forKey: .serverURL) ?? fallback.serverURL
        displayName = try container.decodeIfPresent(String.self, forKey: .displayName) ?? fallback.displayName
        visibility = try container.decodeIfPresent(SessionVisibility.self, forKey: .visibility) ?? fallback.visibility
        password = try container.decodeIfPresent(String.self, forKey: .password) ?? fallback.password
        maxViewers = try container.decodeIfPresent(Int.self, forKey: .maxViewers) ?? fallback.maxViewers
        facing = try container.decodeIfPresent(CameraFacing.self, forKey: .facing) ?? fallback.facing
        lensUniqueID = try container.decodeIfPresent(String.self, forKey: .lensUniqueID) ?? fallback.lensUniqueID
        resolutionID = try container.decodeIfPresent(ResolutionID.self, forKey: .resolutionID) ?? fallback.resolutionID
        fps = try container.decodeIfPresent(Int.self, forKey: .fps) ?? fallback.fps
        bitrateKbps = try container.decodeIfPresent(Int.self, forKey: .bitrateKbps) ?? fallback.bitrateKbps
        hdrMode = try container.decodeIfPresent(HDRMode.self, forKey: .hdrMode) ?? fallback.hdrMode
        audioEnabled = try container.decodeIfPresent(Bool.self, forKey: .audioEnabled) ?? fallback.audioEnabled
        voiceProcessing = try container.decodeIfPresent(Bool.self, forKey: .voiceProcessing) ?? fallback.voiceProcessing
        mirrorFrontPreview = try container.decodeIfPresent(Bool.self, forKey: .mirrorFrontPreview) ?? fallback.mirrorFrontPreview
        grid = try container.decodeIfPresent(GridMode.self, forKey: .grid) ?? fallback.grid
        safeArea = try container.decodeIfPresent(Bool.self, forKey: .safeArea) ?? fallback.safeArea
        level = try container.decodeIfPresent(Bool.self, forKey: .level) ?? fallback.level
        monitorLUT = try container.decodeIfPresent(MonitorLUT.self, forKey: .monitorLUT) ?? fallback.monitorLUT
        autoReconnect = try container.decodeIfPresent(Bool.self, forKey: .autoReconnect) ?? fallback.autoReconnect
        thermalGuard = try container.decodeIfPresent(Bool.self, forKey: .thermalGuard) ?? fallback.thermalGuard
        saveToPhotos = try container.decodeIfPresent(Bool.self, forKey: .saveToPhotos) ?? fallback.saveToPhotos
        hdmiAspectFill = try container.decodeIfPresent(Bool.self, forKey: .hdmiAspectFill) ?? fallback.hdmiAspectFill
        ndiEnabled = try container.decodeIfPresent(Bool.self, forKey: .ndiEnabled) ?? fallback.ndiEnabled
    }

    var sanitized: AppSettings {
        var value = self
        value.maxViewers = min(12, max(1, value.maxViewers))
        value.fps = FrameRateOption.all.contains(value.fps) ? value.fps : 30
        value.bitrateKbps = min(25_000, max(500, value.bitrateKbps))
        value.displayName = String(value.displayName.trimmingCharacters(in: .whitespacesAndNewlines).prefix(60))
        if value.displayName.isEmpty { value.displayName = "CamLink Camera" }
        value.serverURL = value.serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
        if value.visibility == .publicStream { value.password = "" }
        return value
    }

    var createRequest: CreateSessionRequest {
        let clean = sanitized
        return CreateSessionRequest(
            displayName: clean.displayName,
            visibility: clean.visibility,
            password: clean.visibility == .privateStream ? clean.password : nil,
            maxViewers: clean.maxViewers,
            expiresInMinutes: 480
        )
    }

    var fpsLabel: String { "\(fps) fps" }
    var resolutionLabel: String { resolutionID.shortLabel }
}

// MARK: - Presets

enum PresetIcon: String, Codable, CaseIterable, Hashable, Identifiable {
    case radio
    case users
    case mic
    case sun
    case film
    case camera
    case sparkles

    var id: String { rawValue }

    var systemImage: String {
        switch self {
        case .radio: return "dot.radiowaves.left.and.right"
        case .users: return "person.2"
        case .mic: return "mic"
        case .sun: return "sun.max"
        case .film: return "film"
        case .camera: return "camera"
        case .sparkles: return "sparkles"
        }
    }
}

struct PresetSnapshot: Codable, Equatable {
    var resolutionID: ResolutionID
    var fps: Int
    var bitrateKbps: Int
    var grid: GridMode
    var safeArea: Bool
    var level: Bool
    var mirrorFrontPreview: Bool
    var hdrMode: HDRMode
    var monitorLUT: MonitorLUT
    var audioEnabled: Bool
    var voiceProcessing: Bool
    var maxViewers: Int
    var visibility: SessionVisibility

    init(settings: AppSettings) {
        resolutionID = settings.resolutionID
        fps = settings.fps
        bitrateKbps = settings.bitrateKbps
        grid = settings.grid
        safeArea = settings.safeArea
        level = settings.level
        mirrorFrontPreview = settings.mirrorFrontPreview
        hdrMode = settings.hdrMode
        monitorLUT = settings.monitorLUT
        audioEnabled = settings.audioEnabled
        voiceProcessing = settings.voiceProcessing
        maxViewers = settings.maxViewers
        visibility = settings.visibility
    }

    func apply(to settings: inout AppSettings) {
        settings.resolutionID = resolutionID
        settings.fps = fps
        settings.bitrateKbps = bitrateKbps
        settings.grid = grid
        settings.safeArea = safeArea
        settings.level = level
        settings.mirrorFrontPreview = mirrorFrontPreview
        settings.hdrMode = hdrMode
        settings.monitorLUT = monitorLUT
        settings.audioEnabled = audioEnabled
        settings.voiceProcessing = voiceProcessing
        settings.maxViewers = maxViewers
        settings.visibility = visibility
    }
}

struct CameraPreset: Codable, Equatable, Identifiable {
    var id: String
    var name: String
    var description: String
    var icon: PresetIcon
    var snapshot: PresetSnapshot
    var createdAt: Date
    var isBuiltIn: Bool

    init(
        id: String,
        name: String,
        description: String,
        icon: PresetIcon,
        snapshot: PresetSnapshot,
        createdAt: Date = Date(),
        isBuiltIn: Bool = false
    ) {
        self.id = id
        self.name = name
        self.description = description
        self.icon = icon
        self.snapshot = snapshot
        self.createdAt = createdAt
        self.isBuiltIn = isBuiltIn
    }

    static func builtIns(from defaults: AppSettings) -> [CameraPreset] {
        func make(
            _ id: String,
            _ name: String,
            _ description: String,
            _ icon: PresetIcon,
            apply: (inout AppSettings) -> Void
        ) -> CameraPreset {
            var settings = defaults
            apply(&settings)
            settings = settings.sanitized
            return CameraPreset(
                id: "builtin-\(id)",
                name: name,
                description: description,
                icon: icon,
                snapshot: PresetSnapshot(settings: settings),
                createdAt: Date(timeIntervalSince1970: 0),
                isBuiltIn: true
            )
        }

        return [
            make("church", "Church Livestream", "Stable 1080p, wide view and clean audio for long services.", .radio) {
                $0.resolutionID = .hd1080
                $0.fps = 30
                $0.bitrateKbps = 4200
                $0.audioEnabled = true
                $0.voiceProcessing = true
                $0.grid = .thirds
                $0.maxViewers = 4
            },
            make("interview", "Interview", "Portrait-friendly framing, locked exposure workflow and natural color.", .users) {
                $0.resolutionID = .hd1080
                $0.fps = 30
                $0.bitrateKbps = 5000
                $0.grid = .thirds
                $0.safeArea = true
            },
            make("podcast", "Podcast", "Audio-first setup with voice processing and 30 fps.", .mic) {
                $0.resolutionID = .hd720
                $0.fps = 30
                $0.bitrateKbps = 3000
                $0.audioEnabled = true
                $0.voiceProcessing = true
            },
            make("outdoor", "Outdoor Event", "Higher bitrate and 60 fps for motion. Watch thermal load.", .sun) {
                $0.resolutionID = .hd1080
                $0.fps = 60
                $0.bitrateKbps = 8000
                $0.grid = .off
                $0.thermalGuard = true
            },
            make("studio", "Studio", "2K detail for controlled lighting and a fixed frame.", .film) {
                $0.resolutionID = .qhd1440
                $0.fps = 30
                $0.bitrateKbps = 9000
                $0.grid = .crosshair
                $0.safeArea = true
            },
            make("product", "Product Showcase", "4K where supported, 24 fps and no overlays.", .camera) {
                $0.resolutionID = .uhd2160
                $0.fps = 24
                $0.bitrateKbps = 15000
                $0.grid = .off
            }
        ]
    }
}
