import QuietrouteKit
import SwiftUI

struct SpeedView: View {
    @Environment(AppModel.self) private var model
    @Binding var tab: AppTab

    private var test: SpeedState { model.speedTest.state }

    /// The gauge's top end: the first round step above the speed shown.
    private var scale: Double {
        [10, 50, 100, 250, 500, 1000].first { $0 >= test.liveMbps } ?? 1000
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    VStack(spacing: 20) {
                        Gauge(value: min(test.liveMbps, scale), in: 0...scale) {
                            Text("Mbps")
                        } currentValueLabel: {
                            Text(formatMbps(test.running || test.phase == .done ? test.liveMbps : nil))
                                .contentTransition(.numericText())
                        } minimumValueLabel: {
                            Text("0")
                        } maximumValueLabel: {
                            Text(Int(scale).formatted())
                        }
                        .gaugeStyle(.accessoryCircular)
                        .tint(Gradient(colors: [.blue, .teal, .green]))
                        .scaleEffect(2.6)
                        .frame(height: 170)
                        .animation(.smooth, value: test.liveMbps)
                        .animation(.smooth, value: scale)

                        Text(test.running ? "\(test.phase.label)…" : test.phase == .done ? "Download speed" : "Mbps")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)

                        Button {
                            test.running ? model.speedTest.stop() : model.runSpeedTest()
                        } label: {
                            Text(test.running ? "Stop" : test.phase == .idle ? "Start test" : "Test again")
                                .frame(maxWidth: 240)
                        }
                        .prominentButtonStyle()
                        .controlSize(.large)
                        .tint(test.running ? .red : .accentColor)
                        .accessibilityIdentifier("speed.start")
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                } footer: {
                    Text("Measuring: \(model.speedContext)")
                        .frame(maxWidth: .infinity)
                }

                Section {
                    HStack {
                        Metric(title: "Ping", value: test.pingMs.map(String.init) ?? "—", unit: "ms")
                        Divider()
                        Metric(title: "Download", value: formatMbps(test.downMbps), unit: "Mbps")
                        Divider()
                        Metric(title: "Upload", value: formatMbps(test.upMbps), unit: "Mbps")
                    }
                    if let jitter = test.jitterMs {
                        LabeledContent("Jitter", value: "\(jitter) ms")
                    }
                    if test.bytesUsed > 0 {
                        LabeledContent("Data used", value: test.bytesUsed.bytesText)
                    }
                }

                if let error = test.error {
                    Section {
                        Label(error, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.red)
                    }
                }

                if !test.running, let v = verdict(for: test) {
                    Section {
                        Label {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(v.title).font(.headline)
                                Text(v.detail).font(.subheadline).foregroundStyle(.secondary)
                            }
                        } icon: {
                            Image(systemName: v.icon).foregroundStyle(v.color)
                        }
                        if v == .okay || v == .slow {
                            Button("Choose a closer server") { tab = .locations }
                        }
                    }
                }

                if !model.speedHistory.isEmpty {
                    Section("Recent") {
                        ForEach(Array(model.speedHistory.enumerated()), id: \.offset) { _, r in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(r.context).font(.subheadline.weight(.medium))
                                HStack(spacing: 14) {
                                    Label(formatMbps(r.downMbps), systemImage: "arrow.down")
                                    Label(formatMbps(r.upMbps), systemImage: "arrow.up")
                                    Label("\(r.pingMs) ms", systemImage: "timer")
                                }
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
            .navigationTitle("Speed test")
            .sensoryFeedback(.success, trigger: test.phase) { _, new in new == .done }
        }
    }
}

private struct Metric: View {
    let title: String
    let value: String
    let unit: String

    var body: some View {
        VStack(spacing: 2) {
            Text(title).font(.caption).foregroundStyle(.secondary)
            Text(value)
                .font(.title2.weight(.semibold).monospacedDigit())
                .contentTransition(.numericText())
                .animation(.default, value: value)
            Text(unit).font(.caption2).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
    }
}

extension Verdict {
    var icon: String {
        switch self {
        case .great: "checkmark.seal.fill"
        case .good: "hand.thumbsup.fill"
        case .okay: "exclamationmark.circle.fill"
        case .slow: "tortoise.fill"
        }
    }

    var color: Color {
        switch self {
        case .great: .green
        case .good: .teal
        case .okay: .orange
        case .slow: .red
        }
    }
}
