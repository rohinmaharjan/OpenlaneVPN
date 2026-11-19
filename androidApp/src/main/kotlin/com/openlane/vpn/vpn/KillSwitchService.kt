package com.openlane.vpn.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.openlane.vpn.model.AppRouting
import de.blinkt.openvpn.core.ConnectionStatus
import de.blinkt.openvpn.core.IServiceStatus
import de.blinkt.openvpn.core.IStatusCallbacks
import de.blinkt.openvpn.core.LogItem
import de.blinkt.openvpn.core.OpenVPNService
import de.blinkt.openvpn.core.OpenVPNStatusService
import java.io.FileInputStream

/**
 * The kill switch: a VPN that routes all traffic into a dead end. While it's up, apps can't reach
 * the internet outside the VPN. Openlane itself is left out so OpenVPN can reconnect, and so are
 * apps split tunneling keeps off the VPN. It runs in the `:guard` process, so the block holds if
 * the app dies, and ends by itself when the real tunnel takes over the VPN.
 *
 * While the tunnel is up it also watches OpenVPN, so it can raise the block with the app closed.
 */
class KillSwitchService : VpnService() {
    companion object {
        private const val ACTION_BLOCK = "com.openlane.vpn.BLOCK"
        private const val ACTION_UNBLOCK = "com.openlane.vpn.UNBLOCK"
        private const val ACTION_WATCH = "com.openlane.vpn.WATCH"
        private const val EXTRA_APPS = "apps"
        private const val EXTRA_EXCLUDED = "excluded"
        private const val NOTIFICATION_ID = 7102
        const val KEY_BLOCKING = "blocking"
        const val KEY_WATCHING = "watching"
        /** Another VPN app took the VPN slot. */
        const val KEY_REVOKED = "revoked"

        fun block(context: Context, routing: AppRouting) = send(context, ACTION_BLOCK, routing)

        /** The tunnel is up: lift any block and guard the tunnel from now on. */
        fun watch(context: Context, routing: AppRouting) = send(context, ACTION_WATCH, routing)

        private fun send(context: Context, action: String, routing: AppRouting) {
            runCatching {
                context.startService(
                    Intent(context, KillSwitchService::class.java)
                        .setAction(action)
                        .putStringArrayListExtra(EXTRA_APPS, ArrayList(routing.apps))
                        .putExtra(EXTRA_EXCLUDED, routing.listedAreExcluded),
                )
            }
        }

        fun stop(context: Context) {
            runCatching { context.startService(Intent(context, KillSwitchService::class.java).setAction(ACTION_UNBLOCK)) }
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private var drain: Thread? = null
    private var blocking = false
    private var revoked = false
    private var watching = false
    private var apps: List<String> = emptyList()
    private var listedAreExcluded = true
    private var lastStartId = 0
    private val tunnel = TunnelWatch()
    private val main = Handler(Looper.getMainLooper())
    private val host = GuardHost(
        snapshot = {
            Bundle().apply {
                putBoolean(KEY_BLOCKING, blocking)
                putBoolean(KEY_WATCHING, watching)
                putBoolean(KEY_REVOKED, revoked)
            }
        },
        onStop = { stopAll() },
    )

    private val statusCallback = object : IStatusCallbacks.Stub() {
        override fun newLogItem(item: LogItem?) {}
        override fun updateStateString(state: String?, msg: String?, resid: Int, level: ConnectionStatus?, intent: Intent?) {
            main.post { onTunnelLevel(level) }
        }
        override fun updateByteCount(inBytes: Long, outBytes: Long) {}
        override fun connectedVPN(uuid: String?) {}
        override fun notifyProfileVersionChanged(uuid: String?, version: Int) {}
    }

    private val statusLink = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            runCatching { IServiceStatus.Stub.asInterface(binder).registerStatusCallback(statusCallback).close() }
        }

        /** The OpenVPN process died. */
        override fun onServiceDisconnected(name: ComponentName?) {
            if (!watching) return
            tunnel.ended()
            raiseBlock()
        }

        override fun onBindingDied(name: ComponentName?) {
            onServiceDisconnected(name)
            unbindStatus()
            bindStatus()
        }
    }

    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action == ACTION_GUARD_LINK) host.binder else super.onBind(intent)

    /**
     * Android lets go of us when another of our VPNs replaces this one, usually the real tunnel.
     * Returning true makes Android tell us again next time, as this instance may block repeatedly.
     */
    override fun onUnbind(intent: Intent?): Boolean {
        if (intent?.action != SERVICE_INTERFACE) return false
        close()
        if (!watching) stopSelf()
        return true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            ACTION_BLOCK -> {
                readRouting(intent)
                open(apps, listedAreExcluded)
                if (!blocking) return START_NOT_STICKY
                updateNotification()
                return START_REDELIVER_INTENT
            }
            ACTION_WATCH -> {
                readRouting(intent)
                if (!watching) { watching = true; bindStatus() }
                close()
            }
            ACTION_UNBLOCK -> stopAll()
        }
        return START_NOT_STICKY
    }

    private fun readRouting(intent: Intent) {
        apps = intent.getStringArrayListExtra(EXTRA_APPS).orEmpty()
        listedAreExcluded = intent.getBooleanExtra(EXTRA_EXCLUDED, true)
    }

    private fun onTunnelLevel(level: ConnectionStatus?) {
        if (!watching) return
        when (level) {
            ConnectionStatus.LEVEL_CONNECTED -> { tunnel.connected(); close() }
            // A disconnect the user asked for stops this watch first, so this one is a failure.
            ConnectionStatus.LEVEL_NOTCONNECTED -> if (tunnel.ended()) raiseBlock()
            else -> {}
        }
    }

    private fun raiseBlock() {
        open(apps, listedAreExcluded)
        if (!blocking) {
            // Android refused: the user turned the VPN off in Settings, or another VPN app took over.
            stopWatching()
            stopSelf(lastStartId)
        }
        updateNotification()
    }

    private fun bindStatus() {
        val intent = Intent(this, OpenVPNStatusService::class.java).setAction(OpenVPNService.START_SERVICE)
        bindService(intent, statusLink, Context.BIND_AUTO_CREATE)
    }

    private fun unbindStatus() { runCatching { unbindService(statusLink) } }

    private fun stopWatching() {
        if (!watching) return
        watching = false
        unbindStatus()
        host.publish()
    }

    private fun stopAll() {
        // The block goes first: the app must never hear "blocking" from a service that is stopping.
        close()
        stopWatching()
        updateNotification()
        stopSelf()
    }

    private fun updateNotification() {
        when {
            blocking -> ServiceNotification.show(this, NOTIFICATION_ID, "Internet blocked", "The VPN dropped. Open Openlane to reconnect.")
            watching -> ServiceNotification.show(this, NOTIFICATION_ID, "Kill switch on", "Internet will be blocked if the VPN stops.")
            else -> ServiceNotification.hide(this)
        }
    }

    private fun open(apps: List<String>, listedAreExcluded: Boolean) {
        val fd = try {
            val builder = Builder()
                .setSession("Openlane kill switch")
                .addAddress("10.111.223.1", 32)
                .addAddress("fd00:6f6c:6b73::1", 128)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                .setBlocking(true)
            // One app that was just uninstalled must not stop the block from going up.
            for (app in apps) runCatching {
                if (listedAreExcluded) builder.addDisallowedApplication(app) else builder.addAllowedApplication(app)
            }
            builder.establish()
        } catch (e: Exception) { null } ?: return
        // The new block is up before an old one closes, so there is no gap.
        val oldTun = tun
        val oldDrain = drain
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
        oldDrain?.interrupt()
        try { oldTun?.close() } catch (_: Exception) {}
        host.publish()
    }

    private fun close() {
        blocking = false
        updateNotification()
        drain?.interrupt(); drain = null
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        host.publish()
    }

    override fun onRevoke() {
        revoked = true
        stopAll()
        super.onRevoke()
    }

    override fun onDestroy() { close(); stopWatching(); super.onDestroy() }
}

/** Tells the end of a running tunnel from the leftover "not connected" of a starting OpenVPN. */
internal class TunnelWatch {
    private var live = false

    fun connected() { live = true }

    /** True the first time a running tunnel is reported gone. */
    fun ended(): Boolean = live.also { live = false }
}
