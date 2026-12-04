package com.quietroute.vpn.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/** Downloads a URL as text, off the main thread. */
suspend fun httpGetText(url: String): String = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 15_000
    c.readTimeout = 20_000
    try {
        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
        c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }
}

/** How long a TCP connection to ip:port takes, in milliseconds, or null if it fails or times out. */
suspend fun tcpConnectMillis(ip: String, port: Int, timeoutMs: Int): Int? = withContext(Dispatchers.IO) {
    runCatching {
        Socket().use { s ->
            val start = System.nanoTime()
            s.connect(InetSocketAddress(ip, port), timeoutMs)
            ((System.nanoTime() - start) / 1_000_000).toInt()
        }
    }.getOrNull()
}

/** Downloads [url] and throws the body away, returning how many bytes arrived. Never cached. */
suspend fun httpDrain(url: String): Long = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.useCaches = false
    c.connectTimeout = 10_000
    c.readTimeout = 15_000
    try {
        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
        val buf = ByteArray(64 * 1024)
        var total = 0L
        c.inputStream.use { s ->
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                total += n
            }
        }
        total
    } finally {
        c.disconnect()
    }
}

private val zeros = ByteArray(64 * 1024)

/** POSTs [size] bytes of zeros to [url]. */
suspend fun httpUpload(url: String, size: Int): Unit = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.requestMethod = "POST"
    c.doOutput = true
    c.useCaches = false
    c.connectTimeout = 10_000
    c.readTimeout = 15_000
    c.setFixedLengthStreamingMode(size)
    c.setRequestProperty("Content-Type", "application/octet-stream")
    try {
        c.outputStream.use { o ->
            var left = size
            while (left > 0) {
                val n = minOf(left, zeros.size)
                o.write(zeros, 0, n)
                left -= n
            }
        }
        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
        c.inputStream.use { it.readBytes() }
    } finally {
        c.disconnect()
    }
}
