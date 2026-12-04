import Foundation
import CoreMedia
import WebRTC

/// Bridges AVFoundation sample buffers into a WebRTC video source using the
/// required RTCVideoFrame(buffer:rotation:timeStampNs:) initializer.
final class CamLinkVideoCapturer: RTCVideoCapturer {
    private(set) var capturedFrames: Int64 = 0

    init(videoSource: RTCVideoSource) {
        super.init(delegate: videoSource)
    }

    func capture(_ sampleBuffer: CMSampleBuffer, rotationDegrees: Int, timestampNs: Int64? = nil) {
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        let timestamp = timestampNs ?? Self.timestampNanoseconds(for: sampleBuffer)
        let frame = RTCVideoFrame(
            buffer: RTCCVPixelBuffer(pixelBuffer: pixelBuffer),
            rotation: Self.rotation(for: rotationDegrees),
            timeStampNs: timestamp
        )
        capturedFrames &+= 1
        delegate?.capturer(self, didCapture: frame)
    }

    private static func timestampNanoseconds(for sampleBuffer: CMSampleBuffer) -> Int64 {
        let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
        let seconds = CMTimeGetSeconds(pts)
        if seconds.isFinite, seconds > 0 {
            return Int64(seconds * 1_000_000_000)
        }
        return Int64(Date().timeIntervalSince1970 * 1_000_000_000)
    }

    static func rotation(for degrees: Int) -> RTCVideoRotation {
        switch degrees {
        case 90: return ._90
        case 180: return ._180
        case 270: return ._270
        default: return ._0
        }
    }
}
