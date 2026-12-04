import AppIntents
import QuietrouteKit
import SwiftUI

/// Lets people use Siri, the Shortcuts app and the Action Button without setup.
struct QuietrouteShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: ToggleVpnIntent(),
            phrases: ["Toggle \(.applicationName)", "Turn \(.applicationName) on or off"],
            shortTitle: "Turn On or Off",
            systemImageName: "power"
        )
    }
}

@main
struct QuietrouteApp: App {
    @State private var model: AppModel = {
        #if targetEnvironment(simulator)
        // The simulator can't run VPNs; a stand-in tunnel keeps the app usable there.
        let engine: any VpnEngine = DemoVpnEngine()
        #else
        let tunnel = TunnelVpnEngine()
        #if DEBUG
        if CommandLine.arguments.contains("-quietroute-stop-vpn") { tunnel.forceStop() }
        #endif
        let engine: any VpnEngine = tunnel
        #endif
        let model = AppModel(store: DefaultsStore(), engine: engine, source: VpnGateSource(),
                             trafficCheck: { await trafficGetsThrough() })
        #if DEBUG
        model.debugLog = { debugCheckLog($0) }
        #endif
        return model
    }()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
        }
    }
}

/// After a Full VPN connect: does traffic get out through the tunnel?
@Sendable private func trafficGetsThrough() async -> Bool {
    #if DEBUG
    // For testing the dead-server swap: while `Documents/debug-dead-next` exists, one server
    // "passes no traffic" (after 15 s, so a UI test sees the first server) and the file is removed.
    if (try? FileManager.default.removeItem(at: URL.documentsDirectory.appending(path: "debug-dead-next"))) != nil {
        debugCheckLog("check: pretending this server is dead")
        try? await Task.sleep(for: .seconds(15))
        return false
    }
    let works = await internetReachable()
    debugCheckLog("check: traffic \(works ? "gets through" : "doesn't get through")")
    return works
    #else
    return await internetReachable()
    #endif
}

#if DEBUG
private func debugCheckLog(_ line: String) {
    let url = URL.documentsDirectory.appending(path: "debug-checks.log")
    let text = "\(Date.now.formatted(date: .omitted, time: .standard)) \(line)\n"
    if let h = try? FileHandle(forWritingTo: url) {
        h.seekToEndOfFile(); h.write(Data(text.utf8)); try? h.close()
    } else {
        try? Data(text.utf8).write(to: url)
    }
}
#endif
