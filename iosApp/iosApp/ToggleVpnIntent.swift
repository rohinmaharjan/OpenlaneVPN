import AppIntents
import QuietrouteKit

/// Built into both the app and the widget, so the system runs it in the app, which owns the tunnel.
struct ToggleVpnIntent: AppIntent {
    static let title: LocalizedStringResource = "Turn Quietroute On or Off"
    static let description = IntentDescription("Connects Quietroute, or disconnects it if it is on.")
    static let openAppWhenRun = true

    @MainActor
    func perform() async throws -> some IntentResult {
        QuickAction.request()
        return .result()
    }
}
