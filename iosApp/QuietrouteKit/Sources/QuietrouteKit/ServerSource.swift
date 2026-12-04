import Foundation

/// Where the server list comes from. Add your own (e.g. your WireGuard servers) by conforming to this.
public protocol ServerSource: Sendable {
    var name: String { get }
    func fetch() async throws -> [Server]
    /// The last list fetched, so the app can show servers straight away while it updates.
    func cached() -> [Server]
}

public extension ServerSource {
    func cached() -> [Server] { [] }
}

/// VPN Gate (University of Tsukuba): a free list of volunteer-run public relay servers.
/// Good for trying the app; volunteers may keep logs, so use your own servers for a real launch.
public struct VpnGateSource: ServerSource {
    public let name = "VPN Gate public servers"
    private let url: URL
    private let cacheFile: URL?

    public init(
        url: URL = URL(string: "https://www.vpngate.net/api/iphone/")!,
        cacheFile: URL? = URL.cachesDirectory.appending(path: "vpngate.csv")
    ) {
        self.url = url
        self.cacheFile = cacheFile
    }

    public func fetch() async throws -> [Server] {
        let text = try await httpGetText(url)
        let list = parseVpnGateCSV(text)
        if !list.isEmpty, let cacheFile { try? text.write(to: cacheFile, atomically: true, encoding: .utf8) }
        return list
    }

    public func cached() -> [Server] {
        guard let cacheFile, let text = try? String(contentsOf: cacheFile, encoding: .utf8) else { return [] }
        return parseVpnGateCSV(text)
    }
}

private func readOvpn(_ config: String) -> (proto: String?, port: UInt16?) {
    var proto: String?
    var port: UInt16?
    for raw in config.split(whereSeparator: \.isNewline) {
        let line = raw.trimmingCharacters(in: .whitespaces)
        if line.hasPrefix("proto ") { proto = line.dropFirst(6).trimmingCharacters(in: .whitespaces).lowercased() }
        if line.hasPrefix("remote ") {
            let parts = line.split(whereSeparator: \.isWhitespace)
            if parts.count > 2 { port = UInt16(parts[2]) }
        }
    }
    return (proto, port)
}

public func parseVpnGateCSV(_ text: String) -> [Server] {
    var out: [Server] = []
    for raw in text.split(whereSeparator: \.isNewline) {
        let line = raw.trimmingCharacters(in: .whitespaces)
        if line.isEmpty || line.hasPrefix("*") || line.hasPrefix("#") { continue }
        let f = line.split(separator: ",", omittingEmptySubsequences: false).map(String.init)
        guard f.count >= 15 else { continue }
        let ip = f[1]
        let cc = f[6].uppercased()
        guard !ip.trimmingCharacters(in: .whitespaces).isEmpty, cc.count == 2 else { continue }
        let config = Data(base64Encoded: f[f.count - 1]).map { String(decoding: $0, as: UTF8.self) }
        let info = config.map(readOvpn) ?? (proto: nil, port: nil)
        var protocols = Set<VpnProtocol>()
        switch info.proto {
        case "tcp", "tcp-client": protocols.insert(.openVpnTcp)
        case "udp": protocols.insert(.openVpnUdp)
        default: break
        }
        out.append(Server(
            id: "vpngate:\(f[0]):\(ip)",
            countryCode: cc,
            country: prettyCountry(f[5]),
            host: f[0],
            ip: ip,
            tcpPort: protocols.contains(.openVpnTcp) ? info.port : nil,
            reportedPingMs: Int(f[3]).flatMap { $0 > 0 ? $0 : nil },
            speedMbps: Double(Int64(f[4]) ?? 0) / 1_000_000,
            sessions: Int(f[7]) ?? 0,
            score: Int64(f[2]) ?? 0,
            protocols: protocols,
            openVpnConfig: config,
            operator: f.count == 15 ? f[12] : ""
        ))
    }
    // Duplicate IPs appear now and then; keep the best-scored one.
    return Dictionary(grouping: out, by: \.ip).values
        .compactMap { $0.max { $0.score < $1.score } }
        .sorted { $0.score > $1.score }
}
