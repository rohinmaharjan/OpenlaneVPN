package com.quietroute.vpn.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import com.quietroute.vpn.model.AppRouting
import de.blinkt.openvpn.core.ConnectionStatus
import de.blinkt.openvpn.core.IServiceStatus
import de.blinkt.openvpn.core.IStatusCallbacks
import de.blinkt.openvpn.core.LogItem
import de.blinkt.openvpn.core.OpenVPNService
import de.blinkt.openvpn.core.OpenVPNStatusService
import java.io.FileInputStream
import java.net.NetworkInterface

/**
 * The kill switch: a VPN that routes all traffic into a dead end. While it's up, apps can't reach
 * the internet outside the VPN. It holds back the same apps the tunnel carries, so Android hands the
 * VPN between them without a gap (see `SplitTunnel.killSwitchRouting`); OpenVPN still reconnects
 * because it protects its own socket. It runs in the `:guard` process, so the block holds if
 * the app dies, and ends by itself when the real tunnel takes over the VPN.
 *
 * While the tunnel is up it also watches OpenVPN, so it can raise the block with the app closed, and
 * keeps a copy of the tunnel's file descriptor. Android takes a VPN down once its interface disappears,
 * so without the copy apps were on the plain connection from OpenVPN's death until the block was up. With
 * it, their traffic stays in a tunnel nobody reads, and the block replaces that one in place.
 */
class KillSwitchService : VpnService() {
    companion object {
        private const val ACTION_BLOCK = "com.quietroute.vpn.BLOCK"
        private const val ACTION_UNBLOCK = "com.quietroute.vpn.UNBLOCK"
        private const val ACTION_WATCH = "com.quietroute.vpn.WATCH"
        private const val EXTRA_APPS = "apps"
        private const val EXTRA_EXCLUDED = "excluded"
        private const val NOTIFICATION_ID = 7102
        /** Long enough for Android to have moved its routes off an interface before it disappears. */
        private const val RELEASE_DELAY_MS = 2_000L
        const val KEY_BLOCKING = "blocking"
        const val KEY_WATCHING = "watching"
        /** The VPN is no longer ours: the user turned it off in Android, or another VPN app took over. */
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
        onTunnel = { hold(it) },
        onStop = { stopAll() },
    )
    private val heldTunnel = HeldTunnel<ParcelFileDescriptor>(
        close = { runCatching { it.close() } },
        later = { release -> main.postDelayed(release, RELEASE_DELAY_MS) },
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
        if (!watching) { heldTunnel.release(); stopSelf() }
        return true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            ACTION_BLOCK -> {
                val before = apps to listedAreExcluded
                readRouting(intent)
                // The guard usually raised the block already; setting it up again swaps the interface for nothing.
                if (!blocking || before != (apps to listedAreExcluded)) open(apps, listedAreExcluded)
                if (!blocking) { if (revoked) giveUp(); return START_NOT_STICKY }
                updateNotification()
                return START_REDELIVER_INTENT
            }
            ACTION_WATCH -> {
                readRouting(intent)
                revoked = false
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

    private fun hold(copy: ParcelFileDescriptor) {
        trace("holding the tunnel")
        heldTunnel.hold(copy)
    }

    private fun raiseBlock() {
        // The app may have raised it a moment earlier; setting it up again swaps the interface for nothing.
        if (!blocking) open(apps, listedAreExcluded)
        if (!blocking) giveUp()
        updateNotification()
    }

    /** The block can't go up. The app hears whether the VPN was taken from us, and then doesn't reconnect. */
    private fun giveUp() {
        heldTunnel.release()
        stopWatching()
        host.publish()
        updateNotification()
        stopSelf(lastStartId)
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
        heldTunnel.release()
        stopWatching()
        updateNotification()
        stopSelf()
    }

    private fun updateNotification() {
        when {
            blocking -> ServiceNotification.show(this, NOTIFICATION_ID, "Internet blocked", "The VPN dropped. Open Quietroute to reconnect.")
            watching -> ServiceNotification.show(this, NOTIFICATION_ID, "Kill switch on", "Internet will be blocked if the VPN stops.")
            else -> ServiceNotification.hide(this)
        }
    }

    private fun open(apps: List<String>, listedAreExcluded: Boolean) {
        // Android takes the VPN over in place, and it tells interfaces apart by name. When OpenVPN has
        // just died, the kernel can give its freed name (say tun0) to the block; Android then sees no
        // change, never routes into the new interface, and traffic falls back to Wi-Fi while blocked.
        // So note the tunnel's interface first, and if the block took its name, set it up once more:
        // with the first block still holding that name, the second gets another one.
        val previous = ownVpnInterface()?.let { it to interfaceIndex(it) }
        var first = establishBlock(apps, listedAreExcluded) ?: return
        if (previous != null) {
            val now = interfaceIndex(previous.first)
            trace("block up: tunnel was ${previous.first} #${previous.second}, that name is now #$now")
            if (now != null && now != previous.second) {
                trace("block took the tunnel's interface name, setting it up again")
                establishBlock(apps, listedAreExcluded)?.let { second ->
                    try { first.close() } catch (_: Exception) {}
                    first = second
                }
            }
        }
        val fd = first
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
        }, "quietroute-killswitch").apply { start() }
        oldDrain?.interrupt()
        try { oldTun?.close() } catch (_: Exception) {}
        // The block carries the traffic now, so the dead tunnel can go.
        heldTunnel.releaseLater()
        host.publish()
    }

    private fun establishBlock(apps: List<String>, listedAreExcluded: Boolean): ParcelFileDescriptor? = try {
        val builder = Builder()
            .setSession("Quietroute kill switch")
            .addAddress("10.111.223.1", 32)
            .addAddress("fd00:6f6c:6b73::1", 128)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .setBlocking(true)
        // One app that was just uninstalled must not stop the block from going up.
        for (app in apps) runCatching {
            if (listedAreExcluded) builder.addDisallowedApplication(app) else builder.addAllowedApplication(app)
        }
        // Android returns null, rather than failing, only when the VPN is no longer ours.
        builder.establish().also { revoked = it == null }
    } catch (e: Exception) { null }

    /** The interface of Quietroute's VPN as Android still records it (the tunnel's, until the block replaces it). */
    @Suppress("DEPRECATION") // allNetworks: there is no callback-free replacement
    private fun ownVpnInterface(): String? = runCatching {
        val cm = getSystemService(ConnectivityManager::class.java)
        cm.allNetworks
            .firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
            ?.let { cm.getLinkProperties(it)?.interfaceName }
    }.getOrNull()

    /** Null when no interface has that name (a dead tunnel's is gone). */
    private fun interfaceIndex(name: String): Int? = runCatching { NetworkInterface.getByName(name)?.index }.getOrNull()

    private val debugLog by lazy { applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 }

    /** Debug builds only. */
    private fun trace(what: String) { if (debugLog) Log.d("QuietrouteGuard", what) }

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

    override fun onDestroy() { close(); heldTunnel.shut(); stopWatching(); super.onDestroy() }
}

/** Tells the end of a running tunnel from the leftover "not connected" of a starting OpenVPN. */
internal class TunnelWatch {
    private var live = false

    fun connected() { live = true }

    /** True the first time a running tunnel is reported gone. */
    fun ended(): Boolean = live.also { live = false }
}

/**
 * The one tunnel being kept open. Letting go must never be forgotten: the VPN, and with it the block on
 * the internet, stays until every copy is closed. Used on the main thread only.
 */
internal class HeldTunnel<T : Any>(private val close: (T) -> Unit, private val later: (() -> Unit) -> Unit) {
    private var held: T? = null
    private val pending = mutableListOf<T>()
    private var shut = false

    /** Keeps [tunnel] in place of the last one, which stays a moment longer while Android switches over. */
    fun hold(tunnel: T) {
        if (shut) { close(tunnel); return }
        releaseLater()
        held = tunnel
    }

    fun release() {
        held?.let(close)
        held = null
        pending.forEach(close)
        pending.clear()
    }

    fun releaseLater() {
        val old = held ?: return
        held = null
        pending += old
        later { if (pending.remove(old)) close(old) }
    }

    /** The service is going away: let go of everything, and of anything still on its way here. */
    fun shut() {
        shut = true
        release()
    }
}
