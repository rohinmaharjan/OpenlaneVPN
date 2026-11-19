import AppIntents
import OpenlaneKit
import SwiftUI
import WidgetKit

struct StatusEntry: TimelineEntry {
    let date: Date
    let active: Bool
    let text: String
}

struct StatusProvider: TimelineProvider {
    private func entry() -> StatusEntry {
        let s = SharedStatus.read()
        return StatusEntry(date: .now, active: s.active, text: s.text)
    }

    func placeholder(in context: Context) -> StatusEntry { StatusEntry(date: .now, active: false, text: "Not protected") }
    func getSnapshot(in context: Context, completion: @escaping (StatusEntry) -> Void) { completion(entry()) }
    // The app reloads this whenever the connection changes.
    func getTimeline(in context: Context, completion: @escaping (Timeline<StatusEntry>) -> Void) {
        completion(Timeline(entries: [entry()], policy: .never))
    }
}

struct StatusWidgetView: View {
    let entry: StatusEntry

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Openlane").font(.caption).foregroundStyle(.secondary)
            Text(entry.text).font(.headline).lineLimit(2).minimumScaleFactor(0.8)
            Spacer(minLength: 0)
            Button(intent: ToggleVpnIntent()) {
                Label(entry.active ? "Turn off" : "Connect", systemImage: "power")
                    .font(.subheadline.weight(.semibold))
                    .frame(maxWidth: .infinity)
            }
            .tint(entry.active ? .green : .accentColor)
        }
        .containerBackground(.fill.tertiary, for: .widget)
    }
}

struct StatusWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "OpenlaneStatus", provider: StatusProvider()) { StatusWidgetView(entry: $0) }
            .configurationDisplayName("Openlane")
            .description("See your connection and turn it on or off.")
            .supportedFamilies([.systemSmall])
    }
}

struct ToggleControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "OpenlaneToggle") {
            ControlWidgetButton(action: ToggleVpnIntent()) {
                Label("Openlane", systemImage: "power")
            }
        }
        .displayName("Openlane")
        .description("Turn Openlane on or off.")
    }
}

@main
struct OpenlaneWidgets: WidgetBundle {
    var body: some Widget {
        StatusWidget()
        ToggleControl()
    }
}
