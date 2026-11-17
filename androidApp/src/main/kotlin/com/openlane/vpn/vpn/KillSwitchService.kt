package com.openlane.vpn.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream

/**
 * The kill switch: a VPN that routes all traffic into a dead end. While it's up, apps can't reach
 * the internet outside the VPN. Openlane itself is left out so OpenVPN can reconnect.
 * Starting the real tunnel replaces it; [stop] removes it.
 */
class KillSwitchService : VpnService() {
    companion object {
        private const val ACTION_BLOCK = "com.openlane.vpn.BLOCK"
        private const val ACTION_UNBLOCK = "com.openlane.vpn.UNBLOCK"
        @Volatile var blocking = false; private set
        /** Called if the user starts another VPN app; then we stop fighting for the VPN slot. */
        @Volatile var onRevoked: (() -> Unit)? = null

        fun block(context: Context) {
            context.startService(Intent(context, KillSwitchService::class.java).setAction(ACTION_BLOCK))
        }

        fun stop(context: Context) {
            if (!blocking) return
            context.startService(Intent(context, KillSwitchService::class.java).setAction(ACTION_UNBLOCK))
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private var drain: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_BLOCK -> open()
            ACTION_UNBLOCK -> { close(); stopSelf() }
        }
        return START_NOT_STICKY
    }

    private fun open() {
        close()
        val fd = try {
            Builder()
                .setSession("Openlane kill switch")
                .addAddress("10.111.223.1", 32)
                .addAddress("fd00:6f6c:6b73::1", 128)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                .addDisallowedApplication(packageName)
                .setBlocking(true)
                .establish()
        } catch (e: Exception) { null } ?: return
        tun = fd
        blocking = true
        // Read and drop everything so apps fail fast instead of filling a queue.
        drain = Thread({
            val input = FileInputStream(fd.fileDescriptor)
            val buf = ByteArray(32767)
            while (!Thread.currentThread().isInterrupted) {
                try { if (input.read(buf) < 0) break } catch (_: Exception) { break }
            }
        }, "openlane-killswitch").apply { start() }
    }

    private fun close() {
        blocking = false
        drain?.interrupt(); drain = null
        try { tun?.close() } catch (_: Exception) {}
        tun = null
    }

    override fun onRevoke() {
        close()
        onRevoked?.invoke()
        super.onRevoke()
    }

    override fun onDestroy() { close(); super.onDestroy() }
}
