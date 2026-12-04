import QuietrouteKit
import SwiftUI

/// A text field whose button adds what was typed. `onAdd` returns an error message, or nil when it worked.
private struct AddRow: View {
    let placeholder: String
    let button: String
    var capitalize = false
    let onAdd: (String) -> String?
    @State private var text = ""
    @State private var error: String?
    @FocusState private var focused: Bool

    var body: some View {
        HStack {
            TextField(placeholder, text: $text)
                .textInputAutocapitalization(capitalize ? .words : .never)
                .autocorrectionDisabled()
                .focused($focused)
                .submitLabel(.done)
                .onSubmit(add)
                .onChange(of: text) { error = nil }
            Button(button, action: add)
                .disabled(text.trimmingCharacters(in: .whitespaces).isEmpty)
        }
        if let error {
            Text(error).font(.caption).foregroundStyle(.red)
        }
    }

    private func add() {
        guard !text.trimmingCharacters(in: .whitespaces).isEmpty else { return }
        error = onAdd(text)
        if error == nil { text = ""; focused = false }
    }
}

struct ProtectionView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        List {
            Section {
                ForEach(Protection.allCases) { p in
                    Button { model.updateProtection(p) } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(p.label)
                                Text(p.dns.map { "\(p.detail) · \($0.name)" } ?? p.detail)
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Image(systemName: "checkmark")
                                .fontWeight(.semibold)
                                .foregroundStyle(.tint)
                                .opacity(p == model.protection ? 1 : 0)
                        }
                    }
                    .tint(.primary)
                }
            } footer: {
                Text("Works in Full VPN and DNS only. An app or browser using its own secure DNS can get around it.")
            }

            Section {
                AddRow(placeholder: "example.com", button: "Block") { text in
                    if model.addBlockedDomain(text) { return nil }
                    return model.blockedDomains.count >= maxBlockedDomains
                        ? "You can block up to \(maxBlockedDomains) domains" : "Enter a domain like example.com"
                }
                ForEach(model.blockedDomains.sorted(), id: \.self) { Text($0) }
                    .onDelete { offsets in
                        let list = model.blockedDomains.sorted()
                        offsets.map { list[$0] }.forEach(model.removeBlockedDomain)
                    }
            } header: {
                Text("Your blocked domains")
            } footer: {
                Text(model.mode == .dnsOnly ? "Blocks each domain and everything under it."
                                            : "These work in DNS only. Switch to it on the Connect screen to use them.")
            }
        }
        .navigationTitle("Protection")
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct AutoConnectRulesView: View {
    @Environment(AppModel.self) private var model

    private func binding(_ path: WritableKeyPath<AutoConnectRules, Bool>) -> Binding<Bool> {
        Binding(get: { model.autoRules[keyPath: path] }, set: { value in
            var rules = model.autoRules
            rules[keyPath: path] = value
            model.updateAutoRules(rules)
        })
    }

    var body: some View {
        List {
            Section {
                Toggle("Connect on Wi-Fi", isOn: binding(\.onWifi))
                Toggle("Connect on mobile data", isOn: binding(\.onCellular))
            } footer: {
                Text("iOS follows these even when Quietroute is closed. They start after your next connection, and turning the VPN off pauses them until you connect again.")
            }

            Section {
                AddRow(placeholder: "Wi-Fi name, exactly as shown", button: "Add") { text in
                    let name = text.trimmingCharacters(in: .whitespaces)
                    var rules = model.autoRules
                    rules.trustedWifi.insert(name)
                    model.updateAutoRules(rules)
                    return nil
                }
                ForEach(model.autoRules.trustedWifi.sorted(), id: \.self) { Text($0) }
                    .onDelete { offsets in
                        let list = model.autoRules.trustedWifi.sorted()
                        var rules = model.autoRules
                        offsets.forEach { rules.trustedWifi.remove(list[$0]) }
                        model.updateAutoRules(rules)
                    }
            } header: {
                Text("Trusted Wi-Fi")
            } footer: {
                Text(model.killSwitch
                     ? "Not used while the kill switch is on, because it keeps the VPN on everywhere."
                     : "Rules don't connect on these networks. You can still connect yourself.")
            }
        }
        .navigationTitle("Auto-connect rules")
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct ProfilesView: View {
    @Environment(AppModel.self) private var model

    private func detail(_ p: ConnectionProfile) -> String {
        let place = p.connectMode == .dnsOnly ? "DNS only" : model.servers.first { $0.id == p.serverId }?.country ?? "Fastest server"
        return p.protection == .off ? place : "\(place) · \(p.protection.label)"
    }

    var body: some View {
        List {
            Section {
                AddRow(placeholder: "Name, e.g. Travel", button: "Save", capitalize: true) {
                    model.saveProfile($0) ? nil : "Enter a name"
                }
            } footer: {
                Text("A profile saves your mode, server, protocol, DNS and protection. Tap one to switch to it.")
            }
            if !model.profiles.isEmpty {
                Section("Saved") {
                    ForEach(model.profiles) { p in
                        Button { model.applyProfile(p) } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(p.name)
                                    Text(detail(p)).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                }
                                Spacer()
                                if p.id == model.activeProfile?.id {
                                    Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(.tint)
                                }
                            }
                        }
                        .tint(.primary)
                    }
                    .onDelete { offsets in offsets.map { model.profiles[$0] }.forEach(model.deleteProfile) }
                }
            }
        }
        .navigationTitle("Profiles")
        .navigationBarTitleDisplayMode(.inline)
    }
}
