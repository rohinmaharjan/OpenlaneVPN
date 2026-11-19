import Foundation

public enum VpnProtocol: String, CaseIterable, Identifiable, Sendable {
    case auto, openVpnUdp, openVpnTcp

    public var id: Self { self }

    public var label: String {
        switch self {
        case .auto: "Automatic"
        case .openVpnUdp: "OpenVPN (UDP)"
        case .openVpnTcp: "OpenVPN (TCP)"
        }
    }

    public var detail: String {
        switch self {
        case .auto: "Uses the fastest server on either protocol"
        case .openVpnUdp: "Often faster, but fewer servers offer it"
        case .openVpnTcp: "Most reliable on strict networks"
        }
    }

    /// Each server offers its own protocol, so choosing one narrows the servers the app can use.
    public func matches(_ server: Server) -> Bool { self == .auto || server.protocols.contains(self) }
}

public enum ThemeMode: String, CaseIterable, Identifiable, Sendable {
    case system, light, dark
    public var id: Self { self }
    public var label: String { rawValue.capitalized }
}

public enum ConnectMode: String, CaseIterable, Identifiable, Sendable {
    case vpn, dnsOnly
    public var id: Self { self }
    public var label: String { self == .vpn ? "Full VPN" : "DNS only" }
}

public struct Server: Identifiable, Hashable, Sendable {
    public let id: String
    public let countryCode: String
    public let country: String
    public let host: String
    public let ip: String
    /// A TCP port we can time a connection to, or nil when the server only takes UDP.
    public let tcpPort: UInt16?
    /// Latency the list itself reports (measured from the list's side, not ours).
    public let reportedPingMs: Int?
    public let speedMbps: Double
    public let sessions: Int
    public let score: Int64
    public let protocols: Set<VpnProtocol>
    public let openVpnConfig: String?
    public let `operator`: String

    public init(
        id: String, countryCode: String, country: String, host: String, ip: String, tcpPort: UInt16?,
        reportedPingMs: Int?, speedMbps: Double, sessions: Int, score: Int64, protocols: Set<VpnProtocol>,
        openVpnConfig: String?, operator: String
    ) {
        self.id = id; self.countryCode = countryCode; self.country = country; self.host = host; self.ip = ip
        self.tcpPort = tcpPort; self.reportedPingMs = reportedPingMs; self.speedMbps = speedMbps
        self.sessions = sessions; self.score = score; self.protocols = protocols
        self.openVpnConfig = openVpnConfig; self.operator = `operator`
    }

    public var flag: String { flagEmoji(countryCode) }
}

/// "JP" -> 🇯🇵, from the two regional-indicator letters.
public func flagEmoji(_ countryCode: String) -> String {
    let letters = countryCode.uppercased().unicodeScalars
    guard letters.count == 2, letters.allSatisfy({ (65...90).contains($0.value) }) else { return "🌐" }
    var out = String.UnicodeScalarView()
    for c in letters { if let s = Unicode.Scalar(0x1F1E6 + c.value - 65) { out.append(s) } }
    return String(out)
}

private let niceNames = [
    "Korea Republic of": "South Korea",
    "Korea, Republic of": "South Korea",
    "Russian Federation": "Russia",
    "Viet Nam": "Vietnam",
    "Iran, Islamic Republic of": "Iran",
    "Taiwan, Province of China": "Taiwan",
    "United States of America": "United States",
]

public func prettyCountry(_ name: String) -> String {
    let trimmed = name.trimmingCharacters(in: .whitespaces)
    return niceNames[trimmed] ?? trimmed
}

public enum Quality: Sendable { case great, good, slow, unknown }

public func latencyQuality(_ ms: Int?) -> Quality {
    guard let ms else { return .unknown }
    return ms < 120 ? .great : ms < 250 ? .good : .slow
}

/// A DNS resolver. `primary` is nil only for `.auto`, which picks the fastest one measured.
public struct DnsChoice: Identifiable, Hashable, Sendable {
    public let id: String
    public let name: String
    public let detail: String
    public let primary: String?
    public let secondary: String?

    public init(id: String, name: String, detail: String, primary: String?, secondary: String? = nil) {
        self.id = id; self.name = name; self.detail = detail; self.primary = primary; self.secondary = secondary
    }

    public static let auto = DnsChoice(id: "auto", name: "Automatic", detail: "Uses the fastest DNS below", primary: nil)
    public static let providers = [
        DnsChoice(id: "cloudflare", name: "Cloudflare", detail: "Fast and private", primary: "1.1.1.1", secondary: "1.0.0.1"),
        DnsChoice(id: "google", name: "Google", detail: "Reliable worldwide", primary: "8.8.8.8", secondary: "8.8.4.4"),
        DnsChoice(id: "quad9", name: "Quad9", detail: "Blocks malicious sites", primary: "9.9.9.9", secondary: "149.112.112.112"),
        DnsChoice(id: "adguard", name: "AdGuard", detail: "Blocks ads and trackers", primary: "94.140.14.14", secondary: "94.140.15.15"),
        DnsChoice(id: "opendns", name: "OpenDNS", detail: "Cisco, with phishing protection", primary: "208.67.222.222", secondary: "208.67.220.220"),
    ]
    /// Every named resolver, for recognising one a running tunnel was started with.
    public static var known: [DnsChoice] { providers + Protection.allCases.compactMap(\.dns) }
    public static func custom(_ ip: String) -> DnsChoice { DnsChoice(id: "custom", name: "Custom", detail: ip, primary: ip) }
}

public func isIPv4(_ s: String) -> Bool {
    let parts = s.trimmingCharacters(in: .whitespaces).split(separator: ".", omittingEmptySubsequences: false)
    return parts.count == 4 && parts.allSatisfy { p in
        !p.isEmpty && p.count <= 3 && p.allSatisfy(\.isASCII) && p.allSatisfy(\.isNumber) && (Int(p).map { (0...255).contains($0) } ?? false)
    }
}
