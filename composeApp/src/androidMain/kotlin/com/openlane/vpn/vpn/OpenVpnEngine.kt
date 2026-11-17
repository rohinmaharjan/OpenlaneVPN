package com.openlane.vpn.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.net.VpnService
import android.os.IBinder
import android.provider.Settings
import com.openlane.vpn.model.DnsChoice
import com.openlane.vpn.model.Server
import com.openlane.vpn.model.VpnProtocol
import de.blinkt.openvpn.VpnProfile
import de.blinkt.openvpn.core.ConfigParser
import de.blinkt.openvpn.core.ConnectionStatus
import de.blinkt.openvpn.core.IOpenVPNServiceInternal
import de.blinkt.openvpn.core.OpenVPNService
import de.blinkt.openvpn.core.ProfileManager
import de.blinkt.openvpn.core.VPNLaunchHelper
import de.blinkt.openvpn.core.VpnStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.StringReader
import kotlin.time.TimeSource

/**
 * A real tunnel on Android: OpenVPN 2 from ics-openvpn, running as a VpnService in its own process.
 * Servers come with their OpenVPN config (VPN Gate). DNS only runs [DnsVpnService], which carries just DNS.
 *
 * [askPermission] shows Android's "Connection request" dialog and reports whether the user allowed it.
 */
class OpenVpnEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val askPermission: (Intent, (Boolean) -> Unit) -> Unit,
) : VpnEngine, VpnStatus.StateListener, VpnStatus.ByteCountListener {

    private val _state = MutableStateFlow<VpnState>(VpnState.Disconnected)
    private val _traffic = MutableStateFlow(Traffic())
    private var inDnsOnly = false
    private var dnsCounter: Job? = null

    override val state: StateFlow<VpnState> = _state
    override val traffic: StateFlow<Traffic> = _traffic
    private var timeout: Job? = null
    override val isDemo = false
    override val dnsOnlyIsDemo = false

    private var current: Server? = null
    private var currentProtocol: VpnProtocol? = null
    private var currentDns: DnsChoice = DnsChoice.AUTO
    private var userStopped = false
    private var service: IOpenVPNServiceInternal? = null

    // Kill switch
    private var killSwitch = false
    private var blocking = false
    private var retryJob: Job? = null
    private var lastProtocol: VpnProtocol = VpnProtocol.Auto

    override fun setKillSwitch(on: Boolean) {
        killSwitch = on
        if (!on && blocking) { unblock(); _state.value = VpnState.Disconnected }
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
            if (!inDnsOnly && !userStopped && _state.value is VpnState.Connected) onDrop()
            scope.launch { delay(1000); bindService() }
        }
    }

    init {
        VpnStatus.addStateListener(this)
        VpnStatus.addByteCountListener(this)
        bindService()
        scope.launch { DnsVpnService.status.collect(::onDnsStatus) }
        KillSwitchService.onRevoked = {
            // Another VPN app took over; stop blocking rather than fight it.
            scope.launch { if (blocking && _state.value is VpnState.Blocked) { unblock(); _state.value = VpnState.Disconnected } }
        }
    }

    private fun bindService() {
        val intent = Intent(context, OpenVPNService::class.java).setAction(OpenVPNService.START_SERVICE)
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    override fun connect(server: Server, protocol: VpnProtocol, dns: DnsChoice) {
        if (inDnsOnly) { DnsVpnService.stop(context); inDnsOnly = false; dnsCounter?.cancel() }
        timeout?.cancel()
        val config = server.openVpnConfig
        if (config.isNullOrBlank()) {
            _state.value = VpnState.Failed("This server has no OpenVPN settings. Pick another one.")
            return
        }
        current = server; currentDns = dns; userStopped = false; lastProtocol = protocol
        _state.value = VpnState.Connecting(server, "Asking for permission")
        val prepare = VpnService.prepare(context)
        if (prepare == null) start(server, config, protocol, dns)
        else askPermission(prepare) { ok ->
            if (ok) start(server, config, protocol, dns)
            else _state.value = VpnState.Failed("Openlane needs permission to set up a VPN.")
        }
    }

    private fun start(server: Server, config: String, protocol: VpnProtocol, dns: DnsChoice) {
        scope.launch {
            val profile = try {
                ConfigParser().run {
                    parseConfig(StringReader(debugFailOnce(config)))
                    convertProfile()
                }
            } catch (e: Exception) {
                _state.value = VpnState.Failed("Couldn't read this server's settings. Pick another one.")
                return@launch
            }
            profile.mName = "Openlane · ${server.country}"
            // VPN Gate servers still use AES-128-CBC; offer it next to the modern ciphers.
            profile.mDataCiphers = "AES-256-GCM:AES-128-GCM:CHACHA20-POLY1305:AES-128-CBC:AES-256-CBC"
            dns.primary?.let {
                profile.mOverrideDNS = true
                profile.mDNS1 = it
                profile.mDNS2 = dns.secondary ?: it
            }
            // With the kill switch on, OpenVPN keeps the tunnel up while it reconnects, so nothing leaks.
            profile.mPersistTun = killSwitch
            currentProtocol = if (config.contains("proto tcp")) VpnProtocol.OpenVpnTcp else VpnProtocol.OpenVpnUdp
            ProfileManager.setTemporaryProfile(context, profile)
            _traffic.value = Traffic()
            VPNLaunchHelper.startOpenVpn(profile, context, "Openlane", true)
            // OpenVPN keeps retrying a dead server forever; give up after a while instead.
            timeout?.cancel()
            timeout = scope.launch {
                delay(30_000)
                if (_state.value is VpnState.Connecting) {
                    if (blocking) {
                        // Block first, then stop OpenVPN, so there's no gap.
                        KillSwitchService.block(context)
                        delay(300)
                        userStopped = true
                        try { service?.stopVPN(false) } catch (_: Exception) {}
                        _state.value = VpnState.Blocked(server)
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
     * `adb shell run-as com.openlane.vpn touch files/debug-fail-next`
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
        if (inDnsOnly && DnsVpnService.status.value == DnsVpnService.Status.On) {
            // Switching provider while on: the service swaps resolvers without dropping.
            DnsVpnService.start(context, primary, dns.secondary, encrypted = dns.id != "custom")
            val s = _state.value
            _state.value = if (s is VpnState.Connected) s.copy(dns = dns) else VpnState.Connected(null, TimeSource.Monotonic.markNow(), null, dns)
            return
        }
        _state.value = VpnState.Connecting(null, "Turning on ${dns.name} DNS")
        val go = { DnsVpnService.start(context, primary, dns.secondary, encrypted = dns.id != "custom") }
        val prepare = VpnService.prepare(context)
        if (prepare == null) go()
        else askPermission(prepare) { ok ->
            if (ok) go() else _state.value = VpnState.Failed("Openlane needs permission to set up DNS only.")
        }
    }

    private fun onDnsStatus(status: DnsVpnService.Status) {
        when (status) {
            DnsVpnService.Status.On -> {
                inDnsOnly = true
                if (_state.value is VpnState.Connected) return
                _state.value = VpnState.Connected(null, TimeSource.Monotonic.markNow(), null, currentDns)
                dnsCounter?.cancel()
                dnsCounter = scope.launch {
                    while (true) {
                        _traffic.value = Traffic(DnsVpnService.bytesIn.get(), DnsVpnService.bytesOut.get(), DnsVpnService.lookups.get())
                        delay(1000)
                    }
                }
            }
            DnsVpnService.Status.Failed -> if (inDnsOnly) {
                dnsCounter?.cancel()
                _state.value = VpnState.Failed("Couldn't turn on DNS only. Try again.")
            }
            DnsVpnService.Status.Off -> if (inDnsOnly && _state.value !is VpnState.Connecting) {
                dnsCounter?.cancel()
                inDnsOnly = false
                _state.value = VpnState.Disconnected
            }
            DnsVpnService.Status.Starting -> {}
        }
    }

    override fun disconnect() {
        if (inDnsOnly) {
            if (DnsVpnService.status.value == DnsVpnService.Status.Off) {
                inDnsOnly = false; dnsCounter?.cancel(); _state.value = VpnState.Disconnected
            } else {
                _state.value = VpnState.Disconnecting
                DnsVpnService.stop(context)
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
    }

    /** The VPN went down without the user asking. With the kill switch on, block and keep retrying. */
    private fun onDrop() {
        val server = current
        if (!killSwitch || server == null) { _state.value = VpnState.Disconnected; return }
        blocking = true
        KillSwitchService.block(context)
        _state.value = VpnState.Blocked(server)
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(2000)
            while (blocking) {
                if (_state.value is VpnState.Blocked) connect(server, lastProtocol, currentDns)
                delay(40_000) // the connect timeout (30 s) puts us back in Blocked if it fails
            }
        }
    }

    private fun unblock() {
        blocking = false
        retryJob?.cancel()
        KillSwitchService.stop(context)
    }

    private fun stopTunnel() {
        userStopped = true
        // So Android doesn't bring the last server back if it restarts the VPN process.
        ProfileManager.setConnectedVpnProfileDisconnected(context)
        val s = service
        if (s == null) { bindService(); _state.value = VpnState.Disconnected; return }
        try { s.stopVPN(false) } catch (_: Exception) {}
    }

    // Called from the OpenVPN status relay (any thread).
    override fun updateState(state: String?, logmessage: String?, localizedResId: Int, level: ConnectionStatus?, intent: Intent?) {
        if (inDnsOnly) return
        // The user turned the VPN off; don't let a restarted OpenVPN process reconnect on its own.
        if (userStopped && _state.value is VpnState.Disconnected && level != ConnectionStatus.LEVEL_NOTCONNECTED) {
            try { service?.stopVPN(false) } catch (_: Exception) {}
            return
        }
        val server = current
        _state.value = when (level) {
            ConnectionStatus.LEVEL_CONNECTED -> { timeout?.cancel(); if (blocking) { blocking = false; retryJob?.cancel(); scope.launch { delay(1500); if (!blocking) KillSwitchService.stop(context) } }; if (_state.value is VpnState.Connected) return; VpnState.Connected(server, TimeSource.Monotonic.markNow(), currentProtocol, currentDns) }
            ConnectionStatus.LEVEL_START, ConnectionStatus.LEVEL_CONNECTING_NO_SERVER_REPLY_YET ->
                if (_state.value is VpnState.Connected) return else VpnState.Connecting(server, "Reaching server")
            ConnectionStatus.LEVEL_CONNECTING_SERVER_REPLIED ->
                VpnState.Connecting(server, if (state == "GET_CONFIG" || state == "ASSIGN_IP") "Securing traffic" else "Exchanging keys")
            ConnectionStatus.LEVEL_AUTH_FAILED -> VpnState.Failed("The server refused the login. Pick another one.")
            ConnectionStatus.LEVEL_NONETWORK -> VpnState.Connecting(server, "Waiting for network")
            ConnectionStatus.LEVEL_NOTCONNECTED -> when (_state.value) {
                is VpnState.Failed, is VpnState.Blocked -> return
                is VpnState.Connected -> if (userStopped) VpnState.Disconnected else { onDrop(); return }
                // While starting, the old "no process" state can still arrive; ignore it.
                is VpnState.Connecting -> if (userStopped) VpnState.Disconnected else return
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
