import Foundation
import Network
import os

/// Downloads a URL as text.
public func httpGetText(_ url: URL) async throws -> String {
    var request = URLRequest(url: url, timeoutInterval: 20)
    request.cachePolicy = .reloadIgnoringLocalCacheData
    let (data, response) = try await URLSession.shared.data(for: request)
    try check(response)
    return String(decoding: data, as: UTF8.self)
}

struct HTTPError: Error { let status: Int }

func check(_ response: URLResponse) throws {
    if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
        throw HTTPError(status: http.statusCode)
    }
}

/// How long a TCP connection to host:port takes, in milliseconds, or nil if it fails or times out.
public func tcpConnectMillis(_ host: String, port: UInt16, timeout: Duration = .milliseconds(2500)) async -> Int? {
    guard let nwPort = NWEndpoint.Port(rawValue: port) else { return nil }
    let params = NWParameters.tcp
    (params.defaultProtocolStack.transportProtocol as? NWProtocolTCP.Options)?.connectionTimeout = 3
    let connection = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: params)
    let queue = DispatchQueue(label: "quietroute.latency")
    let start = ContinuousClock.now
    let finished = OSAllocatedUnfairLock(initialState: false)

    return await withCheckedContinuation { (done: CheckedContinuation<Int?, Never>) in
        @Sendable func finish(_ value: Int?) {
            guard finished.withLock({ f in defer { f = true }; return !f }) else { return }
            connection.stateUpdateHandler = nil
            connection.cancel()
            done.resume(returning: value)
        }
        connection.stateUpdateHandler = { state in
            switch state {
            case .ready:
                let elapsed = ContinuousClock.now - start
                finish(Int(elapsed.components.seconds * 1000 + elapsed.components.attoseconds / 1_000_000_000_000_000))
            case .failed, .cancelled, .waiting:
                finish(nil)
            default:
                break
            }
        }
        connection.start(queue: queue)
        let ms = Int(timeout.components.seconds * 1000 + timeout.components.attoseconds / 1_000_000_000_000_000)
        queue.asyncAfter(deadline: .now() + .milliseconds(ms)) { finish(nil) }
    }
}

/// Moves bytes for the speed test without keeping them: downloads are counted as they arrive and
/// thrown away, uploads come from one shared buffer of zeros. Nothing is cached.
final class SpeedTransport: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private struct Job {
        var bytes: Int64 = 0
        let done: CheckedContinuation<Int64, Error>
    }

    private let lock = NSLock()
    private var jobs: [Int: Job] = [:]
    private var session: URLSession!
    private static let zeros = Data(count: 8_000_000)

    override init() {
        super.init()
        let config = URLSessionConfiguration.ephemeral
        config.requestCachePolicy = .reloadIgnoringLocalAndRemoteCacheData
        config.urlCache = nil
        config.httpMaximumConnectionsPerHost = 8
        config.timeoutIntervalForRequest = 15
        session = URLSession(configuration: config, delegate: self, delegateQueue: nil)
    }

    /// Downloads `url` and returns how many bytes arrived.
    func drain(_ url: URL) async throws -> Int64 {
        try await run(session.dataTask(with: url))
    }

    /// POSTs `size` zero bytes to `url`.
    func upload(_ url: URL, size: Int) async throws -> Int64 {
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        _ = try await run(session.uploadTask(with: request, from: Self.zeros.prefix(size)))
        return Int64(size)
    }

    func cancelAll() {
        session.getAllTasks { $0.forEach { $0.cancel() } }
    }

    private func run(_ task: URLSessionTask) async throws -> Int64 {
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { done in
                lock.withLock { jobs[task.taskIdentifier] = Job(done: done) }
                task.resume()
            }
        } onCancel: {
            task.cancel()
        }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse) async -> URLSession.ResponseDisposition {
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) { return .cancel }
        return .allow
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        lock.withLock { jobs[dataTask.taskIdentifier]?.bytes += Int64(data.count) }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let job = lock.withLock({ jobs.removeValue(forKey: task.taskIdentifier) }) else { return }
        let status = (task.response as? HTTPURLResponse)?.statusCode ?? 0
        if let error {
            job.done.resume(throwing: error)
        } else if !(200..<300).contains(status) {
            job.done.resume(throwing: HTTPError(status: status))
        } else {
            job.done.resume(returning: job.bytes)
        }
    }
}

/// Whether a small page loads: keeps trying for up to `within` seconds, since a fresh tunnel can
/// fail fast for a moment while its routes settle. Any of the probe pages answering is enough.
public func internetReachable(within: TimeInterval = 15) async -> Bool {
    let config = URLSessionConfiguration.ephemeral
    config.timeoutIntervalForRequest = 4
    config.waitsForConnectivity = false
    config.requestCachePolicy = .reloadIgnoringLocalCacheData
    let session = URLSession(configuration: config)
    defer { session.invalidateAndCancel() }
    let probes = ["https://cp.cloudflare.com/generate_204", "https://captive.apple.com/hotspot-detect.html"]
        .compactMap(URL.init(string:))
    let deadline = Date.now.addingTimeInterval(within)
    repeat {
        if Task.isCancelled { return true }
        let ok = await withTaskGroup(of: Bool.self) { group in
            for url in probes {
                group.addTask {
                    guard let (_, response) = try? await session.data(from: url),
                          let http = response as? HTTPURLResponse else { return false }
                    return http.statusCode < 400
                }
            }
            for await ok in group where ok { group.cancelAll(); return true }
            return false
        }
        if ok { return true }
        try? await Task.sleep(for: .seconds(1.5))
    } while Date.now < deadline
    return false
}
