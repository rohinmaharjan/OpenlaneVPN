import Foundation
import Testing
@testable import OpenlaneKit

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

        private func emit(_ s: VpnState) { state = s; onStateChange?(s) }
        func connect(_ server: Server, protocol: VpnProtocol, dns: DnsChoice) {
            tried.append(server.id)
            emit(.connecting(server: server, step: "Reaching server"))
        }
        func connectDnsOnly(_ dns: DnsChoice) {}
        func disconnect() { emit(.disconnected) }
        func setKillSwitch(_ on: Bool) {}
        func fail() { emit(.failed("refused")) }
        func succeed() {
            guard case let .connecting(server, _) = state else { return }
            emit(.connected(server: server, since: .now, protocol: .openVpnTcp, dns: DnsChoice.providers[0]))
        }
    }

    private func server(_ id: String) -> Server {
        Server(id: id, countryCode: "JP", country: id, host: id, ip: "192.0.2.1", tcpPort: nil, reportedPingMs: nil,
               speedMbps: 1, sessions: 1, score: 1, protocols: [.openVpnTcp], openVpnConfig: "client", operator: "")
    }

    /// Servers a…e, measured fastest first.
    private func setup() async -> (AppModel, FakeEngine) {
        let engine = FakeEngine()
        let list = ["a", "b", "c", "d", "e"].map(server)
        let model = AppModel(store: MemoryStore(), engine: engine, source: FakeSource(list: list))
        await model.refresh()
        for (i, s) in list.enumerated() { model.measured[s.id] = 50 + i * 10 }
        return (model, engine)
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
