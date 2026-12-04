import Foundation
import NetworkExtension
import QuietrouteKit
import TunnelKitOpenVPNCore
import TunnelKitOpenVPNManager

/// The real tunnel: drives the Packet Tunnel extension (QuietrouteTunnel) through NetworkExtension.
/// Full VPN runs OpenVPN with TunnelKit; DNS only runs the extension's own resolver forwarding.
@MainActor @Observable
final class TunnelVpnEngine: VpnEngine {
    static let appGroup = "group.com.eynoratech.openlanevpn"
    static let extensionId = "com.eynoratech.openlanevpn.tunnel"

    private(set) var state: VpnState = .disconnected
    private(set) var traffic = Traffic()
    @ObservationIgnored var onStateChange: ((VpnState) -> Void)?

    @ObservationIgnored private var manager: NETunnelProviderManager?
    @ObservationIgnored private let defaults = UserDefaults(suiteName: TunnelVpnEngine.appGroup)
    /// Set while switching: start this once the running tunnel is down.
    @ObservationIgnored private var pendingStart: ((NETunnelProviderManager) -> Void)?

    @ObservationIgnored private var dnsMode = false
    @ObservationIgnored private var current: Server?
    @ObservationIgnored private var currentDns = DnsChoice.auto
    @ObservationIgnored private var currentProtocol: VpnProtocol?
    @ObservationIgnored private var killSwitch = false
    @ObservationIgnored private var blockedDomains: Set<String> = []
    @ObservationIgnored private var allowLocalNetwork = true
    @ObservationIgnored private var autoRules = AutoConnectRules()
    @ObservationIgnored private var userStopped = false
    @ObservationIgnored private var wasConnected = false
    /// The tunnel has reported this attempt starting; until then a "disconnected" is the previous tunnel stopping.
    @ObservationIgnored private var attemptStarted = false
    @ObservationIgnored private var timeout: Task<Void, Never>?
    @ObservationIgnored private var counter: Task<Void, Never>?
    /// Restarting a tunnel that died with the kill switch on (see `restartAfterDrop`).
    @ObservationIgnored private var restart: Task<Void, Never>?
    @ObservationIgnored private var restartDelay: Double = 1
    /// The last configuration change queued; each one waits for the one before (see `enqueue`).
    @ObservationIgnored private var configWork: Task<Void, Never>?

    init() {
        NotificationCenter.default.addObserver(forName: .NEVPNStatusDidChange, object: nil, queue: .main) { [weak self] note in
            guard let connection = note.object as? NEVPNConnection else { return }
            MainActor.assumeIsolated {
                guard let self, self.isOurs(connection.manager) else { return }
                self.statusChanged(connection.status)
            }
        }
        // Pick up a tunnel that was already running when the app opened.
        Task {
            guard let m = try? await loadManager(), m.connection.status != .invalid else { return }
            statusChanged(m.connection.status)
        }
    }

    private func emit(_ s: VpnState) {
        state = s
        onStateChange?(s)
    }

    // MARK: VpnEngine

    func setKillSwitch(_ on: Bool) {
        killSwitch = on
        // Turned off while blocked: stop holding the traffic.
        if !on, case .blocked = state { disconnect() }
    }

    func setBlockedDomains(_ domains: Set<String>) { blockedDomains = domains }
    func setAllowLocalNetwork(_ allow: Bool) { allowLocalNetwork = allow }

    func setAutoRules(_ rules: AutoConnectRules) {
        guard rules != autoRules else { return }
        autoRules = rules
        enqueue {
            // Rules already armed must change even while trusted Wi-Fi keeps the VPN off.
            // If the user turned the VPN off they stay off until the next connection.
            _ = try? await self.update { m in
                guard m.protocolConfiguration != nil, self.state.isActive || m.isOnDemandEnabled else { return false }
                self.applyOnDemand(to: m)
                return true
            }
        }
    }

    func connect(_ server: Server, protocol: VpnProtocol, dns: DnsChoice) {
        guard let config = server.openVpnConfig, !config.isEmpty else {
            emit(.failed("This server has no OpenVPN settings. Pick another one."))
            return
        }
        restart?.cancel()
        dnsMode = false
        current = server; currentDns = dns
        userStopped = false; wasConnected = false; attemptStarted = false
        currentProtocol = config.contains("proto tcp") ? .openVpnTcp : .openVpnUdp
        traffic = Traffic()
        emit(.connecting(server: server, step: "Reaching server"))

        let proto: NETunnelProviderProtocol
        do {
            var builder = try OpenVPN.ConfigurationParser.parsed(fromContents: Self.debugFailOnce(config)).configuration.builder()
            let servers = [dns.primary, dns.secondary].compactMap { $0 }
            if !servers.isEmpty { builder.dnsServers = servers }
            // Everything goes through the VPN; with no IPv6 from the server, IPv6 is routed in and dropped.
            builder.routingPolicies = [.IPv4, .IPv6]
            var provider = OpenVPN.ProviderConfiguration("Quietroute · \(server.country)", appGroup: Self.appGroup, configuration: builder.build())
            provider.masksPrivateData = true
            proto = try provider.asTunnelProtocol(withBundleIdentifier: Self.extensionId, extra: nil)
        } catch {
            emit(.failed("Couldn't read this server's settings. Pick another one."))
            return
        }
        proto.providerConfiguration?["quietroute.mode"] = "vpn"
        // The kill switch: iOS itself sends nothing outside the tunnel, even while it reconnects.
        proto.includeAllNetworks = killSwitch
        proto.excludeLocalNetworks = allowLocalNetwork
        save(proto)

        timeout?.cancel()
        timeout = Task {
            try? await Task.sleep(for: .seconds(30))
            guard !Task.isCancelled, case .connecting = state, !wasConnected else { return }
            // Stop first: the app may start the next server as soon as it hears "failed".
            stopTunnel()
            emit(.failed("\(server.country) server didn't answer. Try another one."))
        }
    }

    func connectDnsOnly(_ dns: DnsChoice) {
        guard let primary = dns.primary else { emit(.failed("Pick a DNS server first.")); return }
        let switching = dnsMode
        dnsMode = true
        currentDns = dns
        userStopped = false
        timeout?.cancel()

        var cfg: [String: Any] = ["quietroute.mode": "dns", "quietroute.dns.id": dns.id,
                                  "quietroute.dns.primary": primary, "quietroute.dns.encrypted": dns.id != "custom"]
        if let secondary = dns.secondary { cfg["quietroute.dns.secondary"] = secondary }
        cfg["quietroute.dns.blocked"] = blockedDomains.sorted()

        // Already on in DNS only: tell the running tunnel to switch resolver without dropping.
        if switching, case let .connected(_, since, _, _) = state, let m = manager,
           m.connection.status == .connected, let session = m.connection as? NETunnelProviderSession,
           let data = try? JSONSerialization.data(withJSONObject: cfg) {
            try? session.sendProviderMessage(data) { _ in }
            enqueue {
                _ = try? await self.update { m in
                    (m.protocolConfiguration as? NETunnelProviderProtocol)?.providerConfiguration = cfg
                    return true
                }
            }
            emit(.connected(server: nil, since: since, protocol: nil, dns: dns))
            return
        }
        wasConnected = false; attemptStarted = false; current = nil
        traffic = Traffic(lookups: 0)
        emit(.connecting(server: nil, step: "Turning on \(dns.name) DNS"))

        let proto = NETunnelProviderProtocol()
        proto.providerBundleIdentifier = Self.extensionId
        proto.serverAddress = "DNS only"
        proto.providerConfiguration = cfg
        save(proto)
    }

    /// Debug builds only (launch argument `-quietroute-stop-vpn`, used by run-ui-tests.sh): turns the
    /// VPN and its on-demand rule off whatever state the app thinks it's in, so a phone left offline by
    /// a failed test (kill switch holding traffic) gets its internet back without anyone touching it.
    func forceStop() {
        userStopped = true
        timeout?.cancel()
        restart?.cancel()
        stopTunnel()
    }

    func disconnect() {
        userStopped = true
        timeout?.cancel()
        restart?.cancel()
        guard state != .disconnected else { return }
        emit(.disconnecting)
        stopTunnel()
    }

    // MARK: Status

    private func statusChanged(_ status: NEVPNStatus) {
        if status == .disconnected, let start = pendingStart, let m = manager {
            pendingStart = nil
            start(m)
            return
        }
        if [.connecting, .connected, .reasserting].contains(status) { attemptStarted = true }
        switch status {
        case .connecting:
            if wasConnected && !dnsMode && killSwitch {
                // iOS restarting the tunnel (kill switch rule) after it was up: traffic is held.
                emit(.blocked(server: current))
            } else if state == .disconnected || isConnected {
                emit(.connecting(server: current, step: "Reaching server"))
            }
        case .connected:
            timeout?.cancel()
            restart?.cancel()
            restartDelay = 1
            wasConnected = true
            if !isConnected {
                if state == .disconnected || (current == nil && !dnsMode) { resume() }
                emit(.connected(server: dnsMode ? nil : current, since: manager?.connection.connectedDate ?? .now,
                                protocol: dnsMode ? nil : currentProtocol, dns: currentDns))
            }
            countTraffic()
        case .reasserting:
            if !dnsMode { emit(killSwitch ? .blocked(server: current) : .connecting(server: current, step: "Reconnecting")) }
        case .disconnecting:
            if userStopped { emit(.disconnecting) }
        case .disconnected, .invalid:
            if case .connecting = state, !attemptStarted, !userStopped { return }
            counter?.cancel()
            timeout?.cancel()
            if userStopped || state == .disconnecting {
                emit(.disconnected)
            } else if case .connecting = state, !wasConnected {
                // The on-demand rule (kill switch, auto-connect) would otherwise stay armed and,
                // with the kill switch on, keep the phone offline waiting for a tunnel that never comes.
                stopTunnel()
                emit(.failed(failure()))
            } else if (isConnected || isBlocked) && killSwitch && !dnsMode {
                // The tunnel died (crashed or was killed) with the kill switch on: iOS keeps holding
                // all traffic, but it backs off restarting a tunnel that keeps dying, so restart it here.
                emit(.blocked(server: current))
                restartAfterDrop()
            } else if isConnected || isBlocked || isConnecting {
                // Includes iOS turning the VPN off on trusted Wi-Fi.
                emit(.disconnected)
            }
            wasConnected = false
        @unknown default:
            break
        }
    }

    /// Starts the same tunnel again after a short wait, waiting longer each time it fails (up to 30 s),
    /// while the screen says "Internet blocked". Disconnect or a new connection stops it.
    private func restartAfterDrop() {
        restart?.cancel()
        let delay = restartDelay
        restartDelay = min(restartDelay * 2, 30)
        restart = Task {
            try? await Task.sleep(for: .seconds(delay))
            guard !Task.isCancelled, isBlocked, !userStopped else { return }
            enqueue {
                guard self.isBlocked, !self.userStopped, let m = try? await self.loadManager(),
                      [.disconnected, .invalid].contains(m.connection.status) else { return }
                try? m.connection.startVPNTunnel()
            }
        }
    }

    private var isConnected: Bool { if case .connected = state { true } else { false } }
    private var isBlocked: Bool { if case .blocked = state { true } else { false } }
    private var isConnecting: Bool { if case .connecting = state { true } else { false } }

    /// The app opened while the tunnel was already running: work out which mode it's in.
    private func resume() {
        guard let cfg = (manager?.protocolConfiguration as? NETunnelProviderProtocol)?.providerConfiguration else { return }
        dnsMode = (cfg["quietroute.mode"] as? String) == "dns"
        if dnsMode, let id = cfg["quietroute.dns.id"] as? String {
            currentDns = DnsChoice.known.first { $0.id == id }
                ?? (cfg["quietroute.dns.primary"] as? String).map(DnsChoice.custom) ?? currentDns
        }
    }

    private func failure() -> String {
        if dnsMode { return "Couldn't turn on DNS only. Try again." }
        switch defaults?.string(forKey: "OpenVPN.LastError") {
        case "authentication":
            return "The server refused the login. Pick another one."
        case "tlsInitialization", "tlsServerVerification", "tlsHandshake", "encryptionInitialization":
            return "Couldn't set up encryption with this server. Pick another one."
        case "serverCompression", "lzo":
            return "This server uses settings Quietroute doesn't support. Pick another one."
        default:
            return "\(current?.country ?? "The") server didn't answer. Try another one."
        }
    }

    private func countTraffic() {
        counter?.cancel()
        counter = Task {
            while !Task.isCancelled {
                let key = dnsMode ? "Quietroute.DnsCount" : "OpenVPN.DataCount"
                let counts = (defaults?.array(forKey: key) as? [NSNumber])?.map(\.int64Value) ?? []
                traffic = Traffic(
                    downBytes: counts.count >= 2 ? counts[0] : 0,
                    upBytes: counts.count >= 2 ? counts[1] : 0,
                    lookups: dnsMode ? (counts.count == 3 ? counts[2] : 0) : nil
                )
                try? await Task.sleep(for: .seconds(1))
            }
        }
    }

    // MARK: NetworkExtension

    private func isOurs(_ m: NEVPNManager?) -> Bool {
        (m?.protocolConfiguration as? NETunnelProviderProtocol)?.providerBundleIdentifier == Self.extensionId
    }

    private func loadManager() async throws -> NETunnelProviderManager {
        let all = try await NETunnelProviderManager.loadAllFromPreferences()
        let m = all.first { isOurs($0) } ?? manager ?? NETunnelProviderManager()
        manager = m
        return m
    }

    /// Runs configuration changes one at a time, in the order asked. Without this a stop asked for
    /// just before a connect (a failed server, then the next one) could be saved after it and
    /// switch the new attempt off.
    private func enqueue(_ work: @escaping @MainActor () async -> Void) {
        let previous = configWork
        configWork = Task { @MainActor in
            await previous?.value
            await work()
        }
    }

    /// Loads the configuration fresh, applies `change` and saves it if `change` returns true.
    /// Connect, disconnect and the settings can each save while another save is under way; iOS then
    /// refuses the later one as stale ("configuration is stale"), so that one reloads and tries again.
    private func update(_ change: @escaping (NETunnelProviderManager) -> Bool) async throws -> NETunnelProviderManager {
        for attempt in 0..<3 {
            let m = try await loadManager()
            guard change(m) else { return m }
            do {
                try await m.saveToPreferences()
                return m
            } catch let error as NSError where error.domain == NEVPNErrorDomain
                && error.code == NEVPNError.configurationStale.rawValue && attempt < 2 {
                continue
            }
        }
        return try await loadManager()
    }

    /// Hands the rules to iOS, which follows them even while the app is closed.
    private func applyOnDemand(to m: NETunnelProviderManager) {
        let plan = autoRules.onDemandPlan(killSwitch: killSwitch && !dnsMode)
        m.onDemandRules = plan.isEmpty ? nil : plan.map { step in
            switch step {
            case let .disconnect(ssids):
                let rule = NEOnDemandRuleDisconnect()
                rule.interfaceTypeMatch = .wiFi
                rule.ssidMatch = ssids
                return rule
            case let .connect(network):
                let rule = NEOnDemandRuleConnect()
                rule.interfaceTypeMatch = switch network {
                case .wifi: .wiFi
                case .cellular: .cellular
                case .any: .any
                }
                return rule
            case .ignoreOthers:
                let rule = NEOnDemandRuleIgnore()
                rule.interfaceTypeMatch = .any
                return rule
            }
        }
        m.isOnDemandEnabled = !plan.isEmpty
    }

    private func save(_ proto: NETunnelProviderProtocol) {
        enqueue {
            do {
                let m = try await self.update { m in
                    m.protocolConfiguration = proto
                    m.localizedDescription = "Quietroute"
                    m.isEnabled = true
                    self.applyOnDemand(to: m)
                    return true
                }
                // Reload after saving, or the first start fails.
                try await m.loadFromPreferences()
                self.startOrRestart(m)
            } catch let error as NSError {
                self.timeout?.cancel()
                self.stopTunnel()
                let denied = error.domain == NEVPNErrorDomain && error.code == NEVPNError.configurationReadWriteFailed.rawValue
                self.emit(.failed(denied
                    ? "Quietroute needs permission to add a VPN configuration."
                    : "Couldn't save the VPN settings: \(error.localizedDescription)"))
            }
        }
    }

    private func startOrRestart(_ m: NETunnelProviderManager) {
        let start: (NETunnelProviderManager) -> Void = { [weak self] m in
            guard let self else { return }
            for key in ["OpenVPN.LastError", "OpenVPN.DataCount", "Quietroute.DnsCount"] { defaults?.removeObject(forKey: key) }
            do {
                try m.connection.startVPNTunnel()
            } catch {
                if [.disconnected, .invalid].contains(m.connection.status) {
                    timeout?.cancel()
                    stopTunnel()
                    emit(.failed("Couldn't start the VPN: \(error.localizedDescription)"))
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

    private func stopTunnel() {
        pendingStart = nil
        enqueue {
            // Otherwise iOS would bring the tunnel straight back.
            let m = try? await self.update { m in
                guard m.isOnDemandEnabled else { return false }
                m.isOnDemandEnabled = false
                return true
            }
            (m ?? self.manager)?.connection.stopVPNTunnel()
        }
    }

    /// Debug builds only, for testing the server fallback: while `Documents/debug-fail-next` exists,
    /// one connection goes to 192.0.2.1 (an address that never answers) and the file is removed.
    private static func debugFailOnce(_ config: String) -> String {
        #if DEBUG
        guard (try? FileManager.default.removeItem(at: URL.documentsDirectory.appending(path: "debug-fail-next"))) != nil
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
}
