import AppIntents
import OpenlaneKit
import SwiftUI

/// Lets people use Siri, the Shortcuts app and the Action Button without setup.
struct OpenlaneShortcuts: AppShortcutsProvider {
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
struct OpenlaneApp: App {
    @State private var model: AppModel = {
        #if targetEnvironment(simulator)
        // The simulator can't run VPNs; a stand-in tunnel keeps the app usable there.
        let engine: any VpnEngine = DemoVpnEngine()
        #else
        let engine: any VpnEngine = TunnelVpnEngine()
        #endif
        return AppModel(store: DefaultsStore(), engine: engine, source: VpnGateSource())
    }()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
        }
    }
}
