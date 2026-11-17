import SwiftUI
import ComposeApp

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        #if targetEnvironment(simulator)
        // The simulator can't run VPNs; the app falls back to demo mode.
        MainViewControllerKt.MainViewController(tunnel: nil)
        #else
        MainViewControllerKt.MainViewController(tunnel: TunnelController())
        #endif
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct ContentView: View {
    var body: some View {
        ComposeView().ignoresSafeArea()
    }
}
