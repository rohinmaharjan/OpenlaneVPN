import Foundation

public enum SpeedPhase: String, Sendable {
    case idle, ping, download, upload, done, failed
    public var label: String { self == .idle ? "Ready" : rawValue.capitalized }
}

public struct SpeedState: Equatable, Sendable {
    public var phase: SpeedPhase = .idle
    /// The speed the gauge shows right now (download or upload), in Mbps.
    public var liveMbps: Double = 0
    public var pingMs: Int?
    public var jitterMs: Int?
    public var downMbps: Double?
    public var upMbps: Double?
    public var bytesUsed: Int64 = 0
    public var error: String?

    public init(phase: SpeedPhase = .idle, pingMs: Int? = nil, downMbps: Double? = nil, upMbps: Double? = nil) {
        self.phase = phase; self.pingMs = pingMs; self.downMbps = downMbps; self.upMbps = upMbps
    }

    public var running: Bool { phase == .ping || phase == .download || phase == .upload }
}

/// Where the bytes go. The default is Cloudflare's public speed test service (nearest edge).
public protocol SpeedServer: Sendable {
    func downloadURL(bytes: Int64) -> URL
    var uploadURL: URL { get }
    /// Largest single download the server allows.
    var maxChunk: Int64 { get }
}

public struct CloudflareSpeed: SpeedServer {
    public init() {}
    public func downloadURL(bytes: Int64) -> URL {
        URL(string: "https://speed.cloudflare.com/__down?bytes=\(bytes)&r=\(Int.random(in: 0..<1_000_000))")!
    }
    public let uploadURL = URL(string: "https://speed.cloudflare.com/__up")!
    public let maxChunk: Int64 = 25_000_000
}

/// Round request sizes, like the ones Cloudflare's own test uses. Odd sizes get rate limited sooner.
private let chunkSizes: [Int64] = [100_000, 250_000, 500_000, 1_000_000, 2_000_000, 3_000_000, 5_000_000, 10_000_000, 25_000_000]

/// Ping (median of several tiny requests), then download and upload with a few parallel streams
/// for a fixed time each. Chunk sizes adapt so the gauge moves on slow and fast links. Through a
/// connected tunnel this measures the VPN; otherwise the phone's own connection.
@MainActor @Observable
public final class SpeedTest {
    public private(set) var state = SpeedState()
    @ObservationIgnored private let server: any SpeedServer
    @ObservationIgnored private let transport = SpeedTransport()
    @ObservationIgnored private let downloadTime: Duration
    @ObservationIgnored private let uploadTime: Duration
    @ObservationIgnored private var job: Task<Void, Never>?

    public init(server: any SpeedServer = CloudflareSpeed(), downloadTime: Duration = .seconds(8), uploadTime: Duration = .seconds(6)) {
        self.server = server
        self.downloadTime = downloadTime
        self.uploadTime = uploadTime
    }

    public func start(onDone: @escaping @MainActor (SpeedState) -> Void = { _ in }) {
        guard !state.running else { return }
        job = Task {
            state = SpeedState(phase: .ping)
            do {
                try await ping()
                try await transfer(upload: false)
                try await transfer(upload: true)
                state.phase = .done
                state.liveMbps = state.downMbps ?? 0
                onDone(state)
            } catch is CancellationError {
            } catch {
                guard !Task.isCancelled else { return }
                state.phase = .failed
                state.liveMbps = 0
                state.error = "The test couldn't reach the speed server. Check your connection and try again."
            }
        }
    }

    public func stop() {
        job?.cancel()
        transport.cancelAll()
        state = SpeedState()
    }

    /// Retries a request that failed (for example HTTP 429 when the server is busy), backing off each time.
    private func retrying<T: Sendable>(_ body: () async throws -> T) async throws -> T {
        var wait = Duration.milliseconds(300)
        for _ in 0..<3 {
            if let value = try? await body() { return value }
            try Task.checkCancellation()
            try await Task.sleep(for: wait)
            wait *= 2
        }
        return try await body()
    }

    private func ping() async throws {
        _ = try await retrying { try await transport.drain(server.downloadURL(bytes: 0)) } // warm up DNS, TLS, keep-alive
        var samples: [Int] = []
        for _ in 0..<6 {
            let start = ContinuousClock.now
            _ = try await retrying { try await transport.drain(server.downloadURL(bytes: 0)) }
            samples.append((ContinuousClock.now - start).milliseconds)
            state.pingMs = samples.sorted()[samples.count / 2]
        }
        let jitter = zip(samples, samples.dropFirst()).map { abs($0 - $1) }
        state.jitterMs = jitter.reduce(0, +) / max(jitter.count, 1)
    }

    private func transfer(upload: Bool) async throws {
        let streams = upload ? 3 : 4
        let limit = upload ? uploadTime : downloadTime
        let maxChunk: Int64 = upload ? 8_000_000 : server.maxChunk
        let sizes = chunkSizes.filter { $0 <= maxChunk }
        state.phase = upload ? .upload : .download
        state.liveMbps = 0
        let tally = Tally()

        let ticker = Task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(150))
                state.liveMbps = tally.mbps()
            }
        }
        defer { ticker.cancel() }

        await withTaskGroup(of: Void.self) { group in
            for _ in 0..<streams {
                group.addTask { await self.stream(upload: upload, sizes: sizes, streams: streams, limit: limit, tally: tally) }
            }
        }
        try Task.checkCancellation()
        guard tally.bytes > 0 else { throw HTTPError(status: 0) }
        let result = tally.mbps()
        state.liveMbps = result
        if upload { state.upMbps = result } else { state.downMbps = result }
        state.bytesUsed += tally.bytes
    }
}

extension SpeedTest {
    /// One of the parallel streams: requests chunk after chunk until the time is up.
    fileprivate func stream(upload: Bool, sizes: [Int64], streams: Int, limit: Duration, tally: Tally) async {
        var step = sizes.firstIndex(of: upload ? 250_000 : 1_000_000) ?? 0
        var failures = 0
        while ContinuousClock.now - tally.start < limit, !Task.isCancelled {
            let chunk = sizes[step]
            do {
                let n = upload
                    ? try await transport.upload(server.uploadURL, size: Int(chunk))
                    : try await transport.drain(server.downloadURL(bytes: chunk))
                failures = 0
                tally.bytes += n
            } catch {
                // The server sometimes refuses a size it has seen a lot (HTTP 429). Back off,
                // try a neighbouring size, and let this stream give up after a few misses.
                failures += 1
                if failures >= 6 || Task.isCancelled { return }
                try? await Task.sleep(for: .milliseconds(200 * failures))
                step = min(max(step + (step > 0 && failures % 2 == 0 ? -1 : 1), 0), sizes.count - 1)
                continue
            }
            // Aim for chunks that take about half a second on this link.
            let target = tally.mbps() * 1_000_000 / 8 / Double(streams) * 0.5
            step = sizes.lastIndex { Double($0) <= target } ?? 0
        }
    }
}

/// Bytes moved since `start`, shared by the parallel streams of one transfer.
@MainActor
private final class Tally {
    let start = ContinuousClock.now
    var bytes: Int64 = 0

    func mbps() -> Double {
        let s = Double((ContinuousClock.now - start).milliseconds) / 1000
        return s <= 0.05 ? 0 : Double(bytes) * 8 / s / 1_000_000
    }
}

extension Duration {
    var milliseconds: Int { Int(components.seconds * 1000 + components.attoseconds / 1_000_000_000_000_000) }
}

public enum Verdict: Sendable {
    case great, good, okay, slow

    public var title: String {
        switch self {
        case .great: "Great connection"
        case .good: "Good connection"
        case .okay: "Okay for browsing"
        case .slow: "Slow connection"
        }
    }

    public var detail: String {
        switch self {
        case .great: "Fast enough for 4K streaming, video calls and gaming."
        case .good: "Smooth HD video, calls and browsing."
        case .okay: "Video may buffer. Try a closer server or DNS only."
        case .slow: "Pick a server with lower latency, or switch to DNS only."
        }
    }
}

public func verdict(for s: SpeedState) -> Verdict? {
    guard let down = s.downMbps else { return nil }
    let ping = s.pingMs ?? 999
    if down >= 50 && ping < 80 { return .great }
    if down >= 15 && ping < 150 { return .good }
    if down >= 4 { return .okay }
    return .slow
}
