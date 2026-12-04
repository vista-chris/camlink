import Foundation
import Network
import Combine

final class NetworkMonitor: ObservableObject {
    @Published private(set) var isConnected: Bool = false
    @Published private(set) var interfaceLabel: String = "Unknown"
    @Published private(set) var isExpensive: Bool = false
    @Published private(set) var isConstrained: Bool = false

    private let monitor = NWPathMonitor()
    private let queue = DispatchQueue(label: "studio.camlink.network-monitor")

    init() {
        monitor.pathUpdateHandler = { [weak self] path in
            let interface: String
            if path.usesInterfaceType(.wifi) {
                interface = "Wi-Fi"
            } else if path.usesInterfaceType(.cellular) {
                interface = "Cellular"
            } else if path.usesInterfaceType(.wiredEthernet) {
                interface = "Wired"
            } else if path.usesInterfaceType(.loopback) {
                interface = "Loopback"
            } else {
                interface = path.status == .satisfied ? "Other" : "Offline"
            }
            DispatchQueue.main.async {
                guard let self else { return }
                self.isConnected = path.status == .satisfied
                self.interfaceLabel = interface
                self.isExpensive = path.isExpensive
                self.isConstrained = path.isConstrained
            }
        }
        monitor.start(queue: queue)
    }

    deinit {
        monitor.cancel()
    }
}
