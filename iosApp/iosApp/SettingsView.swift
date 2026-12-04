import QuietrouteKit
import SwiftUI

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @State private var customDns = ""
    @State private var customError = false
    @FocusState private var editingDns: Bool

    var body: some View {
        NavigationStack {
            Form {
                Section("Connection") {
                    Toggle(isOn: Binding(get: { model.autoConnect }, set: { model.updateAutoConnect($0) })) {
                        Label("Auto-connect", systemImage: "bolt.horizontal.circle")
                        Text("Connect when the app opens")
                    }
                    Toggle(isOn: Binding(get: { model.killSwitch }, set: { model.updateKillSwitch($0) })) {
                        Label("Kill switch", systemImage: "shield.lefthalf.filled")
                        Text("Block internet if the VPN drops")
                    }
                    NavigationLink {
                        ProtocolList()
                    } label: {
                        LabeledContent {
                            Text(model.vpnProtocol.label)
                        } label: {
                            Label("Protocol", systemImage: "arrow.left.arrow.right")
                        }
                    }
                    NavigationLink {
                        AutoConnectRulesView()
                    } label: {
                        LabeledContent {
                            Text(autoRulesSummary)
                        } label: {
                            Label("Auto-connect rules", systemImage: "wifi")
                        }
                    }
                    NavigationLink {
                        ProfilesView()
                    } label: {
                        LabeledContent {
                            Text(model.activeProfile?.name ?? (model.profiles.isEmpty ? "None" : "\(model.profiles.count) saved"))
                        } label: {
                            Label("Profiles", systemImage: "bookmark")
                        }
                    }
                    Toggle(isOn: Binding(get: { model.allowLocalNetwork }, set: { model.updateAllowLocalNetwork($0) })) {
                        Label("Local network", systemImage: "network")
                        Text("Reach printers and casting devices on Full VPN")
                    }
                }

                Section("Protection") {
                    NavigationLink {
                        ProtectionView()
                    } label: {
                        LabeledContent {
                            Text(model.protection.label)
                        } label: {
                            Label("Block threats and ads", systemImage: "checkmark.shield")
                        }
                    }
                }

                Section {
                    ForEach(model.dnsChoices) { d in
                        Button { model.selectDns(d) } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(d.name)
                                    Text(detail(d)).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                }
                                Spacer()
                                LatencyBadge(ms: model.dnsLatency(of: d))
                                Image(systemName: "checkmark")
                                    .fontWeight(.semibold)
                                    .foregroundStyle(.tint)
                                    .opacity(d.id == model.dnsSelection.id ? 1 : 0)
                            }
                        }
                        .tint(.primary)
                        .disabled(model.protection != .off)
                    }
                    HStack {
                        TextField("Custom DNS, e.g. 1.1.1.1", text: $customDns)
                            .keyboardType(.decimalPad)
                            .focused($editingDns)
                            .onSubmit(saveCustom)
                            .onChange(of: customDns) { customError = false }
                        Button("Use", action: saveCustom)
                            .disabled(customDns.trimmingCharacters(in: .whitespaces).isEmpty)
                    }
                    if customError {
                        Text("Enter an IPv4 address like 1.1.1.1").font(.caption).foregroundStyle(.red)
                    }
                } header: {
                    Text("DNS")
                } footer: {
                    Text(model.protection == .off
                         ? "Used by Full VPN and DNS only. If the VPN feels slow, switch to DNS only on the Connect screen and pick the lowest number here."
                         : "Protection is on, so it is using \(model.dnsInUse.name) DNS. Turn it off to choose here.")
                }

                Section("Appearance") {
                    Picker("Theme", selection: Binding(get: { model.theme }, set: { model.updateTheme($0) })) {
                        ForEach(ThemeMode.allCases) { Text($0.label).tag($0) }
                    }
                    .pickerStyle(.segmented)
                }

                Section("Servers") {
                    Button {
                        Task { await model.refresh() }
                    } label: {
                        LabeledContent {
                            if model.loading { ProgressView() }
                        } label: {
                            Label("Refresh servers", systemImage: "arrow.clockwise")
                        }
                    }
                    .disabled(model.loading)
                    LabeledContent("Source", value: model.sourceName)
                }

                Section("About") {
                    Button { model.replayOnboarding() } label: {
                        Label("Show welcome screens", systemImage: "play.circle")
                    }
                    Link(destination: URL(string: "https://rohinmaharjan.com.np/quietroute/privacy.html")!) {
                        Label("Privacy policy", systemImage: "hand.raised")
                    }
                    Link(destination: URL(string: "https://github.com/rohinmaharjan/QuietrouteVPN")!) {
                        Label {
                            VStack(alignment: .leading) {
                                Text("Source code")
                                Text("Free software under the GNU GPL").font(.footnote).foregroundStyle(.secondary)
                            }
                        } icon: { Image(systemName: "chevron.left.forwardslash.chevron.right") }
                    }
                    LabeledContent("Version", value: appVersion)
                }
            }
            .navigationTitle("Settings")
            .refreshable { await model.measureDns() }
            .toolbar {
                ToolbarItemGroup(placement: .keyboard) {
                    Spacer()
                    Button("Done") { editingDns = false }
                }
            }
            .onAppear { if customDns.isEmpty { customDns = model.customDns } }
        }
    }

    private var autoRulesSummary: String {
        switch (model.autoRules.onWifi, model.autoRules.onCellular) {
        case (true, true): "Wi-Fi, mobile"
        case (true, false): "Wi-Fi"
        case (false, true): "Mobile"
        case (false, false): "Off"
        }
    }

    private func detail(_ d: DnsChoice) -> String {
        if d == .auto { return "Fastest right now: \(model.fastestDns.name)" }
        if d.secondary != nil { return "\(d.primary ?? "") · \(d.detail)" }
        return d.primary ?? ""
    }

    private func saveCustom() {
        customError = !model.setCustomDns(customDns)
        if !customError { editingDns = false }
    }
}

private struct ProtocolList: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        List(VpnProtocol.allCases) { p in
            let count = model.serverCount(p)
            Button {
                model.updateProtocol(p)
                dismiss()
            } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(p.label)
                        Text(model.servers.isEmpty ? p.detail : "\(p.detail) · \(count) servers")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Image(systemName: "checkmark")
                        .fontWeight(.semibold)
                        .foregroundStyle(.tint)
                        .opacity(p == model.vpnProtocol ? 1 : 0)
                }
            }
            .tint(.primary)
            .disabled(p != model.vpnProtocol && count == 0 && !model.servers.isEmpty)
        }
        .navigationTitle("Protocol")
        .navigationBarTitleDisplayMode(.inline)
    }
}
