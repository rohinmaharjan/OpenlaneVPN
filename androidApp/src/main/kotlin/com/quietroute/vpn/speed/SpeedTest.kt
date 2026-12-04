package com.quietroute.vpn.speed

import com.quietroute.vpn.data.httpDrain
import com.quietroute.vpn.data.httpUpload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.random.Random
import kotlin.time.TimeSource

enum class SpeedPhase(val label: String) {
    Idle("Ready"), Ping("Ping"), Download("Download"), Upload("Upload"), Done("Done"), Failed("Failed")
}

data class SpeedState(
    val phase: SpeedPhase = SpeedPhase.Idle,
    /** The speed the gauge shows right now (download or upload), in Mbps. */
    val liveMbps: Double = 0.0,
    val pingMs: Int? = null,
    val jitterMs: Int? = null,
    val downMbps: Double? = null,
    val upMbps: Double? = null,
    val bytesUsed: Long = 0,
    val error: String? = null,
) {
    val running get() = phase == SpeedPhase.Ping || phase == SpeedPhase.Download || phase == SpeedPhase.Upload
}

/** Where the bytes go. The default is Cloudflare's public speed test service (nearest edge). */
interface SpeedServer {
    fun downloadUrl(bytes: Long): String
    val uploadUrl: String
    /** Largest single download the server allows. */
    val maxChunk: Long
}

object CloudflareSpeed : SpeedServer {
    override fun downloadUrl(bytes: Long) = "https://speed.cloudflare.com/__down?bytes=$bytes&r=${Random.nextInt(1_000_000)}"
    override val uploadUrl = "https://speed.cloudflare.com/__up"
    override val maxChunk = 25_000_000L
}

/**
 * Ping (median of several tiny requests), then download and upload with a few parallel
 * streams for a fixed time each. Chunk sizes adapt so the gauge moves on slow and fast links.
 * Through a connected tunnel this measures the VPN; otherwise it measures the phone's own connection.
 */
class SpeedTest(
    private val scope: CoroutineScope,
    private val server: SpeedServer = CloudflareSpeed,
    private val downloadSeconds: Double = 8.0,
    private val uploadSeconds: Double = 6.0,
) {
    private val _state = MutableStateFlow(SpeedState())
    val state: StateFlow<SpeedState> = _state
    private var job: Job? = null

    fun start(onDone: (SpeedState) -> Unit = {}) {
        if (_state.value.running) return
        job = scope.launch {
            _state.value = SpeedState(phase = SpeedPhase.Ping)
            try {
                ping()
                transfer(upload = false)
                transfer(upload = true)
                _state.value = _state.value.copy(phase = SpeedPhase.Done, liveMbps = _state.value.downMbps ?: 0.0)
                onDone(_state.value)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(phase = SpeedPhase.Failed, liveMbps = 0.0, error = "The test couldn't reach the speed server. Check your connection and try again.")
            }
        }
    }

    fun stop() {
        job?.cancel()
        _state.value = SpeedState()
    }

    /** Retries a request that failed (for example HTTP 429 when the server is busy), backing off each time. */
    private suspend fun <T> retrying(block: suspend () -> T): T {
        var wait = 300L
        repeat(3) {
            try { return block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) {}
            delay(wait); wait *= 2
        }
        return block()
    }

    private suspend fun ping() {
        retrying { httpDrain(server.downloadUrl(0)) } // warm up: DNS, TLS and keep-alive
        val samples = mutableListOf<Int>()
        repeat(6) {
            val t = TimeSource.Monotonic.markNow()
            retrying { httpDrain(server.downloadUrl(0)) }
            samples += t.elapsedNow().inWholeMilliseconds.toInt()
            _state.value = _state.value.copy(pingMs = samples.sorted()[samples.size / 2])
        }
        val jitter = samples.zipWithNext { a, b -> abs(a - b) }.average().toInt()
        _state.value = _state.value.copy(pingMs = samples.sorted()[samples.size / 2], jitterMs = jitter)
    }

    private suspend fun transfer(upload: Boolean) {
        val streams = if (upload) 3 else 4
        val seconds = if (upload) uploadSeconds else downloadSeconds
        val maxChunk = if (upload) 8_000_000L else server.maxChunk
        val sizes = CHUNK_SIZES.filter { it <= maxChunk }
        _state.value = _state.value.copy(phase = if (upload) SpeedPhase.Upload else SpeedPhase.Download, liveMbps = 0.0)
        val start = TimeSource.Monotonic.markNow()
        var total = 0L
        fun mbps(): Double {
            val s = start.elapsedNow().inWholeMilliseconds / 1000.0
            return if (s <= 0.05) 0.0 else total * 8 / s / 1_000_000
        }
        coroutineScope {
            val ticker = launch {
                while (isActive) {
                    delay(150)
                    _state.value = _state.value.copy(liveMbps = mbps())
                }
            }
            val workers = List(streams) {
                launch {
                    var step = sizes.indexOf(if (upload) 250_000L else 1_000_000L)
                    var failures = 0
                    while (start.elapsedNow().inWholeMilliseconds < seconds * 1000) {
                        val chunk = sizes[step]
                        val n = try {
                            if (upload) { httpUpload(server.uploadUrl, chunk.toInt()); chunk } else httpDrain(server.downloadUrl(chunk))
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            // The server sometimes refuses a size it has seen a lot (HTTP 429). Back off,
                            // try a neighbouring size, and let this stream give up after a few misses.
                            if (++failures >= 6) break
                            delay(200L * failures)
                            step = (step + if (step > 0 && failures % 2 == 0) -1 else 1).coerceIn(0, sizes.lastIndex)
                            continue
                        }
                        failures = 0
                        total += n
                        // Aim for chunks that take about half a second on this link.
                        val target = mbps() * 1_000_000 / 8 / streams * 0.5
                        step = sizes.indexOfLast { it <= target }.coerceAtLeast(0)
                    }
                }
            }
            workers.forEach { it.join() }
            ticker.cancel()
        }
        if (total == 0L) error("No data transferred")
        val result = mbps()
        _state.value = _state.value.copy(
            liveMbps = result,
            downMbps = if (upload) _state.value.downMbps else result,
            upMbps = if (upload) result else _state.value.upMbps,
            bytesUsed = _state.value.bytesUsed + total,
        )
    }
}

/** Round request sizes, like the ones Cloudflare's own test uses. Odd sizes get rate limited sooner. */
private val CHUNK_SIZES = listOf(100_000L, 250_000L, 500_000L, 1_000_000L, 2_000_000L, 3_000_000L, 5_000_000L, 10_000_000L, 25_000_000L)

enum class Verdict(val title: String, val detail: String) {
    Great("Great connection", "Fast enough for 4K streaming, video calls and gaming."),
    Good("Good connection", "Smooth HD video, calls and browsing."),
    Okay("Okay for browsing", "Video may buffer. Try a closer server or DNS only."),
    Slow("Slow connection", "Pick a server with lower latency, or switch to DNS only."),
}

fun verdictFor(s: SpeedState): Verdict? {
    val down = s.downMbps ?: return null
    val ping = s.pingMs ?: 999
    return when {
        down >= 50 && ping < 80 -> Verdict.Great
        down >= 15 && ping < 150 -> Verdict.Good
        down >= 4 -> Verdict.Okay
        else -> Verdict.Slow
    }
}
