package com.openlane.vpn.data

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableData
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.dataWithLength
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import platform.Foundation.NSISOLatin1StringEncoding
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfURL
import platform.posix.AF_INET
import platform.posix.EINPROGRESS
import platform.posix.F_GETFL
import platform.posix.F_SETFL
import platform.posix.O_NONBLOCK
import platform.posix.POLLOUT
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_ERROR
import platform.posix.close
import platform.posix.connect
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.getsockopt
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.sockaddr_in
import platform.posix.socket
import kotlin.time.TimeSource

@OptIn(ExperimentalForeignApi::class)
actual suspend fun httpGetText(url: String): String = withContext(Dispatchers.IO) {
    val nsUrl = NSURL(string = url)
    val data: NSData = NSData.dataWithContentsOfURL(nsUrl) ?: error("download failed")
    (NSString.create(data = data, encoding = NSUTF8StringEncoding)
        ?: NSString.create(data = data, encoding = NSISOLatin1StringEncoding)
        ?: error("unreadable response")).toString()
}

@OptIn(ExperimentalForeignApi::class)
actual suspend fun tcpConnectMillis(ip: String, port: Int, timeoutMs: Int): Int? = withContext(Dispatchers.IO) {
    val fd = socket(AF_INET, SOCK_STREAM, 0)
    if (fd < 0) return@withContext null
    try {
        memScoped {
            fcntl(fd, F_SETFL, fcntl(fd, F_GETFL, 0) or O_NONBLOCK)
            val addr = alloc<sockaddr_in>()
            addr.sin_len = sizeOf<sockaddr_in>().toUByte()
            addr.sin_family = AF_INET.toUByte()
            addr.sin_port = (((port and 0xFF) shl 8) or ((port shr 8) and 0xFF)).toUShort()
            addr.sin_addr.s_addr = ipv4NetworkOrder(ip) ?: return@memScoped null
            val start = TimeSource.Monotonic.markNow()
            val r = connect(fd, addr.ptr.reinterpret(), sizeOf<sockaddr_in>().toUInt())
            if (r != 0 && errno != EINPROGRESS) return@memScoped null
            val pfd = alloc<pollfd>()
            pfd.fd = fd
            pfd.events = POLLOUT.toShort()
            if (poll(pfd.ptr, 1u, timeoutMs) <= 0) return@memScoped null
            val err = alloc<IntVar>()
            val len = alloc<UIntVar>()
            len.value = sizeOf<IntVar>().toUInt()
            getsockopt(fd, SOL_SOCKET, SO_ERROR, err.ptr, len.ptr)
            if (err.value != 0) null else start.elapsedNow().inWholeMilliseconds.toInt()
        }
    } finally {
        close(fd)
    }
}

/** "a.b.c.d" as an in_addr value (network byte order on little-endian iOS devices). */
private fun ipv4NetworkOrder(ip: String): UInt? {
    val p = ip.split('.').map { it.toIntOrNull() ?: return null }
    if (p.size != 4 || p.any { it !in 0..255 }) return null
    return (p[0] or (p[1] shl 8) or (p[2] shl 16) or (p[3] shl 24)).toUInt()
}

/** One ephemeral session (no cache, no cookies) shared by all speed test requests so connections are reused. */
private val speedSession: NSURLSession by lazy {
    val cfg = NSURLSessionConfiguration.ephemeralSessionConfiguration
    cfg.timeoutIntervalForRequest = 15.0
    cfg.HTTPMaximumConnectionsPerHost = 6
    NSURLSession.sessionWithConfiguration(cfg)
}

private suspend fun send(request: NSMutableURLRequest): Long = suspendCancellableCoroutine { cont ->
    request.setValue("OpenlaneVPN/1.0 (iOS) speedtest", forHTTPHeaderField = "User-Agent")
    val task = speedSession.dataTaskWithRequest(request) { data, response, error ->
        val code = (response as? NSHTTPURLResponse)?.statusCode ?: 0
        when {
            error != null -> cont.resumeWithException(IllegalStateException(error.localizedDescription))
            code !in 200..299 -> cont.resumeWithException(IllegalStateException("HTTP $code"))
            else -> cont.resume((data?.length ?: 0u).toLong())
        }
    }
    cont.invokeOnCancellation { task.cancel() }
    task.resume()
}

actual suspend fun httpDrain(url: String): Long {
    val req = NSMutableURLRequest(uRL = NSURL(string = url))
    req.setCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
    return send(req)
}

actual suspend fun httpUpload(url: String, size: Int) {
    val req = NSMutableURLRequest(uRL = NSURL(string = url))
    req.setHTTPMethod("POST")
    req.setValue("application/octet-stream", forHTTPHeaderField = "Content-Type")
    req.setHTTPBody(NSMutableData.dataWithLength(size.toULong()))
    send(req)
}
