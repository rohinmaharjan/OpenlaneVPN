package com.quietroute.vpn.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.quietroute.vpn.model.DnsFilter
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * DNS only: a VPN that carries nothing but DNS. Android sends every app's lookups to a made-up
 * address inside this VPN; we answer them by asking the chosen resolver over HTTPS (encrypted),
 * or plain DNS for a custom IP. All other traffic goes straight out as usual.
 */
class DnsVpnService : VpnService() {

    enum class Status {
        Off, Starting, On, Failed;

        companion object {
            fun from(name: String?) = entries.firstOrNull { it.name == name } ?: Off
        }
    }

    companion object {
        const val ACTION_START = "com.quietroute.vpn.DNS_START"
        const val ACTION_STOP = "com.quietroute.vpn.DNS_STOP"
        private const val EXTRA_PRIMARY = "primary"
        private const val EXTRA_SECONDARY = "secondary"
        private const val EXTRA_ENCRYPTED = "encrypted"
        private const val EXTRA_BLOCKED = "blocked"
        private const val EXTRA_NAME = "name"
        private const val NOTIFICATION_ID = 7101
        private const val TUN_ADDRESS = "10.111.222.1"
        /** The DNS server address apps are told to use; it only exists inside this VPN. */
        private const val FAKE_DNS = "10.111.222.2"

        const val KEY_STATUS = "status"
        const val KEY_NAME = "name"
        const val KEY_LOOKUPS = "lookups"
        const val KEY_BYTES_IN = "bytesIn"
        const val KEY_BYTES_OUT = "bytesOut"
        /** Android's "Block connections without VPN" is on, so only DNS reaches the internet. */
        const val KEY_LOCKDOWN = "lockdown"

        /** False if Android refused to start the service. */
        fun start(context: Context, primary: String, secondary: String?, encrypted: Boolean, blocked: Set<String>, name: String): Boolean =
            runCatching {
                context.startService(Intent(context, DnsVpnService::class.java).setAction(ACTION_START)
                    .putExtra(EXTRA_PRIMARY, primary).putExtra(EXTRA_SECONDARY, secondary).putExtra(EXTRA_ENCRYPTED, encrypted)
                    .putExtra(EXTRA_NAME, name)
                    .putStringArrayListExtra(EXTRA_BLOCKED, ArrayList(blocked)))
            }.isSuccess

        fun stop(context: Context) {
            runCatching { context.startService(Intent(context, DnsVpnService::class.java).setAction(ACTION_STOP)) }
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private val workers = Executors.newFixedThreadPool(8)
    private var status = Status.Off
    private var activeName: String? = null
    private val lookups = AtomicLong()
    private val bytesIn = AtomicLong()
    private val bytesOut = AtomicLong()
    private val host = GuardHost(
        snapshot = {
            Bundle().apply {
                putString(KEY_STATUS, status.name)
                putString(KEY_NAME, activeName)
                putLong(KEY_LOOKUPS, lookups.get())
                putLong(KEY_BYTES_IN, bytesIn.get())
                putLong(KEY_BYTES_OUT, bytesOut.get())
                putBoolean(KEY_LOCKDOWN, lockdown())
            }
        },
        onStop = { shutdown(); stopSelf() },
    )
    private val handler = Handler(Looper.getMainLooper())
    private val publishCounters = object : Runnable {
        override fun run() {
            host.publish()
            handler.postDelayed(this, 1000)
        }
    }

    private fun lockdown(): Boolean =
        status == Status.On && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && runCatching { isLockdownEnabled }.getOrDefault(false)

    private fun setStatus(next: Status) {
        status = next
        host.publish()
    }

    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action == ACTION_GUARD_LINK) host.binder else super.onBind(intent)

    /** Android lets go of us when another of our VPNs replaces this one. */
    override fun onUnbind(intent: Intent?): Boolean {
        if (intent?.action == SERVICE_INTERFACE) { shutdown(); stopSelf() }
        return false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { shutdown(); stopSelf(); return START_NOT_STICKY }
            ACTION_START -> {
                val primary = intent.getStringExtra(EXTRA_PRIMARY) ?: return START_NOT_STICKY
                val resolvers = listOfNotNull(primary, intent.getStringExtra(EXTRA_SECONDARY)).distinct()
                val next = Resolver(resolvers, intent.getBooleanExtra(EXTRA_ENCRYPTED, false))
                blocked = intent.getStringArrayListExtra(EXTRA_BLOCKED)?.toSet().orEmpty()
                activeName = intent.getStringExtra(EXTRA_NAME)
                // Already running: just switch provider, keep the tunnel.
                if (tun != null && reader?.isAlive == true) resolver = next else open(next)
                if (tun != null) ServiceNotification.show(this, NOTIFICATION_ID, "Secure DNS on", activeName ?: "Quietroute")
                host.publish()
                // Asks Android to start this again with the same settings. A Xiaomi test phone didn't.
                return START_REDELIVER_INTENT
            }
        }
        return START_NOT_STICKY
    }

    @Volatile private var resolver: Resolver? = null
    @Volatile private var blocked = emptySet<String>()

    private fun open(next: Resolver) {
        shutdown()
        setStatus(Status.Starting)
        lookups.set(0); bytesIn.set(0); bytesOut.set(0)
        val fd = try {
            Builder()
                .setSession("Quietroute DNS")
                .addAddress(TUN_ADDRESS, 32)
                .addDnsServer(FAKE_DNS)
                .addRoute(FAKE_DNS, 32)
                .setBlocking(true)
                .establish()
        } catch (e: Exception) { null }
        if (fd == null) { setStatus(Status.Failed); return }
        tun = fd
        resolver = next
        reader = Thread({ loop(fd) }, "quietroute-dns").apply { start() }
        setStatus(Status.On)
        handler.postDelayed(publishCounters, 1000)
    }

    private fun loop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        while (!Thread.currentThread().isInterrupted) {
            val n = try { input.read(buf) } catch (_: Exception) { break }
            if (n <= 0) continue
            val query = Packets.parseDnsQuery(buf, n) ?: continue
            lookups.incrementAndGet()
            bytesOut.addAndGet(n.toLong())
            val r = resolver ?: continue
            val list = blocked
            workers.execute {
                val isBlocked = DnsFilter.queriedName(query.payload)?.let { DnsFilter.isBlocked(it, list) } == true
                val answer = (if (isBlocked) DnsFilter.blockedReply(query.payload) else r.resolve(query.payload)) ?: return@execute
                val packet = Packets.buildReply(query, answer)
                bytesIn.addAndGet(packet.size.toLong())
                try { synchronized(output) { output.write(packet) } } catch (_: Exception) {}
            }
        }
    }

    private fun shutdown() {
        handler.removeCallbacks(publishCounters)
        reader?.interrupt(); reader = null
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        ServiceNotification.hide(this)
        setStatus(Status.Off)
    }

    override fun onRevoke() { shutdown(); super.onRevoke() }
    override fun onDestroy() { shutdown(); workers.shutdownNow(); super.onDestroy() }
}

/** Asks the real resolver: DNS over HTTPS to its IP (RFC 8484), or plain UDP for a custom server. */
private class Resolver(private val servers: List<String>, private val encrypted: Boolean) {
    fun resolve(query: ByteArray): ByteArray? {
        for (server in servers) {
            val answer = try {
                when {
                    !encrypted -> udp(server, query)
                    server in tlsOnly -> tls(server, query)
                    else -> https(server, query)
                }
            } catch (_: Exception) { null }
            if (answer != null) return answer
        }
        return null
    }

    /** Servers that refuse DNS over HTTP/1.1 (Quad9 wants HTTP/2), so we use DNS over TLS instead. */
    private val tlsOnly = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    private fun https(server: String, query: ByteArray): ByteArray? {
        val c = URL("https://$server/dns-query").openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 4000
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/dns-message")
        c.setRequestProperty("Accept", "application/dns-message")
        c.outputStream.use { it.write(query) }
        if (c.responseCode == 505) { tlsOnly += server; return tls(server, query) }
        if (c.responseCode != 200) return null
        return c.inputStream.use { it.readBytes() }
    }

    /** DNS over TLS (RFC 7858): port 853, each message prefixed with its length. */
    private fun tls(server: String, query: ByteArray): ByteArray? {
        val socket = javax.net.ssl.SSLSocketFactory.getDefault().createSocket() as javax.net.ssl.SSLSocket
        socket.use { s ->
            s.connect(java.net.InetSocketAddress(server, 853), 4000)
            s.soTimeout = 4000
            s.startHandshake()
            // The certificate must name this IP address, just as it would for HTTPS.
            if (!javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(server, s.session)) return null
            val out = java.io.DataOutputStream(s.outputStream)
            out.writeShort(query.size); out.write(query); out.flush()
            val input = java.io.DataInputStream(s.inputStream)
            val len = input.readUnsignedShort()
            return ByteArray(len).also { input.readFully(it) }
        }
    }

    private fun udp(server: String, query: ByteArray): ByteArray? = DatagramSocket().use { s ->
        s.soTimeout = 4000
        s.send(DatagramPacket(query, query.size, InetAddress.getByName(server), 53))
        val buf = ByteArray(4096)
        val p = DatagramPacket(buf, buf.size)
        s.receive(p)
        buf.copyOf(p.length)
    }
}

/** Just enough IPv4/UDP to read DNS queries off the tunnel and write answers back. */
internal object Packets {
    class Query(val src: ByteArray, val dst: ByteArray, val srcPort: Int, val dstPort: Int, val payload: ByteArray)

    fun parseDnsQuery(b: ByteArray, n: Int): Query? {
        if (n < 28 || (b[0].toInt() shr 4) != 4) return null
        val ihl = (b[0].toInt() and 0x0F) * 4
        if (b[9].toInt() != 17 || n < ihl + 8) return null // UDP only
        val dstPort = u16(b, ihl + 2)
        if (dstPort != 53) return null
        val udpLen = u16(b, ihl + 4)
        val end = minOf(n, ihl + udpLen)
        if (end <= ihl + 8) return null
        return Query(b.copyOfRange(12, 16), b.copyOfRange(16, 20), u16(b, ihl), dstPort, b.copyOfRange(ihl + 8, end))
    }

    fun buildReply(q: Query, payload: ByteArray): ByteArray {
        val total = 20 + 8 + payload.size
        val p = ByteArray(total)
        p[0] = 0x45; p[8] = 64; p[9] = 17
        put16(p, 2, total)
        System.arraycopy(q.dst, 0, p, 12, 4) // from the "DNS server"
        System.arraycopy(q.src, 0, p, 16, 4) // back to the app
        put16(p, 10, checksum(p, 0, 20))
        put16(p, 20, q.dstPort); put16(p, 22, q.srcPort); put16(p, 24, 8 + payload.size)
        // UDP checksum 0 = not used, which IPv4 allows.
        System.arraycopy(payload, 0, p, 28, payload.size)
        return p
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun put16(b: ByteArray, i: Int, v: Int) { b[i] = (v shr 8).toByte(); b[i + 1] = v.toByte() }
    fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i < off + len) { sum += u16(b, i); i += 2 }
        while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }
}
