import Foundation

public enum VpnState: Equatable, Sendable {
    case disconnected
    /// `server` is nil in DNS-only mode.
    case connecting(server: Server?, step: String)
    case connected(server: Server?, since: Date, protocol: VpnProtocol?, dns: DnsChoice)
    case disconnecting
    case failed(String)
    /// The VPN dropped and the kill switch is holding all traffic while it reconnects.
    case blocked(server: Server?)

    /// Connected, connecting or holding traffic: something is on.
    public var isActive: Bool {
        switch self {
        case .connected, .connecting, .blocked: true
        default: false
        }
    }
}

/// `lookups` counts DNS queries answered (DNS only), or nil when the engine doesn't count them.
public struct Traffic: Equatable, Sendable {
    public var downBytes: Int64
    public var upBytes: Int64
    public var lookups: Int64?

    public init(downBytes: Int64 = 0, upBytes: Int64 = 0, lookups: Int64? = nil) {
        self.downBytes = downBytes; self.upBytes = upBytes; self.lookups = lookups
    }
}

/// The tunnel. Engines are `@Observable`, so screens follow `state` and `traffic` directly;
/// `onStateChange` is for the app model's own reactions (trying the next server).
@MainActor
public protocol VpnEngine: AnyObject {
    var state: VpnState { get }
    var traffic: Traffic { get }
    var onStateChange: ((VpnState) -> Void)? { get set }
    /// Full tunnel through `server`, resolving names with `dns`.
    func connect(_ server: Server, protocol: VpnProtocol, dns: DnsChoice)
    /// No tunnel: only DNS lookups go to `dns`. Lighter and faster when the VPN servers are far away.
    func connectDnsOnly(_ dns: DnsChoice)
    func disconnect()
    /// Kill switch: when the VPN drops, block the internet until it's back.
    func setKillSwitch(_ on: Bool)
    /// The user's own block list, answered inside the DNS only tunnel.
    func setBlockedDomains(_ domains: Set<String>)
    /// Whether the next Full VPN connection leaves printers, casting and other local devices reachable.
    func setAllowLocalNetwork(_ allow: Bool)
    /// Networks on which iOS itself should connect, or keep the VPN off.
    func setAutoRules(_ rules: AutoConnectRules)
}

public extension VpnEngine {
    func setBlockedDomains(_ domains: Set<String>) {}
    func setAllowLocalNetwork(_ allow: Bool) {}
    func setAutoRules(_ rules: AutoConnectRules) {}
}

/// A stand-in tunnel for the simulator, which can't run VPNs. It still checks that the server
/// answers, so the fallback to the next server behaves as on a phone.
@MainActor @Observable
public final class DemoVpnEngine: VpnEngine {
    public private(set) var state: VpnState = .disconnected
    public private(set) var traffic = Traffic()
    @ObservationIgnored public var onStateChange: ((VpnState) -> Void)?
    @ObservationIgnored private var job: Task<Void, Never>?

    public init() {}

    private func emit(_ s: VpnState) {
        state = s
        onStateChange?(s)
    }

    public func connect(_ server: Server, protocol: VpnProtocol, dns: DnsChoice) {
        job?.cancel()
        job = Task {
            let chosen = `protocol` == .auto ? (server.protocols.first ?? .openVpnTcp) : `protocol`
            emit(.connecting(server: server, step: "Reaching server"))
            if let port = server.tcpPort, await tcpConnectMillis(server.ip, port: port, timeout: .seconds(4)) == nil {
                guard !Task.isCancelled else { return }
                emit(.failed("\(server.country) server isn't answering. Try another one."))
                return
            }
            for (step, wait) in [("Exchanging keys", 450), ("Securing traffic", 650)] {
                try? await Task.sleep(for: .milliseconds(wait))
                guard !Task.isCancelled else { return }
                emit(.connecting(server: server, step: step))
            }
            try? await Task.sleep(for: .milliseconds(500))
            guard !Task.isCancelled else { return }
            traffic = Traffic()
            emit(.connected(server: server, since: .now, protocol: chosen, dns: dns))
            await count(scale: 1)
        }
    }

    public func connectDnsOnly(_ dns: DnsChoice) {
        job?.cancel()
        job = Task {
            emit(.connecting(server: nil, step: "Checking \(dns.name) DNS"))
            guard let ip = dns.primary, await tcpConnectMillis(ip, port: 53, timeout: .seconds(3)) != nil else {
                guard !Task.isCancelled else { return }
                emit(.failed("\(dns.name) DNS isn't answering. Pick another one."))
                return
            }
            try? await Task.sleep(for: .milliseconds(300))
            guard !Task.isCancelled else { return }
            emit(.connecting(server: nil, step: "Turning on secure DNS"))
            try? await Task.sleep(for: .milliseconds(400))
            guard !Task.isCancelled else { return }
            traffic = Traffic(lookups: 0)
            emit(.connected(server: nil, since: .now, protocol: nil, dns: dns))
            await count(scale: 0.02)
        }
    }

    /// Made-up counters (`scale` is smaller for DNS only, which carries only lookups).
    private func count(scale: Double) async {
        while !Task.isCancelled {
            try? await Task.sleep(for: .seconds(1))
            guard !Task.isCancelled else { return }
            traffic.downBytes += Int64(Double(Int64.random(in: 20_000...900_000)) * scale)
            traffic.upBytes += Int64(Double(Int64.random(in: 4_000...120_000)) * scale)
            if let n = traffic.lookups { traffic.lookups = n + Int64.random(in: 0...4) }
        }
    }

    public func disconnect() {
        job?.cancel()
        job = Task {
            emit(.disconnecting)
            try? await Task.sleep(for: .milliseconds(350))
            emit(.disconnected)
        }
    }

    public func setKillSwitch(_ on: Bool) {}
}
