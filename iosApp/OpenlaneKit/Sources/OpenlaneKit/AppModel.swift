import Foundation

public struct SpeedResult: Codable, Equatable, Sendable {
    public let context: String
    public let pingMs: Int
    public let downMbps: Double
    public let upMbps: Double
}

/// Everything the screens show and do.
@MainActor @Observable
public final class AppModel {
    @ObservationIgnored public let engine: any VpnEngine
    @ObservationIgnored private let store: KeyValueStore
    @ObservationIgnored private let source: any ServerSource

    public var sourceName: String { source.name }

    public private(set) var servers: [Server] = []
    public private(set) var loading = false

    /// Turns true once, after the third successful connect: the UI then asks the App Store for a rating.
    public private(set) var askForReview = false
    public func reviewRequested() { askForReview = false }
    @ObservationIgnored private var wasConnected = false
    /// Successful connects before the app asks for a rating (once).
    public static let reviewAfterConnects = 3

    private func countConnect() {
        guard store.string("reviewAsked") == nil else { return }
        let n = (store.string("connects").flatMap { Int($0) } ?? 0) + 1
        store.set("connects", String(n))
        if n >= Self.reviewAfterConnects {
            store.set("reviewAsked", "1")
            askForReview = true
        }
    }
    public private(set) var loadError: String?
    /// Our own measured latency per server id.
    public var measured: [String: Int] = [:]

    public private(set) var onboarded: Bool
    public private(set) var theme: ThemeMode
    public private(set) var vpnProtocol: VpnProtocol
    public private(set) var autoConnect: Bool
    public private(set) var killSwitch: Bool
    public private(set) var favourites: Set<String>
    private var selectedId: String?

    public private(set) var mode: ConnectMode
    private var dnsId: String
    public private(set) var customDns: String
    /// Measured latency per DNS server IP.
    public private(set) var dnsLatency: [String: Int] = [:]

    public let speedTest = SpeedTest()
    public private(set) var speedHistory: [SpeedResult]

    /// Servers that refused us this session; automatic picks skip them.
    @ObservationIgnored private var failing: Set<String> = []
    /// When we picked the server, the next ones to try if it fails.
    @ObservationIgnored private var fallbacks: [Server] = []
    @ObservationIgnored private var attempting: Server?

    public init(store: KeyValueStore, engine: any VpnEngine, source: any ServerSource) {
        self.store = store
        self.engine = engine
        self.source = source
        onboarded = store.string("onboarded") == "1"
        theme = store.string("theme").flatMap(ThemeMode.init) ?? .system
        vpnProtocol = store.string("protocol").flatMap(VpnProtocol.init) ?? .auto
        autoConnect = store.string("autoConnect") == "1"
        killSwitch = store.string("killSwitch") != "0"
        favourites = Set(store.string("favourites")?.split(separator: "|").map(String.init) ?? [])
        selectedId = store.string("selected")
        mode = store.string("mode").flatMap(ConnectMode.init) ?? .vpn
        dnsId = store.string("dns") ?? DnsChoice.auto.id
        customDns = store.string("customDns") ?? ""
        speedHistory = store.string("speedHistory")
            .flatMap { try? JSONDecoder().decode([SpeedResult].self, from: Data($0.utf8)) } ?? []
        engine.onStateChange = { [weak self] in self?.stateChanged($0) }
    }

    /// Call once at launch.
    public func start() async {
        engine.setKillSwitch(killSwitch)
        Task { await measureDns() }
        await refresh(thenAutoConnect: true)
    }

    // MARK: DNS

    /// Everything the DNS picker lists (Custom only once an address is saved).
    public var dnsChoices: [DnsChoice] {
        [.auto] + DnsChoice.providers + (isIPv4(customDns) ? [.custom(customDns)] : [])
    }

    /// What the user picked; may be `.auto`.
    public var dnsSelection: DnsChoice { dnsChoices.first { $0.id == dnsId } ?? .auto }

    /// The resolver actually used: Automatic resolves to the fastest measured provider.
    public var dnsInUse: DnsChoice { dnsSelection.primary != nil ? dnsSelection : fastestDns }

    /// The quickest of the built-in providers (what Automatic uses).
    public var fastestDns: DnsChoice {
        DnsChoice.providers
            .compactMap { d in d.primary.flatMap { dnsLatency[$0] }.map { (d, $0) } }
            .min { $0.1 < $1.1 }?.0 ?? DnsChoice.providers[0]
    }

    public func dnsLatency(of d: DnsChoice) -> Int? {
        (d.primary ?? fastestDns.primary).flatMap { dnsLatency[$0] }
    }

    public func selectDns(_ d: DnsChoice) {
        dnsId = d.id
        store.set("dns", d.id)
        reconnectIfActive()
    }

    /// Saves a custom resolver and switches to it. Returns false if `ip` isn't an IPv4 address.
    @discardableResult
    public func setCustomDns(_ ip: String) -> Bool {
        let v = ip.trimmingCharacters(in: .whitespaces)
        guard isIPv4(v) else { return false }
        customDns = v
        store.set("customDns", v)
        Task { if let ms = await tcpConnectMillis(v, port: 53) { dnsLatency[v] = ms } }
        selectDns(.custom(v))
        return true
    }

    public func measureDns() async {
        let ips = Set(DnsChoice.providers.compactMap(\.primary) + (isIPv4(customDns) ? [customDns] : []))
        await withTaskGroup(of: (String, Int?).self) { group in
            for ip in ips { group.addTask { (ip, await tcpConnectMillis(ip, port: 53)) } }
            for await (ip, ms) in group { if let ms { dnsLatency[ip] = ms } }
        }
    }

    // MARK: Servers

    /// True when the VPN server is far enough away that DNS only would feel noticeably faster.
    public var vpnLooksSlow: Bool { selected.flatMap(latency(of:)).map { $0 >= 150 } ?? false }

    /// Only our own measurement: the list's ping is taken from its side of the world, not the user's.
    public func latency(of s: Server) -> Int? { measured[s.id] }

    /// The server the user picked, or the fastest one we know of.
    public var selected: Server? { servers.first { $0.id == selectedId } ?? fastest }

    public var fastest: Server? { byLatency().first ?? servers.first }

    public var isAutoPick: Bool { !servers.contains { $0.id == selectedId } }

    private func byLatency() -> [Server] {
        let ranked = servers.compactMap { s in measured[s.id].map { (s, $0) } }.sorted { $0.1 < $1.1 }.map(\.0)
        let working = ranked.filter { !failing.contains($0.id) }
        return working.isEmpty ? ranked : working
    }

    /// Pick a server (nil = fastest). Reconnects if already connected.
    public func select(_ s: Server?) {
        selectedId = s?.id
        store.set("selected", s?.id)
        if mode == .vpn { reconnectIfActive() }
    }

    public func toggleFavourite(_ s: Server) {
        if favourites.contains(s.id) { favourites.remove(s.id) } else { favourites.insert(s.id) }
        store.set("favourites", favourites.sorted().joined(separator: "|"))
    }

    public func refresh(thenAutoConnect: Bool = false) async {
        guard !loading else { return }
        failing.removeAll() // a fresh list gets a fresh chance
        loading = true
        loadError = nil
        if servers.isEmpty {
            servers = source.cached()
            if !servers.isEmpty { Task { await measureLatency() } }
        }
        do {
            let fresh = try await source.fetch()
            if !fresh.isEmpty { servers = fresh }
            if servers.isEmpty { loadError = "No servers are available right now." }
        } catch {
            if servers.isEmpty { loadError = "Couldn't load servers. Check your internet connection." }
        }
        loading = false
        if thenAutoConnect && autoConnect && engine.state == .disconnected { connectNow() }
        await measureLatency()
    }

    /// Times a TCP connection to each server, at most 12 at a time.
    private func measureLatency() async {
        let targets = servers.compactMap { s in s.tcpPort.map { (s.id, s.ip, $0) } }
        await withTaskGroup(of: (String, Int?).self) { group in
            var next = targets.makeIterator()
            func add() {
                guard let (id, ip, port) = next.next() else { return }
                group.addTask { (id, await tcpConnectMillis(ip, port: port)) }
            }
            for _ in 0..<12 { add() }
            for await (id, ms) in group {
                if let ms { measured[id] = ms }
                add()
            }
        }
    }

    // MARK: Connection

    public var canConnect: Bool { mode == .dnsOnly || selected != nil }

    public func toggleConnection() {
        if engine.state.isActive { engine.disconnect() } else { connectNow() }
    }

    private func reconnectIfActive() {
        if engine.state.isActive { connectNow() }
    }

    private func connectNow() {
        switch mode {
        case .vpn:
            guard let first = selected else { return }
            fallbacks = isAutoPick ? Array(byLatency().filter { $0.id != first.id }.prefix(2)) : []
            attempting = first
            engine.connect(first, protocol: vpnProtocol, dns: dnsInUse)
        case .dnsOnly:
            engine.connectDnsOnly(dnsInUse)
        }
    }

    private func stateChanged(_ s: VpnState) {
        let connected = if case .connected = s { true } else { false }
        if connected && !wasConnected { countConnect() }
        wasConnected = connected
        switch s {
        case .failed:
            if let attempting { failing.insert(attempting.id) }
            if mode == .vpn, !fallbacks.isEmpty {
                let next = fallbacks.removeFirst()
                attempting = next
                engine.connect(next, protocol: vpnProtocol, dns: dnsInUse)
            }
        case .connected, .disconnected:
            fallbacks.removeAll()
            attempting = nil
        default:
            break
        }
    }

    // MARK: Settings

    public func finishOnboarding() { onboarded = true; store.set("onboarded", "1") }
    public func replayOnboarding() { onboarded = false; store.set("onboarded", nil) }
    public func updateTheme(_ t: ThemeMode) { theme = t; store.set("theme", t.rawValue) }
    public func updateProtocol(_ p: VpnProtocol) { vpnProtocol = p; store.set("protocol", p.rawValue) }
    public func updateAutoConnect(_ v: Bool) { autoConnect = v; store.set("autoConnect", v ? "1" : "0") }

    public func updateKillSwitch(_ v: Bool) {
        killSwitch = v
        store.set("killSwitch", v ? "1" : "0")
        engine.setKillSwitch(v)
    }

    public func updateMode(_ m: ConnectMode) {
        guard m != mode else { return }
        mode = m
        store.set("mode", m.rawValue)
        reconnectIfActive()
    }

    // MARK: Speed test

    /// What a speed test would measure right now, in words.
    public var speedContext: String {
        if case let .connected(server, _, _, dns) = engine.state {
            return server.map { "VPN · \($0.country)" } ?? "DNS only · \(dns.name)"
        }
        return "Without VPN"
    }

    public func runSpeedTest() {
        let context = speedContext
        speedTest.start { [weak self] result in self?.save(result, context: context) }
    }

    private func save(_ r: SpeedState, context: String) {
        let entry = SpeedResult(context: context, pingMs: r.pingMs ?? 0, downMbps: r.downMbps ?? 0, upMbps: r.upMbps ?? 0)
        speedHistory = Array(([entry] + speedHistory).prefix(5))
        if let data = try? JSONEncoder().encode(speedHistory) { store.set("speedHistory", String(decoding: data, as: UTF8.self)) }
    }
}
