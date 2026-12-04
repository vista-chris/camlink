import AVFoundation
import SwiftUI
import UIKit

/// AVCaptureVideoPreviewLayer host. The layer's connection is updated for the
/// current interface orientation and only the *preview* is mirrored for the
/// front camera; the broadcast track is never mirrored.
struct CameraPreviewView: UIViewRepresentable {
    let session: AVCaptureSession
    let facing: CameraFacing
    let mirrorFront: Bool
    var currentZoom: CGFloat = 1
    var onFocusTap: ((CGPoint, CGPoint) -> Void)? = nil
    var onZoom: ((CGFloat) -> Void)? = nil

    func makeUIView(context: Context) -> PreviewUIView {
        let view = PreviewUIView()
        view.update(
            session: session,
            facing: facing,
            mirrorFront: mirrorFront,
            currentZoom: currentZoom,
            onFocusTap: onFocusTap,
            onZoom: onZoom
        )
        return view
    }

    func updateUIView(_ uiView: PreviewUIView, context: Context) {
        uiView.update(
            session: session,
            facing: facing,
            mirrorFront: mirrorFront,
            currentZoom: currentZoom,
            onFocusTap: onFocusTap,
            onZoom: onZoom
        )
    }

    final class PreviewUIView: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }

        private var previewLayer: AVCaptureVideoPreviewLayer {
            layer as! AVCaptureVideoPreviewLayer
        }

        private weak var session: AVCaptureSession?
        private var facing: CameraFacing = .back
        private var mirrorFront = false
        private var currentZoom: CGFloat = 1
        private var onFocusTap: ((CGPoint, CGPoint) -> Void)?
        private var onZoom: ((CGFloat) -> Void)?
        private var pinchStartZoom: CGFloat = 1
        private var orientationObserver: NSObjectProtocol?

        init() {
            super.init(frame: .zero)
            backgroundColor = UIColor(red: 0.043, green: 0.051, blue: 0.063, alpha: 1)
            isUserInteractionEnabled = true
            previewLayer.videoGravity = .resizeAspectFill
            previewLayer.backgroundColor = backgroundColor?.cgColor

            let tap = UITapGestureRecognizer(target: self, action: #selector(handleTap(_:)))
            addGestureRecognizer(tap)

            let pinch = UIPinchGestureRecognizer(target: self, action: #selector(handlePinch(_:)))
            addGestureRecognizer(pinch)

            orientationObserver = NotificationCenter.default.addObserver(
                forName: UIDevice.orientationDidChangeNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.setNeedsLayout()
            }
        }

        required init?(coder: NSCoder) {
            fatalError("init(coder:) has not been implemented")
        }

        deinit {
            if let orientationObserver {
                NotificationCenter.default.removeObserver(orientationObserver)
            }
        }

        func update(
            session: AVCaptureSession,
            facing: CameraFacing,
            mirrorFront: Bool,
            currentZoom: CGFloat,
            onFocusTap: ((CGPoint, CGPoint) -> Void)?,
            onZoom: ((CGFloat) -> Void)?
        ) {
            self.session = session
            self.facing = facing
            self.mirrorFront = mirrorFront
            self.currentZoom = currentZoom
            self.onFocusTap = onFocusTap
            self.onZoom = onZoom
            previewLayer.session = session
            applyConnectionSettings()
            setNeedsLayout()
        }

        override func layoutSubviews() {
            super.layoutSubviews()
            previewLayer.frame = bounds
            applyConnectionSettings()
        }

        private func applyConnectionSettings() {
            guard let connection = previewLayer.connection else { return }
            connection.videoOrientation = currentInterfaceOrientation.captureVideoOrientation
            if connection.isVideoMirroringSupported {
                connection.automaticallyAdjustsVideoMirroring = false
                connection.isVideoMirrored = mirrorFront && facing == .front
            }
        }

        private var currentInterfaceOrientation: UIInterfaceOrientation {
            window?.windowScene?.interfaceOrientation ?? .portrait
        }

        @objc private func handleTap(_ recognizer: UITapGestureRecognizer) {
            let layerPoint = recognizer.location(in: self)
            let devicePoint = previewLayer.captureDevicePointConverted(fromLayerPoint: layerPoint)
            onFocusTap?(devicePoint, layerPoint)
        }

        @objc private func handlePinch(_ recognizer: UIPinchGestureRecognizer) {
            switch recognizer.state {
            case .began:
                pinchStartZoom = currentZoom
            case .changed:
                let target = min(max(pinchStartZoom * recognizer.scale, 1), 8)
                onZoom?(target)
            default:
                break
            }
        }
    }
}

extension UIInterfaceOrientation {
    var captureVideoOrientation: AVCaptureVideoOrientation {
        switch self {
        case .portrait: return .portrait
        case .portraitUpsideDown: return .portraitUpsideDown
        case .landscapeLeft: return .landscapeLeft
        case .landscapeRight: return .landscapeRight
        @unknown default: return .portrait
        }
    }
}
