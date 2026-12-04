package com.quietroute.vpn.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.net.VpnService
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import com.quietroute.vpn.model.DnsChoice
import com.quietroute.vpn.model.Server
import com.quietroute.vpn.model.SplitTunnel
import com.quietroute.vpn.model.VpnProtocol
import de.blinkt.openvpn.VpnProfile
import de.blinkt.openvpn.core.ConfigParser
import de.blinkt.openvpn.core.ConnectionStatus
import de.blinkt.openvpn.core.IOpenVPNServiceInternal
import de.blinkt.openvpn.core.IServiceStatus
import de.blinkt.openvpn.core.IStatusCallbacks
import de.blinkt.openvpn.core.LogItem
import de.blinkt.openvpn.core.OpenVPNService
import de.blinkt.openvpn.core.OpenVPNStatusService
import de.blinkt.openvpn.core.ProfileManager
import de.blinkt.openvpn.core.VPNLaunchHelper
import de.blinkt.openvpn.core.VpnStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.StringReader
import kotlin.time.TimeSource

/**
 * A real tunnel on Android: OpenVPN 2 from ics-openvpn, running as a VpnService in its own process.
 * Servers come with their OpenVPN config (VPN Gate). DNS only runs [DnsVpnService], which carries just DNS.
 *
 * [askPermission] shows Android's "Connection request" dialog and reports whether the user allowed it.
 */
/** How long a connect waits for the server. OpenVPN itself would keep retrying a dead server forever. */
private const val CONNECT_LIMIT_MS = 30_000L
/** The first retry after a drop goes to the same server, and gives up sooner. */
private const val QUICK_RETRY_LIMIT_MS = 10_000L
/**
 * Later retries go to other servers while the internet is blocked, so each gets less time than a
 * first connect: a VPN Gate server that works connected in 2 to 6 seconds in testing, and one that
 * keeps failing its TLS handshake would otherwise hold the block for the full 30 seconds.
 */
private const val FALLBACK_LIMIT_MS = 15_000L

class OpenVpnEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val askPermission: (Intent, (Boolean) -> Unit) -> Unit,
) : VpnEngine, VpnStatus.StateListener, VpnStatus.ByteCountListener {

    private val _state = MutableStateFlow<VpnState>(VpnState.Disconnected)
    private val _traffic = MutableStateFlow(Traffic())
    private var inDnsOnly = false
    private var dnsStatus = DnsVpnService.Status.Off
    private val dnsLink = GuardLink(context, DnsVpnService::class.java, ::onDnsState)
    private val killSwitchLink = GuardLink(context, KillSwitchService::class.java, ::onKillSwitchState)
    private var blockIsUp = false
    private var watchIsUp = false

    override val state: StateFlow<VpnState> = _state
    override val traffic: StateFlow<Traffic> = _traffic
    private var timeout: Job? = null

    private var current: Server? = null
    private var currentProtocol: VpnProtocol? = null
    private var currentDns: DnsChoice = DnsChoice.AUTO
    private var userStopped = false
    private var service: IOpenVPNServiceInternal? = null

    // Kill switch
    private var killSwitch = false
    private var blocking = false
    private var retryJob: Job? = null
    /** From the Connect tap until OpenVPN has been asked to start. */
    private var starting = false
    private val debugLog = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    /** Debug builds only: states and flags, never addresses or settings. */
    private fun trace(what: String) {
        if (debugLog) android.util.Log.d("QuietrouteEngine", "$what state=${_state.value::class.simpleName} userStopped=$userStopped starting=$starting blocking=$blocking block=$blockIsUp watch=$watchIsUp")
    }
    private var lastProtocol: VpnProtocol = VpnProtocol.Auto
    override var serverAfterDrop: ((dropped: Server) -> Server?)? = null
    /** How long the next connect waits for the server before giving up; set for one attempt by [onDrop]. */
    private var nextAttemptLimitMs: Long? = null

    override fun setKillSwitch(on: Boolean) {
        killSwitch = on
        when {
            on -> if (!inDnsOnly && !blocking && _state.value is VpnState.Connected) watchTunnel()
            blocking -> { unblock(); _state.value = VpnState.Disconnected }
            else -> stopBlock()
        }
    }

    private var split = SplitTunnel()

    override fun setSplitTunnel(split: SplitTunnel) { this.split = split }

    private var blockedDomains = emptySet<String>()
    private var allowLocalNetwork = true

    override fun setBlockedDomains(domains: Set<String>) { blockedDomains = domains }
    override fun setAllowLocalNetwork(allow: Boolean) { allowLocalNetwork = allow }

    /** The split setting without apps uninstalled since it was saved; OpenVPN can't handle those. */
    private fun installedSplit() = split.copy(
        apps = split.apps.filterTo(mutableSetOf()) { app ->
            runCatching { context.packageManager.getApplicationInfo(app, 0) }.isSuccess
        },
    )

    private fun blockTraffic() {
        KillSwitchService.block(context, installedSplit().killSwitchRouting(context.packageName))
    }

    /** From here the guard process raises the block by itself, even with the app closed. */
    private fun watchTunnel() {
        KillSwitchService.watch(context, installedSplit().killSwitchRouting(context.packageName))
    }

    override val openSystemVpnSettings: (() -> Unit) = {
        context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = IOpenVPNServiceInternal.Stub.asInterface(binder)
            // Android restarted OpenVPN after a crash, but the user had turned it off.
            if (userStopped && !inDnsOnly && _state.value is VpnState.Disconnected) {
                try { service?.stopVPN(false) } catch (_: Exception) {}
            }
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            // The OpenVPN process died while we were connected: that's a drop.
            if (UserStop.recent()) userStopped = true
            if (!inDnsOnly && !userStopped && _state.value is VpnState.Connected) onDrop()
            scope.launch { delay(1000); bindService(); restoreStatus() }
        }
    }

    private val statusCallback = object : IStatusCallbacks.Stub() {
        override fun newLogItem(item: LogItem?) {}
        override fun updateStateString(state: String?, msg: String?, resid: Int, level: ConnectionStatus?, intent: Intent?) {
            updateState(state, msg, resid, level, intent)
        }
        override fun updateByteCount(inBytes: Long, outBytes: Long) = updateByteCount(inBytes, outBytes, 0, 0)
        override fun connectedVPN(uuid: String?) {}
        override fun notifyProfileVersionChanged(uuid: String?, version: Int) {}
    }

    private var statusService: IServiceStatus? = null

    private val statusLink = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val status = IServiceStatus.Stub.asInterface(binder)
            statusService = status
            runCatching { status.registerStatusCallback(statusCallback).close() }
        }
        override fun onServiceDisconnected(name: ComponentName?) { statusService = null }
    }

    private fun closeStatus() {
        runCatching { statusService?.unregisterStatusCallback(statusCallback) }
        statusService = null
        runCatching { context.unbindService(statusLink) }
    }

    /**
     * The library's status link is made once per app process, and only Android restarting its
     * service repairs it. Some phones refuse that restart, and OpenVPN can also die while no
     * screen is open, so every engine makes its own link.
     */
    private fun restoreStatus() {
        closeStatus()
        val intent = Intent(context, OpenVPNStatusService::class.java).setAction(OpenVPNService.START_SERVICE)
        context.bindService(intent, statusLink, Context.BIND_AUTO_CREATE)
    }

    init {
        VpnStatus.addStateListener(this)
        VpnStatus.addByteCountListener(this)
        bindService()
        restoreStatus()
        dnsLink.open()
        killSwitchLink.open()
    }

    /** The screen's owner is gone. DNS only, the block and the tunnel keep running without us. */
    fun close() {
        VpnStatus.removeStateListener(this)
        VpnStatus.removeByteCountListener(this)
        dnsLink.close()
        killSwitchLink.close()
        closeStatus()
        runCatching { context.unbindService(connection) }
    }

    private fun onKillSwitchState(data: Bundle?) {
        val wasUp = blockIsUp
        val wasWatching = watchIsUp
        blockIsUp = data?.getBoolean(KillSwitchService.KEY_BLOCKING) == true
        watchIsUp = data?.getBoolean(KillSwitchService.KEY_WATCHING) == true
        trace("guard ${if (data == null) "gone" else "state"} wasWatching=$wasWatching")
        when {
            // The user turned the VPN off in Android, or another VPN app took over; don't fight it.
            data?.getBoolean(KillSwitchService.KEY_REVOKED) == true -> onRevoked()
            // The block survived the app being killed. Reconnecting or turning off clears it.
            blockIsUp -> if (!blocking && _state.value !is VpnState.Connected && _state.value !is VpnState.Connecting) {
                blocking = true
                _state.value = VpnState.Blocked(current)
            }
            // Its process died while we still need it.
            data == null && wasUp && blocking -> blockTraffic()
            data == null && wasWatching && killSwitch && _state.value is VpnState.Connected -> watchTunnel()
            // The notification's Disconnect button ended the watch, so the coming stop isn't a drop.
            // A new connection may already be starting; that one wasn't stopped.
            data != null && wasWatching && !watchIsUp && killSwitch && !starting -> userStopped = true
        }
    }

    /** Android hands out no "turned off" event, so the guard reports it when its block is refused. */
    private fun onRevoked() {
        if (inDnsOnly || !endsOnRevoke(_state.value, blocking)) return
        timeout?.cancel()
        userStopped = true
        if (blocking) unblock()
        ProfileManager.setConnectedVpnProfileDisconnected(context)
        try { service?.stopVPN(false) } catch (_: Exception) {}
        _state.value = VpnState.Disconnected
    }

    private fun stopDns() {
        if (!dnsLink.sendStop()) DnsVpnService.stop(context)
    }

    private fun bindService() {
        val intent = Intent(context, OpenVPNService::class.java).setAction(OpenVPNService.START_SERVICE)
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    override fun connect(server: Server, protocol: VpnProtocol, dns: DnsChoice) {
        if (inDnsOnly) { stopDns(); inDnsOnly = false }
        timeout?.cancel()
        val limitMs = nextAttemptLimitMs ?: CONNECT_LIMIT_MS
        nextAttemptLimitMs = null
        val config = server.openVpnConfig
        if (config.isNullOrBlank()) {
            _state.value = VpnState.Failed("This server has no OpenVPN settings. Pick another one.")
            return
        }
        current = server; currentDns = dns; userStopped = false; lastProtocol = protocol
        UserStop.clear()
        starting = true
        trace("connect")
        _state.value = VpnState.Connecting(server, "Asking for permission")
        val prepare = VpnService.prepare(context)
        if (prepare == null) start(server, config, protocol, dns, limitMs)
        else askPermission(prepare) { ok ->
            if (ok) start(server, config, protocol, dns, limitMs)
            else { starting = false; _state.value = VpnState.Failed("Quietroute needs permission to set up a VPN.") }
        }
    }

    private fun start(server: Server, config: String, protocol: VpnProtocol, dns: DnsChoice, limitMs: Long) {
        scope.launch {
            if (userStopped) {
                // Turned off again before the tunnel started. Never leave the screen on Connecting.
                starting = false
                if (_state.value is VpnState.Connecting) _state.value = VpnState.Disconnected
                return@launch
            }
            val profile = try {
                ConfigParser().run {
                    parseConfig(StringReader(debugFailOnce(config)))
                    convertProfile()
                }
            } catch (e: Exception) {
                starting = false
                _state.value = VpnState.Failed("Couldn't read this server's settings. Pick another one.")
                return@launch
            }
            profile.mName = "Quietroute · ${server.country}"
            // VPN Gate servers still use AES-128-CBC; offer it next to the modern ciphers.
            profile.mDataCiphers = "AES-256-GCM:AES-128-GCM:CHACHA20-POLY1305:AES-128-CBC:AES-256-CBC"
            dns.primary?.let {
                profile.mOverrideDNS = true
                profile.mDNS1 = it
                profile.mDNS2 = dns.secondary ?: it
                // Without this the server's DNS is added next to ours, and Android may ask it instead.
                profile.mUseCustomConfig = true
                profile.mCustomConfigOptions = profile.mCustomConfigOptions.orEmpty() + "\npull-filter ignore \"dhcp-option DNS\"\n"
            }
            // With the kill switch on, OpenVPN keeps the tunnel up while it reconnects, so nothing leaks.
            profile.mPersistTun = killSwitch
            profile.mAllowLocalLAN = allowLocalNetwork
            val routing = installedSplit().tunnelRouting(context.packageName)
            profile.mAllowedAppsVpn = HashSet(routing.apps)
            profile.mAllowedAppsVpnAreDisallowed = routing.listedAreExcluded
            currentProtocol = if (config.contains("proto tcp")) VpnProtocol.OpenVpnTcp else VpnProtocol.OpenVpnUdp
            ProfileManager.setTemporaryProfile(context, profile)
            _traffic.value = Traffic()
            VPNLaunchHelper.startOpenVpn(profile, context, "Quietroute", true)
            starting = false
            trace("started")
            // OpenVPN keeps retrying a dead server forever; give up after a while instead.
            timeout?.cancel()
            timeout = scope.launch {
                delay(limitMs)
                if (_state.value is VpnState.Connecting) {
                    if (blocking || blockIsUp) {
                        blocking = true
                        // Block first, then stop OpenVPN, so there's no gap.
                        blockTraffic()
                        delay(300)
                        // Blocked before stopping: OpenVPN's "not connected" can arrive straight away and
                        // must not find us still Connecting, or it would read as a stop by the user.
                        _state.value = VpnState.Blocked(server)
                        userStopped = true
                        try { service?.stopVPN(false) } catch (_: Exception) {}
                        return@launch
                    }
                    userStopped = true
                    try { service?.stopVPN(false) } catch (_: Exception) {}
                    _state.value = VpnState.Failed("${server.country} server didn't answer. Try another one.")
                }
            }
        }
    }

    /**
     * Debug builds only, for testing the server fallback: while the file `files/debug-fail-next`
     * exists, one connection goes to 192.0.2.1 (an address that never answers) and the file is removed.
     * `adb shell run-as com.quietroute.vpn touch files/debug-fail-next`
     */
    private fun debugFailOnce(config: String): String {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return config
        val marker = File(context.filesDir, "debug-fail-next")
        if (!marker.delete()) return config
        return config.lines().joinToString("\n") { line ->
            if (line.trimStart().startsWith("remote ")) line.replace(Regex("""remote\s+\S+"""), "remote 192.0.2.1") else line
        }
    }

    override fun connectDnsOnly(dns: DnsChoice) {
        if (blocking) unblock()
        if (!inDnsOnly && (_state.value is VpnState.Connected || _state.value is VpnState.Connecting)) stopTunnel()
        timeout?.cancel()
        inDnsOnly = true
        currentDns = dns
        val primary = dns.primary
        if (primary == null) { _state.value = VpnState.Failed("Pick a DNS server first."); return }
        val start = { DnsVpnService.start(context, primary, dns.secondary, encrypted = dns.id != "custom", blockedDomains, dns.name) }
        if (dnsStatus == DnsVpnService.Status.On) {
            // Switching provider while on: the service swaps resolvers without dropping.
            start()
            val s = _state.value
            _state.value = if (s is VpnState.Connected) s.copy(dns = dns) else VpnState.Connected(null, TimeSource.Monotonic.markNow(), null, dns)
            return
        }
        _state.value = VpnState.Connecting(null, "Turning on ${dns.name} DNS")
        val go = {
            if (!start()) failDns()
            // The service runs in another process, so it can die without ever answering.
            timeout = scope.launch {
                delay(15_000)
                if (inDnsOnly && _state.value is VpnState.Connecting) { stopDns(); failDns() }
            }
        }
        val prepare = VpnService.prepare(context)
        if (prepare == null) go()
        else askPermission(prepare) { ok ->
            if (ok) go() else _state.value = VpnState.Failed("Quietroute needs permission to set up DNS only.")
        }
    }

    private fun failDns() { _state.value = VpnState.Failed("Couldn't turn on DNS only. Try again.") }

    /** [data] is null when the service is gone, which also happens if its process is killed. */
    private fun onDnsState(data: Bundle?) {
        val status = DnsVpnService.Status.from(data?.getString(DnsVpnService.KEY_STATUS))
        // Only the service knows which provider it runs after the app was killed.
        data?.getString(DnsVpnService.KEY_NAME)?.let { if (it != currentDns.name) currentDns = currentDns.copy(name = it) }
        val changed = status != dnsStatus
        dnsStatus = status
        if (changed) onDnsStatus(status)
        if (data != null && inDnsOnly && status == DnsVpnService.Status.On) {
            _state.value = withLockdown(_state.value, data.getBoolean(DnsVpnService.KEY_LOCKDOWN))
            _traffic.value = Traffic(
                data.getLong(DnsVpnService.KEY_BYTES_IN),
                data.getLong(DnsVpnService.KEY_BYTES_OUT),
                data.getLong(DnsVpnService.KEY_LOOKUPS),
            )
        }
    }

    private fun onDnsStatus(status: DnsVpnService.Status) {
        when (status) {
            DnsVpnService.Status.On -> {
                inDnsOnly = true
                timeout?.cancel()
                if (_state.value is VpnState.Connected) return
                _state.value = VpnState.Connected(null, TimeSource.Monotonic.markNow(), null, currentDns)
            }
            DnsVpnService.Status.Failed -> if (inDnsOnly) { timeout?.cancel(); failDns() }
            DnsVpnService.Status.Off -> if (inDnsOnly && _state.value !is VpnState.Connecting) {
                inDnsOnly = false
                _state.value = VpnState.Disconnected
            }
            DnsVpnService.Status.Starting -> {}
        }
    }

    override fun disconnect() {
        trace("disconnect")
        if (inDnsOnly) {
            timeout?.cancel()
            if (dnsStatus == DnsVpnService.Status.Off && _state.value !is VpnState.Connecting) {
                inDnsOnly = false; _state.value = VpnState.Disconnected
            } else {
                _state.value = VpnState.Disconnecting
                stopDns()
                finishDisconnecting()
            }
            return
        }
        timeout?.cancel()
        if (blocking) {
            unblock()
            userStopped = true
            ProfileManager.setConnectedVpnProfileDisconnected(context)
            try { service?.stopVPN(false) } catch (_: Exception) {}
            _state.value = VpnState.Disconnected
            return
        }
        _state.value = VpnState.Disconnecting
        stopTunnel()
        finishDisconnecting()
    }

    /** OpenVPN reports nothing when it is stopped before it started, so check that the VPN is really gone. */
    private fun finishDisconnecting() {
        scope.launch {
            delay(2000)
            while (_state.value is VpnState.Disconnecting) {
                if (!QuickControls.ownVpnIsUp(context)) {
                    inDnsOnly = false
                    _state.value = VpnState.Disconnected
                }
                delay(1000)
            }
        }
    }

    /** The VPN went down without the user asking. With the kill switch on, block and keep retrying. */
    private fun onDrop() {
        val server = current
        trace("drop")
        if (!killSwitch || server == null) { _state.value = VpnState.Disconnected; return }
        blocking = true
        blockTraffic()
        _state.value = VpnState.Blocked(server)
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(2000)
            // A server that just dropped often comes back at once, so try it first, briefly. Some
            // VPN Gate servers don't answer for a minute or two after an abrupt drop; then move on
            // to the server the app picks (the next fastest when it was picked automatically).
            var tries = 0
            while (blocking) {
                if (_state.value is VpnState.Blocked) {
                    val dropped = current ?: server
                    val target = if (tries == 0) dropped else serverAfterDrop?.invoke(dropped) ?: dropped
                    val limit = if (tries == 0) QUICK_RETRY_LIMIT_MS else FALLBACK_LIMIT_MS
                    tries++
                    nextAttemptLimitMs = limit
                    connect(target, lastProtocol, currentDns)
                    // Move on as soon as the attempt ends: a refused login (AUTH_FAILED) puts us back
                    // in Blocked within seconds, and the connect limit does the same for a silent server.
                    withTimeoutOrNull(limit + 2_000) { _state.first { it !is VpnState.Connecting } }
                    delay(1_000)
                } else {
                    delay(1_000)
                }
            }
        }
    }

    private fun unblock() {
        blocking = false
        retryJob?.cancel()
        stopBlock()
    }

    private fun stopBlock() {
        if (!killSwitchLink.sendStop() && (blockIsUp || watchIsUp)) KillSwitchService.stop(context)
    }

    private fun stopTunnel() {
        userStopped = true
        stopBlock()
        // So Android doesn't bring the last server back if it restarts the VPN process.
        ProfileManager.setConnectedVpnProfileDisconnected(context)
        val s = service
        if (s == null) { bindService(); _state.value = VpnState.Disconnected; return }
        try { s.stopVPN(false) } catch (_: Exception) {}
    }

    // Called from the OpenVPN status relay (any thread).
    override fun updateState(state: String?, logmessage: String?, localizedResId: Int, level: ConnectionStatus?, intent: Intent?) {
        if (inDnsOnly) return
        if (level == ConnectionStatus.LEVEL_NOTCONNECTED && UserStop.recent()) userStopped = true
        trace("openvpn $level")
        // The user turned the VPN off; don't let a restarted OpenVPN process reconnect on its own.
        if (userStopped && _state.value is VpnState.Disconnected && level != ConnectionStatus.LEVEL_NOTCONNECTED) {
            try { service?.stopVPN(false) } catch (_: Exception) {}
            return
        }
        val server = current
        _state.value = when (level) {
            ConnectionStatus.LEVEL_CONNECTED -> {
                timeout?.cancel()
                val wasBlocking = blocking
                blocking = false
                retryJob?.cancel()
                scope.launch {
                    if (wasBlocking) delay(1500)
                    when {
                        blocking -> {}
                        killSwitch -> watchTunnel()
                        wasBlocking -> stopBlock()
                    }
                }
                if (_state.value is VpnState.Connected) return
                VpnState.Connected(server, TimeSource.Monotonic.markNow(), currentProtocol, currentDns)
            }
            ConnectionStatus.LEVEL_START, ConnectionStatus.LEVEL_CONNECTING_NO_SERVER_REPLY_YET ->
                if (_state.value is VpnState.Connected) return else VpnState.Connecting(server, "Reaching server")
            ConnectionStatus.LEVEL_CONNECTING_SERVER_REPLIED ->
                VpnState.Connecting(server, if (state == "GET_CONFIG" || state == "ASSIGN_IP") "Securing traffic" else "Exchanging keys")
            ConnectionStatus.LEVEL_AUTH_FAILED ->
                if (blockIsUp) { blocking = true; VpnState.Blocked(server) }
                else VpnState.Failed("The server refused the login. Pick another one.")
            ConnectionStatus.LEVEL_NONETWORK -> VpnState.Connecting(server, "Waiting for network")
            // Paused from the notification: no traffic flows, so don't keep saying Protected.
            ConnectionStatus.LEVEL_VPNPAUSED -> VpnState.Connecting(server, PAUSED)
            ConnectionStatus.LEVEL_NOTCONNECTED -> when (_state.value) {
                is VpnState.Failed, is VpnState.Blocked -> return
                is VpnState.Connected -> if (userStopped) VpnState.Disconnected else { onDrop(); return }
                // While starting, the old "no process" state can still arrive; ignore it.
                // With the kill switch holding traffic, an attempt that ends stays Blocked so the retries go on.
                is VpnState.Connecting -> when {
                    userStopped && blocking -> VpnState.Blocked((_state.value as VpnState.Connecting).server)
                    userStopped -> VpnState.Disconnected
                    else -> return
                }
                else -> VpnState.Disconnected
            }
            else -> return
        }
    }

    override fun setConnectedVPN(uuid: String?) {}

    override fun updateByteCount(inBytes: Long, outBytes: Long, diffIn: Long, diffOut: Long) {
        if (inDnsOnly) return
        _traffic.value = Traffic(inBytes, outBytes)
    }
}

/** DNS only reports whether Android blocks everything outside the VPN; only a connected state shows it. */
internal fun withLockdown(state: VpnState, lockdown: Boolean): VpnState =
    if (state is VpnState.Connected && state.lockdown != lockdown) state.copy(lockdown = lockdown) else state

/**
 * Whether losing the VPN slot means the VPN is off. A connection the user is just starting, with no block
 * behind it, is newer than the report and goes on.
 */
internal fun endsOnRevoke(state: VpnState, blocking: Boolean): Boolean = when (state) {
    is VpnState.Connected, is VpnState.Blocked -> true
    else -> blocking
}
