import OpenlaneKit
import SwiftUI

enum AppTab: Hashable { case connect, locations, speed, settings }

struct RootView: View {
    @Environment(AppModel.self) private var model
    @State private var tab = AppTab.connect

    var body: some View {
        TabView(selection: $tab) {
            Tab("Connect", systemImage: "power", value: .connect) { ConnectView(tab: $tab) }
            Tab("Locations", systemImage: "globe", value: .locations) { LocationsView(tab: $tab) }
            Tab("Speed", systemImage: "speedometer", value: .speed) { SpeedView(tab: $tab) }
            Tab("Settings", systemImage: "gearshape", value: .settings) { SettingsView() }
        }
        // A tab bar on iPhone, a sidebar on iPad.
        .tabViewStyle(.sidebarAdaptable)
        .fullScreenCover(isPresented: .constant(!model.onboarded)) {
            OnboardingView()
                .preferredColorScheme(model.theme.colorScheme)
        }
        .preferredColorScheme(model.theme.colorScheme)
        .task { await model.start() }
    }
}
