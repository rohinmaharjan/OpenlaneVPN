// swift-tools-version: 6.0
import PackageDescription

/// Everything the iOS app does apart from the screens and the tunnel: server list, latency,
/// DNS, speed test and the app model. Plain Swift, tested with `swift test`.
let package = Package(
    name: "OpenlaneKit",
    platforms: [.iOS(.v18), .macOS(.v15)],
    products: [.library(name: "OpenlaneKit", targets: ["OpenlaneKit"])],
    targets: [
        .target(name: "OpenlaneKit"),
        .testTarget(name: "OpenlaneKitTests", dependencies: ["OpenlaneKit"]),
    ]
)
