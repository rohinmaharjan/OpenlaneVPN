import OpenlaneKit
import SwiftUI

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
