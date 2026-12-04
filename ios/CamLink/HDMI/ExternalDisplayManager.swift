import UIKit
import AVFoundation
import Combine

/// Clean external-display output.
///
/// A second UIWindow is attached to the connected UIScreen and hosts a second
/// AVCaptureVideoPreviewLayer for the same AVCaptureSession. The window has no
/// controls, overlays, status bar or app chrome. This is a real second window,
/// not a mirrored screenshot.
final class ExternalDisplayManager: ObservableObject {
    @Published private(set) var isConnected: Bool = false
    @Published private(set) var screenName: String = "No external display"
    @Published private(set) var resolution: String = "—"
    @Published private(set) var isHosting: Bool = false
    @Published var aspectFill: Bool = false {
        didSet { viewController?.setAspectFill(aspectFill) }
    }

    private weak var session: AVCaptureSession?
    private var window: UIWindow?
    private var viewController: ExternalDisplayViewController?
    private var observers: [NSObjectProtocol] = []

    init() {
        let center = NotificationCenter.default
        observers.append(center.addObserver(
            forName: UIScreen.didConnectNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.refresh()
        })
        observers.append(center.addObserver(
            forName: UIScreen.didDisconnectNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.refresh()
        })
        observers.append(center.addObserver(
            forName: UIScreen.modeDidChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.refresh()
        })
        observers.append(center.addObserver(
            forName: UIApplication.didBecomeActiveNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            self?.refresh()
        })
    }

    deinit {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
        window?.isHidden = true
        window = nil
    }

    func attach(session: AVCaptureSession) {
        self.session = session
        refresh()
    }

    func refresh() {
        let external = UIScreen.screens.first(where: { $0 !== UIScreen.main })
        guard let external else {
            teardown()
            return
        }

        isConnected = true
        screenName = "External display"
        let mode = external.currentMode
        if let mode {
            resolution = "\(Int(mode.size.width))×\(Int(mode.size.height))"
        } else {
            resolution = "\(Int(external.bounds.width))×\(Int(external.bounds.height))"
        }

        guard let session else { return }

        if window == nil {
            let controller = ExternalDisplayViewController(session: session)
            controller.setAspectFill(aspectFill)

            let window: UIWindow
            if let scene = external.connectedScenes.first as? UIWindowScene {
                window = UIWindow(windowScene: scene)
                window.frame = external.bounds
            } else {
                window = UIWindow(frame: external.bounds)
                window.screen = external
            }
            window.rootViewController = controller
            window.backgroundColor = .black
            window.windowLevel = .normal
            window.isHidden = false
            window.makeKeyAndVisible()
            self.window = window
            self.viewController = controller
            isHosting = true
        }

        viewController?.setAspectFill(aspectFill)
        viewController?.updateOrientation()
    }

    private func teardown() {
        if window != nil {
            window?.isHidden = true
            window?.rootViewController = nil
            window = nil
        }
        viewController = nil
        isConnected = false
        isHosting = false
        screenName = "No external display"
        resolution = "—"
    }
}

/// Full-bleed camera feed for a UIScreen. No SwiftUI, no controls, no overlays.
final class ExternalDisplayViewController: UIViewController {
    private let session: AVCaptureSession
    private let previewLayer: AVCaptureVideoPreviewLayer

    init(session: AVCaptureSession) {
        self.session = session
        self.previewLayer = AVCaptureVideoPreviewLayer(session: session)
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        previewLayer.videoGravity = .resizeAspect
        previewLayer.backgroundColor = UIColor.black.cgColor
        view.layer.addSublayer(previewLayer)
        if let connection = previewLayer.connection, connection.isVideoMirroringSupported {
            connection.automaticallyAdjustsVideoMirroring = false
            connection.isVideoMirrored = false
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        updateOrientation()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer.frame = view.bounds
        updateOrientation()
    }

    override var prefersStatusBarHidden: Bool { true }
    override var prefersHomeIndicatorAutoHidden: Bool { true }
    override var preferredScreenEdgesDeferringSystemGestures: UIRectEdge { .all }

    func setAspectFill(_ fill: Bool) {
        previewLayer.videoGravity = fill ? .resizeAspectFill : .resizeAspect
    }

    func updateOrientation() {
        previewLayer.connection?.videoOrientation = Self.currentOrientation
    }

    private static var currentOrientation: AVCaptureVideoOrientation {
        switch UIDevice.current.orientation {
        case .portrait: return .portrait
        case .portraitUpsideDown: return .portraitUpsideDown
        case .landscapeLeft: return .landscapeLeft
        case .landscapeRight: return .landscapeRight
        default: return .landscapeRight
        }
    }
}
