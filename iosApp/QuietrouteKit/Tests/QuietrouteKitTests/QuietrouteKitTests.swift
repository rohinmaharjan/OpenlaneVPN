import Foundation
import Testing
@testable import QuietrouteKit

struct ParseTests {
    private func row(_ host: String, _ ip: String, _ cc: String, _ country: String, _ proto: String, score: Int = 100) -> String {
        let config = Data("client\nproto \(proto)\nremote \(ip) 1443\n".utf8).base64EncodedString()
        return "\(host),\(ip),\(score),12,52000000,\(country),\(cc),7,1000,10,10,2weeks,Op,,\(config)"
    }

    @Test func parsesServersAndPorts() {
        let csv = [
            "*vpn_servers",
            "#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64",
            row("a", "1.2.3.4", "KR", "Korea Republic of", "tcp", score: 200),
            row("b", "5.6.7.8", "JP", "Japan", "udp"),
            row("dup", "1.2.3.4", "KR", "Korea Republic of", "tcp", score: 50),
            "*",
        ].joined(separator: "\r\n")
        let list = parseVpnGateCSV(csv)
        #expect(list.count == 2)
        let kr = list[0]
        #expect(kr.host == "a")
        #expect(kr.country == "South Korea")
        #expect(kr.tcpPort == 1443)
        #expect(kr.protocols == [.openVpnTcp])
        #expect(kr.speedMbps == 52)
        #expect(list[1].tcpPort == nil, "UDP servers can't be probed over TCP")
    }

    @Test func flags() {
        #expect(flagEmoji("jp") == "🇯🇵")
        #expect(flagEmoji("??") == "🌐")
    }

    @Test func ipv4() {
        #expect(isIPv4("1.1.1.1"))
        #expect(isIPv4(" 94.140.14.14 "))
        #expect(!isIPv4("256.1.1.1"))
        #expect(!isIPv4("1.1.1"))
        #expect(!isIPv4("dns.google"))
    }

    @Test func verdicts() {
        #expect(verdict(for: SpeedState(pingMs: 20, downMbps: 120)) == .great)
        #expect(verdict(for: SpeedState(pingMs: 120, downMbps: 120)) == .good)
        #expect(verdict(for: SpeedState(pingMs: 300, downMbps: 6)) == .okay)
        #expect(verdict(for: SpeedState(pingMs: 40, downMbps: 1.5)) == .slow)
        #expect(verdict(for: SpeedState()) == nil)
    }
}

@MainActor
struct FallbackTests {
    struct FakeSource: ServerSource {
        let list: [Server]
        let name = "fake"
        func fetch() async throws -> [Server] { list }
    }

    /// Records which servers were tried; the test decides how each attempt ends.
    @MainActor final class FakeEngine: VpnEngine {
        var state: VpnState = .disconnected
        var traffic = Traffic()
        var onStateChange: ((VpnState) -> Void)?
        var tried: [String] = []
        var lastDns: DnsChoice?
        var blocked: Set<String> = []
        func setBlockedDomains(_ domains: Set<String>) { blocked = domains }

        private func emit(_ s: VpnState) { state = s; onStateChange?(s) }
        func connect(_ server: Server, protocol: VpnProtocol, dns: DnsChoice) {
            tried.append(server.id)
            lastDns = dns
            emit(.connecting(server: server, step: "Reaching server"))
        }
        func connectDnsOnly(_ dns: DnsChoice) {}
        func disconnect() { emit(.disconnected) }
        func setKillSwitch(_ on: Bool) {}
        func fail() { emit(.failed("refused")) }
        func reassert() {
            guard case let .connected(server, _, _, _) = state else { return }
            emit(.blocked(server: server))
        }
        func succeed() {
            let server: Server?
            switch state {
            case let .connecting(s, _), let .blocked(s): server = s
            default: return
            }
            emit(.connected(server: server, since: .now, protocol: .openVpnTcp, dns: DnsChoice.providers[0]))
        }
    }

    private func server(_ id: String, _ proto: VpnProtocol = .openVpnTcp) -> Server {
        Server(id: id, countryCode: "JP", country: id, host: id, ip: "192.0.2.1", tcpPort: nil, reportedPingMs: nil,
               speedMbps: 1, sessions: 1, score: 1, protocols: [proto], openVpnConfig: "client", operator: "")
    }

    /// TCP servers t1 and t2 are timed; UDP servers u1 and u2 can't be.
    private func mixedSetup(store: MemoryStore = MemoryStore()) async -> (AppModel, FakeEngine) {
        let engine = FakeEngine()
        let list = [server("u1", .openVpnUdp), server("t1"), server("u2", .openVpnUdp), server("t2")]
        let model = AppModel(store: store, engine: engine, source: FakeSource(list: list))
        await model.refresh()
        model.measured["t1"] = 50
        model.measured["t2"] = 60
        return (model, engine)
    }

    @Test func protocolLimitsTheServersAndFallbacks() async {
        let (model, engine) = await mixedSetup()
        #expect(model.selected?.id == "t1")
        model.updateProtocol(.openVpnUdp)
        #expect(model.usableServers.map(\.id) == ["u1", "u2"])
        model.toggleConnection()
        engine.fail()
        #expect(engine.tried == ["u1", "u2"])
    }

    @Test func aPickedServerReturnsWhenItsProtocolDoes() async {
        let (model, _) = await mixedSetup()
        model.select(model.servers[3])
        model.updateProtocol(.openVpnUdp)
        #expect(model.selected?.id == "u1")
        #expect(model.isAutoPick)
        model.updateProtocol(.auto)
        #expect(model.selected?.id == "t2")
    }

    @Test func changingProtocolReconnectsOnlyWhenTheServerNoLongerFits() async {
        let (model, engine) = await mixedSetup()
        model.toggleConnection()
        engine.succeed()
        model.updateProtocol(.openVpnTcp)
        #expect(engine.tried == ["t1"])
        model.updateProtocol(.openVpnUdp)
        #expect(engine.tried == ["t1", "u1"])
    }

    @Test func aSavedWireGuardChoiceBecomesAutomatic() async {
        let store = MemoryStore()
        store.set("protocol", "wireGuard")
        let (model, _) = await mixedSetup(store: store)
        #expect(model.vpnProtocol == .auto)
    }

    /// Servers a…e, measured fastest first.
    private func setup() async -> (AppModel, FakeEngine) {
        let engine = FakeEngine()
        let list = ["a", "b", "c", "d", "e"].map { server($0) }
        let model = AppModel(store: MemoryStore(), engine: engine, source: FakeSource(list: list))
        await model.refresh()
        for (i, s) in list.enumerated() { model.measured[s.id] = 50 + i * 10 }
        return (model, engine)
    }

    @Test func protectionDecidesTheDnsAndReconnects() async {
        let (model, engine) = await setup()
        model.toggleConnection()
        engine.succeed()
        model.updateProtection(.family)
        #expect(model.dnsInUse.primary == "94.140.14.15")
        #expect(engine.lastDns?.primary == "94.140.14.15")
        #expect(engine.tried.count == 2)
    }

    @Test func aProfileRestoresSettingsWithOneReconnect() async {
        let (model, engine) = await setup()
        model.updateProtection(.malware)
        #expect(model.saveProfile("Safe"))
        let saved = model.profiles[0]
        #expect(model.activeProfile == saved)
        model.updateProtection(.off)
        #expect(model.activeProfile == nil)
        model.toggleConnection()
        engine.succeed()
        model.applyProfile(saved)
        #expect(model.protection == .malware)
        #expect(engine.tried.count == 2)
    }

    @Test func blockedDomainsAreCleanedAndPassedOn() async {
        let (model, engine) = await setup()
        #expect(model.addBlockedDomain("https://www.Example.com/x"))
        #expect(!model.addBlockedDomain("nope"))
        #expect(engine.blocked == ["example.com"])
    }

    @Test func autoPickTriesTheNextTwoFastest() async {
        let (model, engine) = await setup()
        model.toggleConnection()
        engine.fail(); engine.fail(); engine.fail()
        #expect(engine.tried == ["a", "b", "c"]) // then it gives up and shows the error
        #expect(engine.state == .failed("refused"))
    }

    @Test func aChosenServerIsNotSwapped() async {
        let (model, engine) = await setup()
        model.select(model.servers[3])
        model.toggleConnection()
        engine.fail()
        #expect(engine.tried == ["d"])
    }

    @Test func aFailedServerIsSkippedNextTime() async {
        let (model, engine) = await setup()
        model.toggleConnection()
        engine.fail()
        engine.succeed()
        #expect(engine.tried == ["a", "b"])
        model.toggleConnection()
        model.toggleConnection()
        #expect(engine.tried.last == "b")
    }

    @Test func asksForARatingOnceAfterTheThirdConnect() async {
        let (model, engine) = await setup()
        for _ in 1..<AppModel.reviewAfterConnects {
            model.toggleConnection(); engine.succeed(); model.toggleConnection()
        }
        #expect(!model.askForReview)
        model.toggleConnection(); engine.succeed()
        #expect(model.askForReview)
        model.reviewRequested()
        model.toggleConnection(); model.toggleConnection(); engine.succeed()
        #expect(!model.askForReview) // never twice
    }
}

struct FeatureTests {
    private func query(_ name: String) -> Data {
        var d = Data([0x12, 0x34, 0x01, 0, 0, 1, 0, 0, 0, 0, 0, 0])
        for l in name.split(separator: ".") { d.append(UInt8(l.utf8.count)); d.append(contentsOf: l.utf8) }
        d.append(contentsOf: [0, 0, 1, 0, 1])
        return d
    }

    @Test func domainsAreCleanedUp() {
        #expect(normalizeDomain(" https://www.Example.com/path?x=1 ") == "example.com")
        #expect(normalizeDomain("*.ads.example.co.uk:443") == "ads.example.co.uk")
        for bad in ["", "localhost", "1.2.3.4", "-bad.com", "exa mple.com", "a..com"] { #expect(normalizeDomain(bad) == nil) }
    }

    @Test func aBlockedDomainCoversItsSubdomainsOnly() {
        let list: Set<String> = ["example.com"]
        #expect(DnsFilter.isBlocked("A.B.Example.com.", in: list))
        #expect(!DnsFilter.isBlocked("notexample.com", in: list))
        #expect(!DnsFilter.isBlocked("com", in: list))
    }

    @Test func encryptedDnsDiscoveryIsAnsweredLocally() {
        #expect(DnsFilter.answeredLocally("_dns.resolver.arpa"))
        #expect(DnsFilter.answeredLocally("_DNS.Resolver.Arpa."))
        #expect(!DnsFilter.answeredLocally("example.com"))
        #expect(!DnsFilter.answeredLocally("arpa"))
    }

    @Test func blockedReplySaysNoSuchDomain() throws {
        let q = query("ads.example.com")
        #expect(DnsFilter.queriedName(q) == "ads.example.com")
        let r = [UInt8](try #require(DnsFilter.blockedReply(q + Data([0, 0, 41, 16, 0, 0, 0, 0, 0, 0, 0]))))
        #expect(r.count == q.count)
        #expect(Array(r[0..<12]) == [0x12, 0x34, 0x81, 0x83, 0, 1, 0, 0, 0, 0, 0, 0])
        #expect(Array(r[12...]) == Array([UInt8](q)[12...]))
        #expect(DnsFilter.blockedReply(q.prefix(20)) == nil)
    }

    @Test func rulesBecomeOnDemandSteps() {
        let rules = AutoConnectRules(onWifi: true, onCellular: false, trustedWifi: ["Home"])
        #expect(rules.onDemandPlan(killSwitch: false) == [.disconnect(ssids: ["Home"]), .connect(.wifi), .ignoreOthers])
        #expect(rules.onDemandPlan(killSwitch: true) == [.connect(.any)])
        #expect(AutoConnectRules(trustedWifi: ["Home"]).onDemandPlan(killSwitch: false).isEmpty)
    }
}

/// Servers that connect but pass no traffic.
@MainActor
struct DeadServerTests {
    typealias FakeEngine = FallbackTests.FakeEngine

    private func server(_ id: String) -> Server {
        Server(id: id, countryCode: "JP", country: id, host: id, ip: "192.0.2.1", tcpPort: nil, reportedPingMs: nil,
               speedMbps: 1, sessions: 1, score: 1, protocols: [.openVpnTcp], openVpnConfig: "client", operator: "")
    }

    /// Servers a…e, fastest first; traffic gets through every server except the `dead` ones.
    private func setup(dead: Set<String>) async -> (AppModel, FakeEngine) {
        let engine = FakeEngine()
        let list = ["a", "b", "c", "d", "e"].map { server($0) }
        let model = AppModel(store: MemoryStore(), engine: engine, source: FallbackTests.FakeSource(list: list),
                             trafficCheck: { @MainActor in
                                 guard case let .connected(s, _, _, _) = engine.state, let s else { return false }
                                 return !dead.contains(s.id)
                             })
        await model.refresh()
        for (i, s) in list.enumerated() { model.measured[s.id] = 50 + i * 10 }
        return (model, engine)
    }

    /// Connects whatever the engine is trying, then lets the traffic check finish.
    private func connectAndCheck(_ engine: FakeEngine) async {
        engine.succeed()
        for _ in 0..<20 { await Task.yield() }
    }

    @Test func aWorkingServerStays() async {
        let (model, engine) = await setup(dead: [])
        model.toggleConnection()
        await connectAndCheck(engine)
        #expect(engine.tried == ["a"])
        #expect(!model.connectedButNoTraffic)
    }

    @Test func anAutomaticPickMovesOnFromADeadServer() async {
        let (model, engine) = await setup(dead: ["a"])
        model.toggleConnection()
        await connectAndCheck(engine)
        await connectAndCheck(engine)
        #expect(engine.tried == ["a", "b"])
        #expect(!model.connectedButNoTraffic)
        // The dead one is skipped next time too.
        model.toggleConnection(); model.toggleConnection()
        #expect(engine.tried.last == "b")
    }

    @Test func movingOnStopsAfterThreeDeadServers() async {
        let (model, engine) = await setup(dead: ["a", "b", "c", "d", "e"])
        model.toggleConnection()
        for _ in 0..<6 { await connectAndCheck(engine) }
        #expect(engine.tried == ["a", "b", "c", "d"])
        #expect(model.connectedButNoTraffic)
    }

    @Test func aHandPickedDeadServerStaysWithAHint() async {
        let (model, engine) = await setup(dead: ["d"])
        model.select(model.servers[3])
        model.toggleConnection()
        await connectAndCheck(engine)
        #expect(engine.tried == ["d"])
        #expect(model.connectedButNoTraffic)

        model.useFastestInstead()
        await connectAndCheck(engine)
        #expect(engine.tried == ["d", "a"])
        #expect(model.isAutoPick)
        #expect(!model.connectedButNoTraffic)
    }

    @Test func aBriefReconnectDoesNotRestartTheCheck() async {
        let calls = Calls()
        let engine = FakeEngine()
        let list = ["a", "b"].map { server($0) }
        let model = AppModel(store: MemoryStore(), engine: engine, source: FallbackTests.FakeSource(list: list),
                             trafficCheck: { await calls.next() })
        await model.refresh()
        model.measured = ["a": 50, "b": 60]
        model.toggleConnection()
        engine.succeed()               // first check starts (and will say "dead")
        engine.reassert(); engine.succeed() // the tunnel blips and comes back
        for _ in 0..<20 { await Task.yield() }
        #expect(await calls.count == 1)
        await calls.finish(false)
        for _ in 0..<20 { await Task.yield() }
        #expect(engine.tried == ["a", "b"])
    }

    @Test func aDeadVerdictCountsWhileTheTunnelIsReconnecting() async {
        let calls = Calls()
        let engine = FakeEngine()
        let model = AppModel(store: MemoryStore(), engine: engine,
                             source: FallbackTests.FakeSource(list: ["a", "b"].map { server($0) }),
                             trafficCheck: { await calls.next() })
        await model.refresh()
        model.measured = ["a": 50, "b": 60]
        model.toggleConnection()
        engine.succeed()
        engine.reassert() // the check answers while the tunnel is mid-blip
        for _ in 0..<20 { await Task.yield() }
        await calls.finish(false)
        for _ in 0..<20 { await Task.yield() }
        #expect(engine.tried == ["a", "b"])
    }
}

/// A traffic check the test answers by hand.
actor Calls {
    private(set) var count = 0
    private var waiting: [CheckedContinuation<Bool, Never>] = []
    func next() async -> Bool {
        count += 1
        return await withCheckedContinuation { waiting.append($0) }
    }
    func finish(_ result: Bool) { waiting.forEach { $0.resume(returning: result) }; waiting.removeAll() }
}
