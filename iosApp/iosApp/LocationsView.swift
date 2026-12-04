import QuietrouteKit
import SwiftUI

struct LocationsView: View {
    @Environment(AppModel.self) private var model
    @Binding var tab: AppTab
    @State private var query = ""
    @State private var favouritesOnly = false

    private var filtered: [Server] {
        model.usableServers.filter { s in
            (!favouritesOnly || model.favourites.contains(s.id))
                && (query.isEmpty || s.country.localizedStandardContains(query) || s.host.localizedStandardContains(query)
                    || s.countryCode.caseInsensitiveCompare(query) == .orderedSame)
        }
    }

    /// Countries A–Z, each one's servers quickest first (unmeasured last).
    private var countries: [(name: String, servers: [Server])] {
        Dictionary(grouping: filtered, by: \.country)
            .map { ($0.key, $0.value.sorted { (model.latency(of: $0) ?? .max) < (model.latency(of: $1) ?? .max) }) }
            .sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
    }

    var body: some View {
        NavigationStack {
            List {
                if query.isEmpty && !favouritesOnly, let fastest = model.fastest {
                    Section {
                        Button { choose(nil) } label: {
                            HStack(spacing: 14) {
                                Image(systemName: "bolt.fill")
                                    .foregroundStyle(.white)
                                    .frame(width: 36, height: 36)
                                    .background(Color.accentColor, in: .circle)
                                VStack(alignment: .leading) {
                                    Text("Fastest server").font(.headline)
                                    Text("\(fastest.flag) \(fastest.country)").font(.subheadline).foregroundStyle(.secondary)
                                }
                                Spacer()
                                LatencyBadge(ms: model.latency(of: fastest))
                                checkmark(model.isAutoPick)
                            }
                        }
                        .tint(.primary)
                    }
                }
                ForEach(countries, id: \.name) { country in
                    Section {
                        ForEach(country.servers) { server in
                            ServerRow(server: server, selected: !model.isAutoPick && model.selected?.id == server.id) {
                                choose(server)
                            }
                        }
                    } header: {
                        Text("\(flagEmoji(country.servers[0].countryCode))  \(country.name)")
                    }
                }
            }
            .listStyle(.insetGrouped)
            .overlay { emptyState }
            .searchable(text: $query, prompt: "Country or server")
            .refreshable { await model.refresh() }
            .navigationTitle("Locations")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Toggle(isOn: $favouritesOnly.animation()) {
                        Label("Favourites", systemImage: favouritesOnly ? "star.fill" : "star")
                    }
                    .toggleStyle(.button)
                }
            }
            .animation(.default, value: model.servers.count)
        }
    }

    @ViewBuilder private var emptyState: some View {
        if model.servers.isEmpty {
            if model.loading {
                ProgressView("Finding servers…")
            } else {
                ContentUnavailableView {
                    Label("No servers", systemImage: "wifi.exclamationmark")
                } description: {
                    Text(model.loadError ?? "Pull down to try again.")
                } actions: {
                    Button("Try again") { Task { await model.refresh() } }
                        .buttonStyle(.bordered)
                }
            }
        } else if model.usableServers.isEmpty {
            ContentUnavailableView {
                Label("No servers", systemImage: "network.slash")
            } description: {
                Text("No servers offer \(model.vpnProtocol.label) right now.")
            } actions: {
                Button("Use Automatic") { model.updateProtocol(.auto) }
                    .buttonStyle(.bordered)
            }
        } else if filtered.isEmpty {
            if !query.isEmpty {
                ContentUnavailableView.search(text: query)
            } else {
                ContentUnavailableView("No favourites yet", systemImage: "star",
                                       description: Text("Swipe a server to the left and tap the star."))
            }
        }
    }

    private func checkmark(_ on: Bool) -> some View {
        Image(systemName: "checkmark")
            .fontWeight(.semibold)
            .foregroundStyle(.tint)
            .opacity(on ? 1 : 0)
    }

    private func choose(_ server: Server?) {
        model.select(server)
        tab = .connect
    }
}

private struct ServerRow: View {
    @Environment(AppModel.self) private var model
    let server: Server
    let selected: Bool
    let choose: () -> Void

    private var favourite: Bool { model.favourites.contains(server.id) }

    var body: some View {
        Button(action: choose) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 4) {
                        Text(server.host).lineLimit(1)
                        if favourite { Image(systemName: "star.fill").font(.caption2).foregroundStyle(.yellow) }
                    }
                    Text("\(server.sessions) users · \(formatMbps(server.speedMbps)) Mbps")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                LatencyBadge(ms: model.latency(of: server))
                Image(systemName: "checkmark")
                    .fontWeight(.semibold)
                    .foregroundStyle(.tint)
                    .opacity(selected ? 1 : 0)
            }
        }
        .tint(.primary)
        .swipeActions {
            Button { model.toggleFavourite(server) } label: {
                Label(favourite ? "Unfavourite" : "Favourite", systemImage: favourite ? "star.slash" : "star")
            }
            .tint(.yellow)
        }
        .contextMenu {
            Button { choose() } label: { Label("Connect", systemImage: "power") }
            Button { model.toggleFavourite(server) } label: {
                Label(favourite ? "Remove from favourites" : "Add to favourites", systemImage: favourite ? "star.slash" : "star")
            }
        }
        .sensoryFeedback(.selection, trigger: favourite)
    }
}
