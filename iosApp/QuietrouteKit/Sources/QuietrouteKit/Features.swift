import Foundation

/// Each level adds to the one before it. The blocking is done by the filtering DNS service it names.
public enum Protection: String, CaseIterable, Identifiable, Codable, Sendable {
    case off, malware, adsTrackers, family

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .off: "Off"
        case .malware: "Malware"
        case .adsTrackers: "Malware, ads and trackers"
        case .family: "Adult sites too"
        }
    }

    public var detail: String {
        switch self {
        case .off: "Uses the DNS you pick in Settings"
        case .malware: "Blocks known malware and phishing sites"
        case .adsTrackers: "Also blocks ad and tracking domains. Some sites may break"
        case .family: "Also blocks adult sites and turns on safe search"
        }
    }

    public var dns: DnsChoice? {
        switch self {
        case .off: nil
        case .malware: DnsChoice(id: "protect-malware", name: "Cloudflare Security", detail: "Blocks malware", primary: "1.1.1.2", secondary: "1.0.0.2")
        case .adsTrackers: DnsChoice(id: "protect-ads", name: "AdGuard", detail: "Blocks ads and trackers", primary: "94.140.14.14", secondary: "94.140.15.15")
        case .family: DnsChoice(id: "protect-family", name: "AdGuard Family", detail: "Blocks adult sites", primary: "94.140.14.15", secondary: "94.140.15.16")
        }
    }
}

public let maxBlockedDomains = 500

/// Turns what someone typed or pasted ("https://www.Example.com/a") into "example.com", or nil if it isn't a domain.
public func normalizeDomain(_ input: String) -> String? {
    var host = input.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    if let scheme = host.range(of: "://") { host = String(host[scheme.upperBound...]) }
    for separator in "/?#:" {
        if let i = host.firstIndex(of: separator) { host = String(host[..<i]) }
    }
    if host.hasPrefix("*.") { host.removeFirst(2) }
    if host.hasPrefix("www.") { host.removeFirst(4) }
    while host.hasSuffix(".") { host.removeLast() }
    guard host.utf8.count <= 253 else { return nil }
    let labels = host.split(separator: ".", omittingEmptySubsequences: false)
    guard labels.count >= 2, let last = labels.last, !last.allSatisfy(\.isNumber) else { return nil }
    let allowed = Set("abcdefghijklmnopqrstuvwxyz0123456789-")
    let valid = labels.allSatisfy { l in
        (1...63).contains(l.utf8.count) && !l.hasPrefix("-") && !l.hasSuffix("-") && l.allSatisfy(allowed.contains)
    }
    return valid ? host : nil
}

/// Reads and answers DNS messages for the user's own blocked domains.
public enum DnsFilter {
    /// True for a listed domain and everything under it.
    public static func isBlocked(_ name: String, in domains: Set<String>) -> Bool {
        guard !domains.isEmpty else { return false }
        var rest = Substring(name.lowercased())
        while rest.hasSuffix(".") { rest.removeLast() }
        while true {
            if domains.contains(String(rest)) { return true }
            guard let dot = rest.firstIndex(of: ".") else { return false }
            rest = rest[rest.index(after: dot)...]
        }
    }

    /// Names the tunnel always answers itself.
    ///
    /// `resolver.arpa` is how iOS discovers an encrypted resolver for a DNS server (DDR, RFC 9462).
    /// Passed on, Cloudflare or AdGuard answer with their DNS-over-HTTPS address, and iOS accepts it
    /// without checking certificates because the tunnel's DNS address is private. Apps using URLSession
    /// then ask that provider directly, skipping the tunnel's blocked domains.
    public static func answeredLocally(_ name: String) -> Bool {
        isBlocked(name, in: ["resolver.arpa"])
    }

    /// The name asked about, or nil if the message isn't a plain query.
    public static func queriedName(_ query: Data) -> String? { question([UInt8](query))?.name }

    /// "No such domain", answered here so the lookup never leaves the phone.
    public static func blockedReply(_ query: Data) -> Data? {
        let m = [UInt8](query)
        guard let end = question(m)?.end else { return nil }
        var r = Array(m[..<end])
        r[2] = 0x80 | (m[2] & 0x01) // a response, keeping "recursion desired"
        r[3] = 0x83 // recursion available, NXDOMAIN
        r[4] = 0; r[5] = 1 // one question
        for i in 6..<12 { r[i] = 0 } // no other records
        return Data(r)
    }

    private static func question(_ m: [UInt8]) -> (name: String, end: Int)? {
        guard m.count >= 17, m[2] & 0x80 == 0, Int(m[4]) << 8 | Int(m[5]) >= 1 else { return nil }
        var labels: [String] = []
        var i = 12
        while true {
            guard i < m.count else { return nil }
            let len = Int(m[i])
            i += 1
            if len == 0 { break }
            guard len <= 63, i + len <= m.count else { return nil } // compression never appears in a question we accept
            labels.append(String(decoding: m[i..<(i + len)], as: UTF8.self).lowercased())
            i += len
        }
        let end = i + 4 // type and class
        return labels.isEmpty || end > m.count ? nil : (labels.joined(separator: "."), end)
    }
}

public enum OnDemandNetwork: Equatable, Sendable { case wifi, cellular, any }

/// One rule for iOS to evaluate on its own, in order, even while the app is closed.
public enum OnDemandStep: Equatable, Sendable {
    case disconnect(ssids: [String])
    case connect(OnDemandNetwork)
    case ignoreOthers
}

public struct AutoConnectRules: Equatable, Sendable {
    public var onWifi: Bool
    public var onCellular: Bool
    public var trustedWifi: Set<String>

    public init(onWifi: Bool = false, onCellular: Bool = false, trustedWifi: Set<String> = []) {
        self.onWifi = onWifi; self.onCellular = onCellular; self.trustedWifi = trustedWifi
    }

    /// The kill switch keeps the VPN on everywhere, so trusted Wi-Fi doesn't apply while it is on.
    public func onDemandPlan(killSwitch: Bool) -> [OnDemandStep] {
        if killSwitch { return [.connect(.any)] }
        guard onWifi || onCellular else { return [] }
        var steps: [OnDemandStep] = []
        if !trustedWifi.isEmpty { steps.append(.disconnect(ssids: trustedWifi.sorted())) }
        if onWifi { steps.append(.connect(.wifi)) }
        if onCellular { steps.append(.connect(.cellular)) }
        steps.append(.ignoreOthers)
        return steps
    }
}

/// A saved set of connection choices. `serverId` nil means the fastest server.
public struct ConnectionProfile: Identifiable, Equatable, Codable, Sendable {
    public let id: String
    public var name: String
    public var mode: String
    public var serverId: String?
    public var vpnProtocol: String
    public var dnsId: String
    public var protection: Protection

    public var connectMode: ConnectMode { ConnectMode(rawValue: mode) ?? .vpn }

    public static func cleanName(_ name: String) -> String {
        let kept = name.unicodeScalars.filter { !CharacterSet.controlCharacters.contains($0) }
        return String(String.UnicodeScalarView(kept)).trimmingCharacters(in: .whitespaces).prefixString(40)
    }
}

private extension String {
    func prefixString(_ n: Int) -> String { String(prefix(n)) }
}

/// The Control Center button, widget and Shortcuts ask for a toggle here; the app answers once it is ready.
@MainActor
public enum QuickAction {
    private static var handler: (() -> Void)?
    private static var waiting = false

    public static func request() {
        if let handler { handler() } else { waiting = true }
    }

    public static func setHandler(_ h: @escaping () -> Void) {
        handler = h
        if waiting { waiting = false; h() }
    }
}

/// What the widget shows, shared through the app group.
public enum SharedStatus {
    public static let appGroup = "group.com.eynoratech.openlanevpn"
    private static let activeKey = "Quietroute.StatusActive", textKey = "Quietroute.StatusText"

    public static func write(active: Bool, text: String) {
        let d = UserDefaults(suiteName: appGroup)
        d?.set(active, forKey: activeKey)
        d?.set(text, forKey: textKey)
    }

    public static func read() -> (active: Bool, text: String) {
        let d = UserDefaults(suiteName: appGroup)
        return (d?.bool(forKey: activeKey) ?? false, d?.string(forKey: textKey) ?? "Not protected")
    }
}

public extension VpnState {
    var statusText: String {
        switch self {
        case let .connected(server, _, _, dns): server.map { "Protected · \($0.country)" } ?? "DNS only · \(dns.name)"
        case .connecting: "Connecting…"
        case .blocked: "Internet blocked"
        case .disconnecting: "Turning off…"
        case .disconnected, .failed: "Not protected"
        }
    }
}
