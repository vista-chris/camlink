import AVFoundation
import UIKit

struct LensDescriptor: Identifiable, Hashable {
    let id: String
    let name: String
    let facing: CameraFacing
    let typeLabel: String
    let hasTorch: Bool
    let hasFlash: Bool
    let minZoom: CGFloat
    let maxZoom: CGFloat
    let isVirtual: Bool
    let maxPhotoWidth: Int
    let maxPhotoHeight: Int

    init(device: AVCaptureDevice) {
        id = device.uniqueID
        name = device.localizedName
        facing = device.position == .front ? .front : .back
        hasTorch = device.hasTorch
        hasFlash = device.hasFlash
        minZoom = max(1, device.minAvailableVideoZoomFactor)
        maxZoom = max(1, device.maxAvailableVideoZoomFactor)
        maxPhotoWidth = Self.maxPhotoDimensions(for: device).width
        maxPhotoHeight = Self.maxPhotoDimensions(for: device).height

        switch device.deviceType {
        case .builtInUltraWideCamera:
            typeLabel = "Ultra Wide"
            isVirtual = false
        case .builtInWideAngleCamera:
            typeLabel = "Wide"
            isVirtual = false
        case .builtInTelephotoCamera:
            typeLabel = "Telephoto"
            isVirtual = false
        case .builtInDualCamera:
            typeLabel = "Dual"
            isVirtual = true
        case .builtInDualWideCamera:
            typeLabel = "Dual Wide"
            isVirtual = true
        case .builtInTripleCamera:
            typeLabel = "Triple"
            isVirtual = true
        case .builtInTrueDepthCamera:
            typeLabel = "TrueDepth"
            isVirtual = true
        default:
            typeLabel = "Camera"
            isVirtual = false
        }
    }

    private static func maxPhotoDimensions(for device: AVCaptureDevice) -> CMVideoDimensions {
        let dimensions = device.activeFormat.supportedMaxPhotoDimensions
        if let largest = dimensions.max(by: { Int($0.width) * Int($0.height) < Int($1.width) * Int($1.height) }) {
            return largest
        }
        return CMVideoFormatDescriptionGetDimensions(device.activeFormat.formatDescription)
    }
}

struct ResolutionSupport: Identifiable, Equatable {
    let resolution: ResolutionID
    let maxFPS: Double
    let supportsHDR: Bool
    let supportsTenBit: Bool
    let isSupported: Bool

    var id: String { resolution.id }

    var detail: String {
        guard isSupported else { return "Not exposed by this lens" }
        let fps = maxFPS > 0 ? "\(Int(maxFPS.rounded())) fps max" : "fps unknown"
        return "\(resolution.width)×\(resolution.height) · \(fps)"
    }
}

struct CameraCapabilities: Equatable {
    var lenses: [LensDescriptor] = []
    var resolutions: [ResolutionSupport] = []
    var activeLensID: String = ""
    var maxPhotoWidth: Int = 0
    var maxPhotoHeight: Int = 0
    var supportsHDR: Bool = false
    var supportsHLG: Bool = false
    var supportedColorSpaces: [String] = []
    var supportsTorch: Bool = false
    var supportsFocusPoint: Bool = false
    var supportsExposurePoint: Bool = false
    var supportsFocusLock: Bool = false
    var supportsExposureLock: Bool = false
    var supportsWhiteBalanceLock: Bool = false
    var supportsExposureBias: Bool = false
    var minExposureBias: Float = 0
    var maxExposureBias: Float = 0
    var minZoom: CGFloat = 1
    var maxZoom: CGFloat = 1
    var maxFrameRate: Double = 0
    var supportsLowLightBoost: Bool = false
    var isVirtualLens: Bool = false
    var formatSummary: String = "—"
    var pixelFormatSummary: String = "—"
    var deviceModel: String = ""

    static let unavailable = CameraCapabilities()

    var activeLens: LensDescriptor? {
        lenses.first(where: { $0.id == activeLensID })
    }

    var supportedResolutionIDs: [ResolutionID] {
        resolutions.filter(\.isSupported).map(\.resolution)
    }

    var supportsAnyHDR: Bool { supportsHDR && supportsHLG }

    func resolutionSupport(for id: ResolutionID) -> ResolutionSupport? {
        resolutions.first(where: { $0.resolution == id })
    }

    func availableFrameRates(for id: ResolutionID) -> [Int] {
        guard let support = resolutionSupport(for: id), support.isSupported else { return [] }
        let maxRate = support.maxFPS
        return FrameRateOption.all.filter { Double($0) <= maxRate + 0.01 }
    }

    var detectionSummary: String {
        guard maxPhotoWidth > 0 else { return "Camera capabilities unavailable." }
        let hdr = supportsAnyHDR ? "HDR/HLG available" : "SDR only"
        let torch = supportsTorch ? "torch" : "no torch"
        return "\(formatSummary) · photo \(maxPhotoWidth)×\(maxPhotoHeight) · \(hdr) · \(torch) · zoom \(String(format: "%.1f", minZoom))–\(String(format: "%.1f", maxZoom))×"
    }

    static func make(device: AVCaptureDevice, allLenses: [LensDescriptor]) -> CameraCapabilities {
        var caps = CameraCapabilities()
        caps.lenses = allLenses
        caps.activeLensID = device.uniqueID
        caps.deviceModel = "\(UIDevice.current.model) · iOS \(UIDevice.current.systemVersion)"

        let activeFormat = device.activeFormat
        let activeDimensions = CMVideoFormatDescriptionGetDimensions(activeFormat.formatDescription)
        caps.formatSummary = "\(activeDimensions.width)×\(activeDimensions.height) @ \(Int(device.activeVideoMaxFrameDuration.seconds > 0 ? 1 / device.activeVideoMaxFrameDuration.seconds : 0)) fps"
        caps.pixelFormatSummary = fourCC(CMFormatDescriptionGetMediaSubType(activeFormat.formatDescription))

        caps.resolutions = ResolutionID.allCases.map { resolution in
            let matching = matchingFormats(device: device, resolution: resolution)
            let maxFPS = matching.compactMap(\.maxFrameRate).max() ?? 0
            let hdr = matching.contains(where: isHLGCapable)
            let tenBit = matching.contains(where: isTenBit)
            return ResolutionSupport(
                resolution: resolution,
                maxFPS: maxFPS,
                supportsHDR: hdr,
                supportsTenBit: tenBit,
                isSupported: !matching.isEmpty
            )
        }

        caps.supportsHDR = activeFormat.isVideoHDRSupported
        caps.supportsHLG = activeFormat.isVideoHDRSupported && activeFormat.supportedColorSpaces.contains(.HLG_BT2020)
        caps.supportedColorSpaces = activeFormat.supportedColorSpaces.map(displayName(for:))
        caps.supportsTorch = device.hasTorch && device.isTorchAvailable
        caps.supportsFocusPoint = device.isFocusPointOfInterestSupported
        caps.supportsExposurePoint = device.isExposurePointOfInterestSupported
        caps.supportsFocusLock = device.isFocusModeSupported(.locked)
        caps.supportsExposureLock = device.isExposureModeSupported(.locked)
        caps.supportsWhiteBalanceLock = device.isWhiteBalanceModeSupported(.locked)
        caps.supportsExposureBias = device.minExposureTargetBias < device.maxExposureTargetBias
        caps.minExposureBias = device.minExposureTargetBias
        caps.maxExposureBias = device.maxExposureTargetBias
        caps.minZoom = max(1, device.minAvailableVideoZoomFactor)
        caps.maxZoom = max(1, device.maxAvailableVideoZoomFactor)
        caps.supportsLowLightBoost = device.isLowLightBoostSupported
        caps.isVirtualLens = isVirtual(device.deviceType)
        caps.maxFrameRate = activeFormat.videoSupportedFrameRateRanges.map(\.maxFrameRate).max() ?? 0

        let photoDimensions = activeFormat.supportedMaxPhotoDimensions
        if let largest = photoDimensions.max(by: { Int($0.width) * Int($0.height) < Int($1.width) * Int($1.height) }) {
            caps.maxPhotoWidth = Int(largest.width)
            caps.maxPhotoHeight = Int(largest.height)
        } else {
            caps.maxPhotoWidth = Int(activeDimensions.width)
            caps.maxPhotoHeight = Int(activeDimensions.height)
        }

        return caps
    }

    static func matchingFormats(device: AVCaptureDevice, resolution: ResolutionID) -> [AVCaptureDevice.Format] {
        let exact = device.formats.filter {
            let dimensions = CMVideoFormatDescriptionGetDimensions($0.formatDescription)
            return Int(dimensions.width) == resolution.width && Int(dimensions.height) == resolution.height
        }
        if !exact.isEmpty { return exact }

        // Some sensors expose slightly padded dimensions. Accept a format with
        // the same width and a height within one macroblock (16 px).
        let tolerant = device.formats.filter {
            let dimensions = CMVideoFormatDescriptionGetDimensions($0.formatDescription)
            return Int(dimensions.width) == resolution.width && abs(Int(dimensions.height) - resolution.height) <= 16
        }
        return tolerant
    }

    static func bestFormat(
        for device: AVCaptureDevice,
        resolution: ResolutionID,
        fps: Int,
        hdr: Bool
    ) -> AVCaptureDevice.Format? {
        let formats = matchingFormats(device: device, resolution: resolution)
        let capable = formats.filter { format in
            let ranges = format.videoSupportedFrameRateRanges
            let supportsFPS = ranges.contains { $0.minFrameRate <= Double(fps) && $0.maxFrameRate + 0.01 >= Double(fps) }
            guard supportsFPS else { return false }
            if hdr { return isHLGCapable(format) }
            return true
        }
        return capable.sorted { lhs, rhs in
            let l = CMVideoFormatDescriptionGetDimensions(lhs.formatDescription)
            let r = CMVideoFormatDescriptionGetDimensions(rhs.formatDescription)
            return Int(l.width) * Int(l.height) < Int(r.width) * Int(r.height)
        }.last
    }

    static func isHLGCapable(_ format: AVCaptureDevice.Format) -> Bool {
        format.isVideoHDRSupported && format.supportedColorSpaces.contains(.HLG_BT2020)
    }

    static func isTenBit(_ format: AVCaptureDevice.Format) -> Bool {
        let subtype = CMFormatDescriptionGetMediaSubType(format.formatDescription)
        return subtype == kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange ||
            subtype == kCVPixelFormatType_420YpCbCr10BiPlanarFullRange
    }

    static func isVirtual(_ type: AVCaptureDevice.DeviceType) -> Bool {
        switch type {
        case .builtInDualCamera, .builtInDualWideCamera, .builtInTripleCamera, .builtInTrueDepthCamera:
            return true
        default:
            return false
        }
    }

    static func displayName(for colorSpace: AVCaptureColorSpace) -> String {
        switch colorSpace {
        case .sRGB: return "sRGB"
        case .P3_D65: return "Display P3"
        case .HLG_BT2020: return "HLG BT.2020"
        @unknown default: return "Other"
        }
    }

    private static func fourCC(_ code: FourCharCode) -> String {
        let bytes: [UInt8] = [
            UInt8((code >> 24) & 0xFF),
            UInt8((code >> 16) & 0xFF),
            UInt8((code >> 8) & 0xFF),
            UInt8(code & 0xFF),
        ]
        if bytes.allSatisfy({ $0 >= 32 && $0 < 127 }) {
            return String(bytes: bytes, encoding: .utf8) ?? "unknown"
        }
        return String(format: "0x%08X", code)
    }
}

private extension AVCaptureDevice.Format {
    var maxFrameRate: Double {
        videoSupportedFrameRateRanges.map(\.maxFrameRate).max() ?? 0
    }
}
