import QuietrouteKit
import StoreKit
import SwiftUI
import WidgetKit

enum AppTab: Hashable { case connect, locations, speed, settings }

struct RootView: View {
    @Environment(AppModel.self) private var model
    @State private var tab = AppTab.connect
    @Environment(\.requestReview) private var requestReview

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
        .task {
            QuickAction.setHandler { [model] in model.quickToggle() }
            await model.start()
        }
        .onChange(of: model.engine.state, initial: true) { _, state in
            SharedStatus.write(active: state.isActive, text: state.statusText)
            WidgetCenter.shared.reloadAllTimelines()
        }
        .onChange(of: model.askForReview) { _, ask in
            guard ask else { return }
            model.reviewRequested()
            Task {
                try? await Task.sleep(for: .seconds(2)) // let "Protected" show first
                // iOS decides whether the dialog actually appears (at most three times a year).
                requestReview()
            }
        }
    }
}
