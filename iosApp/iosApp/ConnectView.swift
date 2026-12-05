import QuietrouteKit
import SwiftUI

enum Phase { case off, busy, on, failed }

struct ConnectView: View {
    @Environment(AppModel.self) private var model
    @Binding var tab: AppTab
    @State private var taps = 0
    @Environment(\.horizontalSizeClass) private var widthClass
    @Environment(\.verticalSizeClass) private var heightClass

    /// A full-size iPad window: bigger controls, centred in the height, so the screen isn't half empty.
    private var large: Bool { widthClass == .regular && heightClass == .regular }

    private var state: VpnState { model.engine.state }
    private var dnsMode: Bool { model.mode == .dnsOnly }

    private var phase: Phase {
        switch state {
        case .connected: .on
        case .connecting, .disconnecting: .busy
        case .failed, .blocked: .failed
        case .disconnected: .off
        }
    }

    var body: some View {
        NavigationStack {
            GeometryReader { screen in
                ScrollView {
                    VStack(spacing: large ? 36 : 24) {
                        Picker("Mode", selection: Binding(get: { model.mode }, set: { model.updateMode($0) })) {
                            ForEach(ConnectMode.allCases) { Text($0.label).tag($0) }
                        }
                        .pickerStyle(.segmented)

                        if !dnsMode && model.vpnLooksSlow && phase == .off {
                            slowHint.transition(.move(edge: .top).combined(with: .opacity))
                        }
                        if !dnsMode && model.connectedButNoTraffic && phase == .on {
                            noTrafficHint.transition(.move(edge: .top).combined(with: .opacity))
                        }

                        VStack(spacing: 6) {
                            Text(title)
                                .font(large ? .largeTitle.bold() : .title.bold())
                                .foregroundStyle(titleColor)
                                .contentTransition(.interpolate)
                                .accessibilityIdentifier("connect.status")
                            subtitle
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.center)
                                .accessibilityIdentifier("connect.detail")
                        }
                        .animation(.default, value: phase)

                        PowerButton(phase: phase, enabled: model.canConnect, size: large ? 220 : 156) {
                            taps += 1
                            model.toggleConnection()
                        }
                        .padding(.vertical, 8)

                        stats
                        if dnsMode { dnsCard } else { serverCard }
                    }
                    .padding(large ? 32 : 16)
                    .frame(maxWidth: large ? 680 : 560)
                    .frame(maxWidth: .infinity, minHeight: large ? screen.size.height : nil)
                    .animation(.snappy, value: model.vpnLooksSlow)
                    .animation(.snappy, value: model.connectedButNoTraffic)
                    .animation(.snappy, value: model.mode)
                }
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Quietroute")
            .navigationBarTitleDisplayMode(.inline)
            .sensoryFeedback(.impact(weight: .medium), trigger: taps)
            .sensoryFeedback(trigger: phase) { _, new in
                switch new {
                case .on: .success
                case .failed: .error
                default: nil
                }
            }
        }
    }

    private var title: String {
        switch phase {
        case .on: dnsMode ? "Secure DNS on" : "Protected"
        case .busy: state == .disconnecting ? "Disconnecting" : "Connecting"
        case .failed: if case .blocked = state { "Internet blocked" } else { "Couldn't connect" }
        case .off: "Not protected"
        }
    }

    private var titleColor: Color {
        switch phase {
        case .on: .green
        case .failed: .red
        default: .primary
        }
    }

    @ViewBuilder private var subtitle: some View {
        switch state {
        case let .connected(_, since, _, _): Text(since, style: .timer).monospacedDigit().font(.title3)
        case let .connecting(_, step): Text("\(step)…")
        case let .failed(reason): Text(reason)
        case .blocked: Text("VPN dropped. Kill switch is on, reconnecting…")
        case .disconnecting: Text(dnsMode ? "Turning off secure DNS…" : "Closing the tunnel…")
        case .disconnected: Text(dnsMode ? "Encrypts lookups only. Lighter than a full VPN" : "Tap to connect your device")
        }
    }

    private var slowHint: some View {
        HStack {
            Label("Servers are far away. DNS only is faster.", systemImage: "tortoise")
                .font(.subheadline)
            Spacer()
            Button("Switch") { model.updateMode(.dnsOnly) }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
        }
        .card()
    }

    private var noTrafficHint: some View {
        HStack {
            Label("This server isn't passing traffic.", systemImage: "exclamationmark.triangle")
                .font(.subheadline)
            Spacer()
            Button("Use fastest") { model.useFastestInstead() }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .accessibilityIdentifier("connect.useFastest")
        }
        .card()
    }

    private var stats: some View {
        let on = phase == .on
        let traffic = model.engine.traffic
        return HStack(spacing: 12) {
            if dnsMode {
                Stat(title: "Lookups", value: on ? (traffic.lookups.map { $0.formatted() } ?? (traffic.downBytes + traffic.upBytes).bytesText) : "—",
                     icon: "arrow.up.arrow.down")
                Stat(title: "Encryption", value: model.dnsInUse.id == "custom" ? "Off" : "On", icon: "lock")
            } else {
                Stat(title: "Download", value: on ? traffic.downBytes.bytesText : "—", icon: "arrow.down")
                Stat(title: "Upload", value: on ? traffic.upBytes.bytesText : "—", icon: "arrow.up")
            }
        }
    }

    private var serverCard: some View {
        let live: Server? = switch state {
        case let .connected(server, _, _, _), let .connecting(server, _), let .blocked(server): server
        default: nil
        }
        let server = live ?? model.selected
        let caption = if live != nil, case .connected = state { "Connected to" }
            else if live != nil { "Connecting to" }
            else if model.isAutoPick { "Fastest server" }
            else { "Selected server" }
        return Button { tab = .locations } label: {
            HStack(spacing: 14) {
                Text(server?.flag ?? "🌐").font(.largeTitle)
                VStack(alignment: .leading, spacing: 2) {
                    Text(caption).font(.caption).foregroundStyle(.secondary)
                    if let server {
                        Text(server.country).font(.headline)
                        Text(server.host).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    } else {
                        Text(model.loading ? "Finding servers…" : (model.loadError ?? "No servers")).font(.headline)
                    }
                }
                Spacer()
                LatencyBadge(ms: server.flatMap(model.latency(of:)))
                Image(systemName: "chevron.right").font(.footnote.bold()).foregroundStyle(.tertiary)
            }
            .card()
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("connect.server")
    }

    private var dnsCard: some View {
        let d = model.dnsInUse
        return Button { tab = .settings } label: {
            HStack(spacing: 14) {
                Image(systemName: "server.rack")
                    .font(.title2)
                    .foregroundStyle(.tint)
                    .frame(width: 40)
                VStack(alignment: .leading, spacing: 2) {
                    Text(model.protection != .off ? "DNS · protection on" : model.dnsSelection == .auto ? "Fastest DNS" : "DNS server").font(.caption).foregroundStyle(.secondary)
                    Text(d.name).font(.headline)
                    Text(d.primary ?? "").font(.caption.monospaced()).foregroundStyle(.secondary)
                }
                Spacer()
                LatencyBadge(ms: model.dnsLatency(of: d))
                Image(systemName: "chevron.right").font(.footnote.bold()).foregroundStyle(.tertiary)
            }
            .card()
        }
        .buttonStyle(.plain)
    }
}

private struct Stat: View {
    let title: String
    let value: String
    let icon: String
    @Environment(\.horizontalSizeClass) private var widthClass
    @Environment(\.verticalSizeClass) private var heightClass

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            let large = widthClass == .regular && heightClass == .regular
            Label(title, systemImage: icon).font(large ? .subheadline : .caption).foregroundStyle(.secondary)
            Text(value)
                .font((large ? Font.title : .title3).weight(.semibold).monospacedDigit())
                .contentTransition(.numericText())
                .animation(.default, value: value)
                .accessibilityIdentifier("stat.\(title)")
        }
        .card()
    }
}

/// The big round power button, with a ring that spins while connecting and closes when connected.
private struct PowerButton: View {
    let phase: Phase
    let enabled: Bool
    var size: CGFloat = 156
    let action: () -> Void

    private var tint: Color {
        switch phase {
        case .on: .green
        case .failed: .red
        default: .accentColor
        }
    }

    var body: some View {
        Button(action: action) {
            Image(systemName: "power")
                .font(.system(size: size * 0.385, weight: .semibold))
                .symbolEffect(.pulse, isActive: phase == .busy)
                .frame(width: size, height: size)
                .modifier(PowerFace(tint: tint))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .padding(size * 0.09)
        .background { ring }
        .animation(.smooth(duration: 0.45), value: phase)
        .accessibilityLabel(phase == .off || phase == .failed ? "Connect" : "Disconnect")
        .accessibilityIdentifier("connect.power")
    }

    private var ring: some View {
        TimelineView(.animation(paused: phase != .busy)) { context in
            let spin = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.1) / 1.1 * 360
            ZStack {
                Circle().stroke(tint.opacity(0.15), lineWidth: 6)
                Circle()
                    .trim(from: 0, to: phase == .busy ? 0.28 : phase == .on ? 1 : 0)
                    .stroke(tint, style: StrokeStyle(lineWidth: 6, lineCap: .round))
                    .rotationEffect(.degrees(phase == .busy ? spin : -90))
            }
        }
    }
}

private struct PowerFace: ViewModifier {
    let tint: Color

    func body(content: Content) -> some View {
        if #available(iOS 26, *) {
            content
                .foregroundStyle(.white)
                .glassEffect(.regular.tint(tint).interactive(), in: .circle)
        } else {
            content
                .foregroundStyle(.white)
                .background(tint.gradient, in: .circle)
                .shadow(color: tint.opacity(0.35), radius: 16, y: 6)
        }
    }
}
