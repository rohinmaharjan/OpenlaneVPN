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
    public private(set) var protection: Protection
    public private(set) var blockedDomains: Set<String>
    public private(set) var allowLocalNetwork: Bool
    public private(set) var autoRules: AutoConnectRules
    public private(set) var profiles: [ConnectionProfile]
    private var selectedId: String?
    /// Asked to connect before the server list had loaded.
    @ObservationIgnored private var connectWhenReady = false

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

    /// Whether traffic gets out through the tunnel; asked after each Full VPN connect.
    @ObservationIgnored private let trafficCheck: @Sendable () async -> Bool
    @ObservationIgnored private var checking: Task<Void, Never>?
    /// The server `checking` is about, while it runs.
    @ObservationIgnored private var checkingId: String?
    /// Dead servers swapped since the user last pressed connect (an automatic pick moves on at most this often).
    @ObservationIgnored private var deadSwaps = 0
    public static let maxDeadSwaps = 3
    /// The hand-picked server connected but passes no traffic: the Connect screen offers the fastest one instead.
    public private(set) var connectedButNoTraffic = false
    /// Debug builds: where the app writes what the traffic check decided.
    @ObservationIgnored public var debugLog: ((String) -> Void)?

    public init(store: KeyValueStore, engine: any VpnEngine, source: any ServerSource,
                trafficCheck: @escaping @Sendable () async -> Bool = { true }) {
        self.store = store
        self.engine = engine
        self.source = source
        self.trafficCheck = trafficCheck
        onboarded = store.string("onboarded") == "1"
        theme = store.string("theme").flatMap(ThemeMode.init) ?? .system
        vpnProtocol = store.string("protocol").flatMap(VpnProtocol.init) ?? .auto
        autoConnect = store.string("autoConnect") == "1"
        killSwitch = store.string("killSwitch") != "0"
        favourites = Set(store.string("favourites")?.split(separator: "|").map(String.init) ?? [])
        protection = store.string("protection").flatMap(Protection.init) ?? .off
        blockedDomains = Set(store.string("blockedDomains")?.split(separator: "|").map(String.init) ?? [])
        allowLocalNetwork = store.string("allowLocalNetwork") != "0"
        autoRules = AutoConnectRules(
            onWifi: store.string("autoWifi") == "1",
            onCellular: store.string("autoCellular") == "1",
            trustedWifi: Set(store.string("trustedWifi")?.split(separator: "\n").map(String.init) ?? [])
        )
        profiles = store.string("profiles")
            .flatMap { try? JSONDecoder().decode([ConnectionProfile].self, from: Data($0.utf8)) } ?? []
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
        engine.setBlockedDomains(blockedDomains)
        engine.setAllowLocalNetwork(allowLocalNetwork)
        engine.setAutoRules(autoRules)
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

    /// The resolver actually used: a protection level decides it, else Automatic means the fastest measured provider.
    public var dnsInUse: DnsChoice { protection.dns ?? (dnsSelection.primary != nil ? dnsSelection : fastestDns) }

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
        let ips = Set(DnsChoice.known.compactMap(\.primary) + (isIPv4(customDns) ? [customDns] : []))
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

    /// The servers that offer the protocol chosen in Settings.
    public var usableServers: [Server] { servers.filter(vpnProtocol.matches) }

    public func serverCount(_ p: VpnProtocol) -> Int { servers.filter(p.matches).count }

    /// The server the user picked, or the fastest one we know of.
    public var selected: Server? { usableServers.first { $0.id == selectedId } ?? fastest }

    public var fastest: Server? { ranked().first }

    public var isAutoPick: Bool { !usableServers.contains { $0.id == selectedId } }

    /// Fastest first. UDP servers can't be timed, so they and other unmeasured ones follow in list order.
    private func ranked() -> [Server] {
        let usable = usableServers
        let timed = usable.compactMap { s in measured[s.id].map { (s, $0) } }.sorted { $0.1 < $1.1 }.map(\.0)
        let all = timed + usable.filter { measured[$0.id] == nil }
        let working = all.filter { !failing.contains($0.id) }
        return working.isEmpty ? all : working
    }

    /// Pick a server (nil = fastest). Reconnects if already connected.
    public func select(_ s: Server?) {
        deadSwaps = 0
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
        let wanted = connectWhenReady || (thenAutoConnect && autoConnect)
        connectWhenReady = false
        if wanted && engine.state == .disconnected { connectNow() }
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
        if engine.state.isActive {
            connectWhenReady = false
            engine.disconnect()
        } else if canConnect {
            deadSwaps = 0
            connectNow()
        } else {
            connectWhenReady = true
        }
    }

    /// The widget, Control Center button and Shortcuts.
    public func quickToggle() {
        if onboarded { toggleConnection() }
    }

    private func reconnectIfActive() {
        if engine.state.isActive { connectNow() }
    }

    private func connectNow() {
        checking?.cancel()
        checkingId = nil
        connectedButNoTraffic = false
        switch mode {
        case .vpn:
            guard let first = selected else { return }
            fallbacks = isAutoPick ? Array(ranked().filter { $0.id != first.id }.prefix(2)) : []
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
        case let .connected(server, _, _, _):
            fallbacks.removeAll()
            attempting = nil
            if mode == .vpn, let server { checkTraffic(through: server) }
        case .disconnected:
            fallbacks.removeAll()
            attempting = nil
            checking?.cancel()
            checkingId = nil
            connectedButNoTraffic = false
        default:
            break // a brief reconnect of the same server doesn't stop its check
        }
    }

    /// Some servers accept the connection and then pass nothing, so "Protected" alone proves little.
    /// An automatic pick moves on to the next fastest server; a hand-picked one stays, with a hint.
    private func checkTraffic(through server: Server) {
        if checkingId == server.id { return } // already checking this one
        checking?.cancel()
        connectedButNoTraffic = false
        checkingId = server.id
        let check = trafficCheck
        checking = Task { [weak self] in
            let works = await check()
            guard !Task.isCancelled, let self else { return }
            self.checkingId = nil
            // Still on this server (connected, or briefly reconnecting to it)?
            self.debugLog?("verdict for \(server.host): \(works ? "works" : "dead"), state \(self.engine.state), auto \(self.isAutoPick), swaps \(self.deadSwaps)")
            guard !works, self.liveServer?.id == server.id else { return }
            self.failing.insert(server.id)
            if self.isAutoPick && self.deadSwaps < Self.maxDeadSwaps {
                self.deadSwaps += 1
                self.connectNow()
            } else {
                self.connectedButNoTraffic = true
            }
        }
    }

    /// From the no-traffic hint: give up the hand-picked server for the fastest working one.
    public func useFastestInstead() {
        deadSwaps = 0
        select(nil)
        if !engine.state.isActive { connectNow() }
    }

    // MARK: Settings

    public func finishOnboarding() { onboarded = true; store.set("onboarded", "1") }
    public func replayOnboarding() { onboarded = false; store.set("onboarded", nil) }
    public func updateTheme(_ t: ThemeMode) { theme = t; store.set("theme", t.rawValue) }

    /// The server the tunnel is on or getting onto, if any.
    private var liveServer: Server? {
        switch engine.state {
        case let .connected(server, _, _, _): server
        case let .connecting(server, _): server
        case let .blocked(server): server
        default: nil
        }
    }

    public func updateProtocol(_ p: VpnProtocol) {
        vpnProtocol = p
        store.set("protocol", p.rawValue)
        // Move off the current server only if it doesn't offer the new protocol.
        if mode == .vpn, let live = liveServer, !p.matches(live) { connectNow() }
    }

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

    public func updateProtection(_ p: Protection) {
        guard p != protection else { return }
        protection = p
        store.set("protection", p.rawValue)
        reconnectIfActive()
    }

    /// Adds a domain to the user's own block list. Returns false if it isn't a domain or the list is full.
    @discardableResult
    public func addBlockedDomain(_ text: String) -> Bool {
        guard let domain = normalizeDomain(text) else { return false }
        if !blockedDomains.contains(domain) && blockedDomains.count >= maxBlockedDomains { return false }
        writeBlockedDomains(blockedDomains.union([domain]))
        return true
    }

    public func removeBlockedDomain(_ domain: String) {
        writeBlockedDomains(blockedDomains.subtracting([domain]))
    }

    private func writeBlockedDomains(_ domains: Set<String>) {
        guard domains != blockedDomains else { return }
        blockedDomains = domains
        store.set("blockedDomains", domains.sorted().joined(separator: "|"))
        engine.setBlockedDomains(domains)
        // DNS only swaps the list without dropping; Full VPN doesn't use it.
        if mode == .dnsOnly { reconnectIfActive() }
    }

    public func updateAllowLocalNetwork(_ v: Bool) {
        guard v != allowLocalNetwork else { return }
        allowLocalNetwork = v
        store.set("allowLocalNetwork", v ? "1" : "0")
        engine.setAllowLocalNetwork(v)
        if mode == .vpn { reconnectIfActive() }
    }

    public func updateAutoRules(_ rules: AutoConnectRules) {
        guard rules != autoRules else { return }
        autoRules = rules
        store.set("autoWifi", rules.onWifi ? "1" : "0")
        store.set("autoCellular", rules.onCellular ? "1" : "0")
        store.set("trustedWifi", rules.trustedWifi.sorted().joined(separator: "\n"))
        engine.setAutoRules(rules)
    }

    // MARK: Profiles

    /// The saved profile that matches the current settings, if any.
    public var activeProfile: ConnectionProfile? {
        profiles.first {
            $0.mode == mode.rawValue && $0.serverId == selectedId && $0.vpnProtocol == vpnProtocol.rawValue
                && $0.dnsId == dnsId && $0.protection == protection
        }
    }

    /// Saves the current settings under `name`, replacing a profile of the same name.
    @discardableResult
    public func saveProfile(_ name: String) -> Bool {
        let clean = ConnectionProfile.cleanName(name)
        guard !clean.isEmpty else { return false }
        let old = profiles.firstIndex { $0.name.caseInsensitiveCompare(clean) == .orderedSame }
        let profile = ConnectionProfile(id: old.map { profiles[$0].id } ?? UUID().uuidString, name: clean, mode: mode.rawValue,
                                        serverId: selectedId, vpnProtocol: vpnProtocol.rawValue, dnsId: dnsId, protection: protection)
        if let old { profiles[old] = profile } else { profiles.append(profile) }
        writeProfiles()
        return true
    }

    public func deleteProfile(_ p: ConnectionProfile) {
        profiles.removeAll { $0.id == p.id }
        writeProfiles()
    }

    private func writeProfiles() {
        if let data = try? JSONEncoder().encode(profiles) { store.set("profiles", String(decoding: data, as: UTF8.self)) }
    }

    /// Switches every setting at once, so a running connection changes only one time.
    public func applyProfile(_ p: ConnectionProfile) {
        mode = p.connectMode; store.set("mode", mode.rawValue)
        selectedId = p.serverId; store.set("selected", p.serverId)
        vpnProtocol = VpnProtocol(rawValue: p.vpnProtocol) ?? .auto; store.set("protocol", vpnProtocol.rawValue)
        dnsId = p.dnsId; store.set("dns", p.dnsId)
        protection = p.protection; store.set("protection", p.protection.rawValue)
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
