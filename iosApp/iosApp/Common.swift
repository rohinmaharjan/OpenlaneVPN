import QuietrouteKit
import SwiftUI

extension ThemeMode {
    var colorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }
}

extension Quality {
    var color: Color {
        switch self {
        case .great: .green
        case .good: .orange
        case .slow: .red
        case .unknown: .secondary
        }
    }
}

/// Our own measured latency, coloured by how it feels.
struct LatencyBadge: View {
    let ms: Int?

    var body: some View {
        if let ms {
            let color = latencyQuality(ms).color
            Text("\(ms) ms")
                .font(.caption.weight(.semibold).monospacedDigit())
                .foregroundStyle(color)
                .padding(.horizontal, 8)
                .padding(.vertical, 3)
                .background(color.opacity(0.15), in: .capsule)
                .contentTransition(.numericText(value: Double(ms)))
        }
    }
}

func formatMbps(_ v: Double?) -> String {
    guard let v else { return "—" }
    return v < 10 ? v.formatted(.number.precision(.fractionLength(1))) : Int(v).formatted()
}

extension Int64 {
    var bytesText: String { formatted(.byteCount(style: .file)) }
}

extension View {
    /// The main action's button: Liquid Glass on iOS 26, filled before that.
    @ViewBuilder func prominentButtonStyle() -> some View {
        if #available(iOS 26, *) {
            buttonStyle(.glassProminent)
        } else {
            buttonStyle(.borderedProminent)
        }
    }

    /// A rounded card on the grouped background.
    func card() -> some View {
        padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 20))
    }
}

let appVersion: String = {
    let info = Bundle.main.infoDictionary
    let short = info?["CFBundleShortVersionString"] as? String ?? "?"
    let build = info?["CFBundleVersion"] as? String ?? "?"
    return "\(short) (\(build))"
}()
