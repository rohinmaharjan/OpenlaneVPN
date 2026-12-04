import Foundation
import Network
import NetworkExtension
import QuietrouteKit

/// DNS only: a tunnel that carries nothing but DNS. iOS sends every lookup to a made-up address
/// inside it (10.111.222.2); we answer by asking the chosen resolver over DNS-over-HTTPS
/// (plain DNS for a custom IP). All other traffic goes straight out.
final class DnsTunnel {
    struct Resolver {
        let primary: String
        let secondary: String?
        let encrypted: Bool
        let blocked: Set<String>

        init(_ cfg: [String: Any]) {
            primary = cfg["quietroute.dns.primary"] as? String ?? "1.1.1.1"
            secondary = cfg["quietroute.dns.secondary"] as? String
            encrypted = cfg["quietroute.dns.encrypted"] as? Bool ?? true
            blocked = Set(cfg["quietroute.dns.blocked"] as? [String] ?? [])
        }

        var servers: [String] { [primary] + (secondary.map { [$0] } ?? []) }
    }

    static let tunnelAddress = "10.111.222.1"
    static let dnsAddress = "10.111.222.2"

    private unowned let provider: NEPacketTunnelProvider
    private let lock = NSLock()
    private var _resolver: Resolver
    var resolver: Resolver {
        get { lock.lock(); defer { lock.unlock() }; return _resolver }
        set { lock.lock(); _resolver = newValue; lock.unlock() }
    }
    private var running = true
    private var bytesIn: Int64 = 0, bytesOut: Int64 = 0, lookups: Int64 = 0
    private var timer: DispatchSourceTimer?
    private let defaults = UserDefaults(suiteName: "group.com.eynoratech.openlanevpn")
    private let session: URLSession = {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 5
        cfg.httpMaximumConnectionsPerHost = 4
        return URLSession(configuration: cfg)
    }()

    init(provider: NEPacketTunnelProvider, resolver: Resolver) {
        self.provider = provider
        self._resolver = resolver
    }

    func start(_ done: @escaping (Error?) -> Void) {
        let settings = NEPacketTunnelNetworkSettings(tunnelRemoteAddress: "127.0.0.1")
        let ipv4 = NEIPv4Settings(addresses: [Self.tunnelAddress], subnetMasks: ["255.255.255.255"])
        ipv4.includedRoutes = [NEIPv4Route(destinationAddress: Self.dnsAddress, subnetMask: "255.255.255.255")]
        settings.ipv4Settings = ipv4
        let dns = NEDNSSettings(servers: [Self.dnsAddress])
        dns.matchDomains = [""] // every lookup, not just some domains
        settings.dnsSettings = dns
        settings.mtu = 1500
        provider.setTunnelNetworkSettings(settings) { [weak self] error in
            guard let self, error == nil else { done(error); return }
            self.readPackets()
            self.startCounting()
            done(nil)
        }
    }

    func stop() {
        running = false
        timer?.cancel()
        session.invalidateAndCancel()
    }

    private func readPackets() {
        provider.packetFlow.readPackets { [weak self] packets, _ in
            guard let self, self.running else { return }
            for p in packets { self.handle(p) }
            self.readPackets()
        }
    }

    private func handle(_ packet: Data) {
        guard let q = DnsPackets.parseQuery(packet) else { return }
        add(out: Int64(packet.count))
        let current = resolver
        if let name = DnsFilter.queriedName(q.payload),
           DnsFilter.answeredLocally(name) || DnsFilter.isBlocked(name, in: current.blocked),
           let answer = DnsFilter.blockedReply(q.payload) {
            debugLog(q.payload, "answered here")
            send(answer, to: q)
            return
        }
        resolve(q.payload, servers: current.servers, encrypted: current.encrypted) { [weak self] answer in
            guard let self, self.running, let answer else { self?.debugLog(q.payload, "no answer"); return }
            let a = [UInt8](answer)
            self.debugLog(q.payload, a.count >= 8 ? "rcode \(a[3] & 0x0F), \(Int(a[6]) << 8 | Int(a[7])) answers" : "short answer")
            self.send(answer, to: q)
        }
    }

    /// Debug builds only: one line per lookup (name, type, outcome) in the app group's
    /// `Library/Caches/dns-debug.log`, kept under 200 KB. Copy it off with `devicectl device copy from
    /// --domain-type appGroupDataContainer --domain-identifier group.com.eynoratech.openlanevpn`.
    private func debugLog(_ query: Data, _ outcome: String) {
        #if DEBUG
        let m = [UInt8](query)
        guard let name = DnsFilter.queriedName(query),
              let dir = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: "group.com.eynoratech.openlanevpn")
        else { return }
        var i = 12
        while i < m.count, m[i] != 0 { i += Int(m[i]) + 1 }
        let type = i + 2 < m.count ? Int(m[i + 1]) << 8 | Int(m[i + 2]) : 0
        let line = "\(Date().formatted(.iso8601.time(includingFractionalSeconds: true))) \(name) type \(type): \(outcome)\n"
        let url = dir.appending(path: "Library/Caches/dns-debug.log")
        lock.lock(); defer { lock.unlock() }
        if let size = try? FileManager.default.attributesOfItem(atPath: url.path)[.size] as? Int, size > 200_000 {
            try? FileManager.default.removeItem(at: url)
        }
        if let h = try? FileHandle(forWritingTo: url) {
            h.seekToEndOfFile(); h.write(Data(line.utf8)); try? h.close()
        } else {
            try? Data(line.utf8).write(to: url)
        }
        #endif
    }

    private func send(_ answer: Data, to q: DnsPackets.Query) {
        let reply = DnsPackets.buildReply(q, answer: answer)
        provider.packetFlow.writePackets([reply], withProtocols: [NSNumber(value: AF_INET)])
        add(in: Int64(reply.count), lookup: true)
    }

    private func resolve(_ query: Data, servers: [String], encrypted: Bool, done: @escaping (Data?) -> Void) {
        guard let server = servers.first else { done(nil); return }
        let next = { self.resolve(query, servers: Array(servers.dropFirst()), encrypted: encrypted, done: done) }
        if encrypted {
            var req = URLRequest(url: URL(string: "https://\(server)/dns-query")!)
            req.httpMethod = "POST"
            req.setValue("application/dns-message", forHTTPHeaderField: "Content-Type")
            req.setValue("application/dns-message", forHTTPHeaderField: "Accept")
            req.httpBody = query
            session.dataTask(with: req) { data, response, _ in
                if let data, (response as? HTTPURLResponse)?.statusCode == 200, data.count >= 12 { done(data) } else { next() }
            }.resume()
        } else {
            udp(query, server: server) { answer in if let answer { done(answer) } else { next() } }
        }
    }

    private func udp(_ query: Data, server: String, done: @escaping (Data?) -> Void) {
        let conn = NWConnection(host: NWEndpoint.Host(server), port: 53, using: .udp)
        let queue = DispatchQueue(label: "quietroute.dns.udp")
        var finished = false
        let finish: (Data?) -> Void = { d in
            queue.async {
                guard !finished else { return }
                finished = true
                conn.cancel()
                done(d)
            }
        }
        conn.stateUpdateHandler = { state in
            if case .failed = state { finish(nil) }
        }
        conn.start(queue: queue)
        conn.send(content: query, completion: .contentProcessed { error in if error != nil { finish(nil) } })
        conn.receiveMessage { data, _, _, _ in finish(data) }
        queue.asyncAfter(deadline: .now() + 4) { finish(nil) }
    }

    private func add(in bytes: Int64 = 0, out: Int64 = 0, lookup: Bool = false) {
        lock.lock()
        bytesIn += bytes; bytesOut += out
        if lookup { lookups += 1 }
        lock.unlock()
    }

    /// Publishes the counters to the app (shared app group) once a second.
    private func startCounting() {
        let t = DispatchSource.makeTimerSource(queue: .global())
        t.schedule(deadline: .now(), repeating: 1)
        t.setEventHandler { [weak self] in
            guard let self else { return }
            self.lock.lock()
            let values = [self.bytesIn, self.bytesOut, self.lookups].map { NSNumber(value: $0) }
            self.lock.unlock()
            self.defaults?.set(values, forKey: "Quietroute.DnsCount")
        }
        t.resume()
        timer = t
    }
}

/// IPv4/UDP DNS packets in and out of the tunnel.
enum DnsPackets {
    struct Query {
        let src: Data, dst: Data, srcPort: UInt16, dstPort: UInt16, payload: Data
    }

    static func parseQuery(_ p: Data) -> Query? {
        let b = [UInt8](p)
        guard b.count >= 28, b[0] >> 4 == 4, b[9] == 17 else { return nil }
        let ihl = Int(b[0] & 0x0F) * 4
        guard ihl >= 20, b.count >= ihl + 8 else { return nil }
        let srcPort = UInt16(b[ihl]) << 8 | UInt16(b[ihl + 1])
        let dstPort = UInt16(b[ihl + 2]) << 8 | UInt16(b[ihl + 3])
        let udpLen = Int(UInt16(b[ihl + 4]) << 8 | UInt16(b[ihl + 5]))
        guard dstPort == 53, udpLen >= 8 + 12, ihl + udpLen <= b.count else { return nil }
        return Query(src: Data(b[12..<16]), dst: Data(b[16..<20]), srcPort: srcPort, dstPort: dstPort,
                     payload: Data(b[(ihl + 8)..<(ihl + udpLen)]))
    }

    static func buildReply(_ q: Query, answer: Data) -> Data {
        let udpLen = 8 + answer.count
        let total = 20 + udpLen
        var b = [UInt8](repeating: 0, count: total)
        b[0] = 0x45
        b[2] = UInt8(total >> 8); b[3] = UInt8(total & 0xFF)
        b[6] = 0x40 // don't fragment
        b[8] = 64   // TTL
        b[9] = 17   // UDP
        b.replaceSubrange(12..<16, with: q.dst)
        b.replaceSubrange(16..<20, with: q.src)
        let sum = checksum(b, 0, 20)
        b[10] = UInt8(sum >> 8); b[11] = UInt8(sum & 0xFF)
        b[20] = UInt8(q.dstPort >> 8); b[21] = UInt8(q.dstPort & 0xFF)
        b[22] = UInt8(q.srcPort >> 8); b[23] = UInt8(q.srcPort & 0xFF)
        b[24] = UInt8(udpLen >> 8); b[25] = UInt8(udpLen & 0xFF)
        // UDP checksum 0: optional over IPv4.
        b.replaceSubrange(28..<total, with: answer)
        return Data(b)
    }

    static func checksum(_ b: [UInt8], _ start: Int, _ len: Int) -> UInt16 {
        var sum: UInt32 = 0
        var i = start
        while i < start + len - 1 { sum += UInt32(b[i]) << 8 | UInt32(b[i + 1]); i += 2 }
        if len % 2 == 1 { sum += UInt32(b[start + len - 1]) << 8 }
        while sum >> 16 != 0 { sum = (sum & 0xFFFF) + (sum >> 16) }
        return ~UInt16(sum)
    }
}
