import Foundation
import NetworkExtension
import ComposeApp
import TunnelKitOpenVPNCore
import TunnelKitOpenVPNManager

/// Drives the Packet Tunnel extension (OpenlaneTunnel) for the Kotlin side (IosVpnEngine).
final class TunnelController: NSObject, IosTunnel {
    static let appGroup = "group.com.eynoratech.openlanevpn"
    static let extensionId = "com.eynoratech.openlanevpn.tunnel"

    private var manager: NETunnelProviderManager?
    private weak var listener: TunnelListener?
    private var pendingStart: ((NETunnelProviderManager) -> Void)?
    private let defaults = UserDefaults(suiteName: TunnelController.appGroup)

    override init() {
        super.init()
        NotificationCenter.default.addObserver(
            forName: .NEVPNStatusDidChange, object: nil, queue: .main
        ) { [weak self] note in
            guard let self, let connection = note.object as? NEVPNConnection,
                  self.isOurs(connection.manager) else { return }
            self.statusChanged(connection.status)
        }
    }

    // MARK: IosTunnel

    func setListener(listener: TunnelListener) {
        self.listener = listener
        withManager { m in
            if m.connection.status != .invalid { listener.onStatus(status: Int32(m.connection.status.rawValue)) }
        }
    }

    func startVpn(title: String, config: String, dnsServers: [String], killSwitch: Bool) {
        let proto: NETunnelProviderProtocol
        do {
            var builder = try OpenVPN.ConfigurationParser.parsed(fromContents: Self.debugFailOnce(config)).configuration.builder()
            if !dnsServers.isEmpty { builder.dnsServers = dnsServers }
            // Send everything through the VPN; with no IPv6 from the server, IPv6 is routed in and dropped.
            builder.routingPolicies = [.IPv4, .IPv6]
            var provider = OpenVPN.ProviderConfiguration(title, appGroup: Self.appGroup, configuration: builder.build())
            provider.masksPrivateData = true
            proto = try provider.asTunnelProtocol(withBundleIdentifier: Self.extensionId, extra: nil)
        } catch {
            listener?.onError(message: "Couldn't read this server's settings. Pick another one.")
            return
        }
        proto.providerConfiguration?["openlane.mode"] = "vpn"
        if #available(iOS 14.0, *) {
            // The kill switch: iOS itself sends nothing outside the tunnel, even while it reconnects.
            proto.includeAllNetworks = killSwitch
            proto.excludeLocalNetworks = true
        }
        save(proto, onDemand: killSwitch)
    }

    func startDns(id: String, primary: String, secondary: String?, encrypted: Bool) {
        var dns: [String: Any] = ["openlane.mode": "dns", "openlane.dns.id": id,
                                  "openlane.dns.primary": primary, "openlane.dns.encrypted": encrypted]
        if let secondary { dns["openlane.dns.secondary"] = secondary }

        // Already on in DNS only: tell the running tunnel to switch resolver.
        if let m = manager, activeMode()?.hasPrefix("dns") == true, m.connection.status == .connected,
           let session = m.connection as? NETunnelProviderSession,
           let data = try? JSONSerialization.data(withJSONObject: dns) {
            try? session.sendProviderMessage(data) { _ in }
            (m.protocolConfiguration as? NETunnelProviderProtocol)?.providerConfiguration = dns
            m.saveToPreferences { _ in }
            return
        }
        let proto = NETunnelProviderProtocol()
        proto.providerBundleIdentifier = Self.extensionId
        proto.serverAddress = "DNS only"
        proto.providerConfiguration = dns
        save(proto, onDemand: false)
    }

    func stop() {
        pendingStart = nil
        withManager { m in
            if m.isOnDemandEnabled {
                // Otherwise iOS would bring the tunnel straight back.
                m.isOnDemandEnabled = false
                m.saveToPreferences { _ in m.connection.stopVPNTunnel() }
            } else {
                m.connection.stopVPNTunnel()
            }
        }
    }

    func bytesIn() -> Int64 { counts()?.0 ?? 0 }
    func bytesOut() -> Int64 { counts()?.1 ?? 0 }
    func lookups() -> Int64 { (defaults?.array(forKey: "Openlane.DnsCount") as? [NSNumber]).flatMap { $0.count == 3 ? $0[2].int64Value : nil } ?? 0 }

    func lastError() -> String? { defaults?.string(forKey: "OpenVPN.LastError") }

    func activeMode() -> String? {
        guard let cfg = (manager?.protocolConfiguration as? NETunnelProviderProtocol)?.providerConfiguration else { return nil }
        let mode = cfg["openlane.mode"] as? String ?? "vpn"
        return mode == "dns" ? "dns|\(cfg["openlane.dns.id"] as? String ?? "")" : mode
    }

    // MARK: Internals

    /// Debug builds only, for testing the server fallback: while `Documents/debug-fail-next` exists,
    /// one connection goes to 192.0.2.1 (an address that never answers) and the file is removed.
    private static func debugFailOnce(_ config: String) -> String {
        #if DEBUG
        guard let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first,
              (try? FileManager.default.removeItem(at: docs.appendingPathComponent("debug-fail-next"))) != nil
        else { return config }
        return config.components(separatedBy: "\n").map { line in
            var parts = line.trimmingCharacters(in: .whitespaces).components(separatedBy: " ")
            guard parts.count >= 2, parts[0] == "remote" else { return line }
            parts[1] = "192.0.2.1"
            return parts.joined(separator: " ")
        }.joined(separator: "\n")
        #else
        return config
        #endif
    }

    private func counts() -> (Int64, Int64)? {
        let key = activeMode()?.hasPrefix("dns") == true ? "Openlane.DnsCount" : "OpenVPN.DataCount"
        guard let a = defaults?.array(forKey: key) as? [NSNumber], a.count >= 2 else { return nil }
        return (a[0].int64Value, a[1].int64Value)
    }

    private func isOurs(_ m: NEVPNManager?) -> Bool {
        (m?.protocolConfiguration as? NETunnelProviderProtocol)?.providerBundleIdentifier == Self.extensionId
    }

    private func statusChanged(_ status: NEVPNStatus) {
        if status == .disconnected, let start = pendingStart, let m = manager {
            pendingStart = nil
            start(m)
            return
        }
        listener?.onStatus(status: Int32(status.rawValue))
    }

    private func withManager(_ body: @escaping (NETunnelProviderManager) -> Void) {
        NETunnelProviderManager.loadAllFromPreferences { [weak self] managers, error in
            DispatchQueue.main.async {
                guard let self else { return }
                if error != nil {
                    self.listener?.onError(message: "Couldn't read the VPN settings. Try again.")
                    return
                }
                let m = managers?.first(where: { self.isOurs($0) }) ?? self.manager ?? NETunnelProviderManager()
                self.manager = m
                body(m)
            }
        }
    }

    private func save(_ proto: NETunnelProviderProtocol, onDemand: Bool) {
        withManager { m in
            m.protocolConfiguration = proto
            m.localizedDescription = "Openlane"
            m.isEnabled = true
            if onDemand {
                let rule = NEOnDemandRuleConnect()
                rule.interfaceTypeMatch = .any
                m.onDemandRules = [rule]
                m.isOnDemandEnabled = true
            } else {
                m.onDemandRules = nil
                m.isOnDemandEnabled = false
            }
            m.saveToPreferences { error in
                DispatchQueue.main.async {
                    if let error = error as NSError? {
                        let denied = error.domain == NEVPNErrorDomain && error.code == NEVPNError.configurationReadWriteFailed.rawValue
                        self.listener?.onError(message: denied
                            ? "Openlane needs permission to add a VPN configuration."
                            : "Couldn't save the VPN settings: \(error.localizedDescription)")
                        return
                    }
                    // Reload after saving, or the first start fails.
                    m.loadFromPreferences { _ in
                        DispatchQueue.main.async { self.startOrRestart(m) }
                    }
                }
            }
        }
    }

    private func startOrRestart(_ m: NETunnelProviderManager) {
        let start: (NETunnelProviderManager) -> Void = { [weak self] m in
            self?.defaults?.removeObject(forKey: "OpenVPN.LastError")
            self?.defaults?.removeObject(forKey: "OpenVPN.DataCount")
            self?.defaults?.removeObject(forKey: "Openlane.DnsCount")
            do {
                try m.connection.startVPNTunnel()
            } catch {
                if m.connection.status == .disconnected || m.connection.status == .invalid {
                    self?.listener?.onError(message: "Couldn't start the VPN: \(error.localizedDescription)")
                }
            }
        }
        switch m.connection.status {
        case .disconnected, .invalid:
            start(m)
        default:
            // Switching server or mode: stop the running tunnel first, start once it's down.
            pendingStart = start
            m.connection.stopVPNTunnel()
        }
    }
}
