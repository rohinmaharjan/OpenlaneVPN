import QuietrouteKit
import SwiftUI
import UIKit

private struct Page {
    let icon: String
    let title: String
    let body: String
}

/// "iPhone" or "iPad", and "iOS" or "iPadOS", so the text matches the device it's read on.
@MainActor private let device = UIDevice.current.model
@MainActor private let system = UIDevice.current.systemName

@MainActor private let pages = [
    Page(icon: "lock.shield.fill", title: "Private by default",
         body: "Quietroute encrypts the traffic between your \(device) and the VPN server, so public Wi-Fi stays private."),
    Page(icon: "globe.americas.fill", title: "Servers around the world",
         body: "Pick a country, or let Quietroute find the fastest server using live latency."),
    Page(icon: "bolt.fill", title: "One tap and you're on",
         body: "When you connect, \(system) asks once to add a VPN configuration. You can turn it off any time."),
]

struct OnboardingView: View {
    @Environment(AppModel.self) private var model
    @State private var page = 0

    private var last: Bool { page == pages.count - 1 }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                TabView(selection: $page) {
                    ForEach(pages.indices, id: \.self) { i in
                        VStack(spacing: 20) {
                            Image(systemName: pages[i].icon)
                                .font(.system(size: 84))
                                .symbolRenderingMode(.hierarchical)
                                .foregroundStyle(.tint)
                                .symbolEffect(.bounce, value: page == i)
                                .frame(height: 120)
                            Text(pages[i].title)
                                .font(.largeTitle.bold())
                                .multilineTextAlignment(.center)
                            Text(pages[i].body)
                                .font(.body)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.center)
                                .frame(maxWidth: 420)
                        }
                        .padding(32)
                        .tag(i)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .always))
                .indexViewStyle(.page(backgroundDisplayMode: .always))

                Button {
                    if last { model.finishOnboarding() } else { withAnimation { page += 1 } }
                } label: {
                    Text(last ? "Get started" : "Continue")
                        .font(.headline)
                        .frame(maxWidth: 420)
                }
                .prominentButtonStyle()
                .controlSize(.large)
                .padding(24)
            }
            .toolbar {
                if !last {
                    Button("Skip") { model.finishOnboarding() }
                }
            }
        }
        .interactiveDismissDisabled()
    }
}
