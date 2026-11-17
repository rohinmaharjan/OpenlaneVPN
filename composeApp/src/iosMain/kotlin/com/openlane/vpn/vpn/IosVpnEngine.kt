package com.openlane.vpn.vpn

import com.openlane.vpn.model.DnsChoice
import com.openlane.vpn.model.Server
import com.openlane.vpn.model.VpnProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/** Real VPN and DNS only on iOS, through [IosTunnel]. */
class IosVpnEngine(private val tunnel: IosTunnel, private val scope: CoroutineScope) : VpnEngine, TunnelListener {
    private val _state = MutableStateFlow<VpnState>(VpnState.Disconnected)
    private val _traffic = MutableStateFlow(Traffic())
    override val state: StateFlow<VpnState> = _state
    override val traffic: StateFlow<Traffic> = _traffic
    override val isDemo = false

    private var dnsMode = false
    private var current: Server? = null
    private var currentDns: DnsChoice = DnsChoice.AUTO
    private var currentProtocol: VpnProtocol? = null
    private var killSwitch = false
    private var userStopped = false
    private var wasConnected = false
    /** The tunnel has reported this attempt starting; until then a "disconnected" is the previous tunnel stopping. */
    private var attemptStarted = false
    private var timeout: Job? = null
    private var counter: Job? = null

    init {
        tunnel.setListener(this)
    }

    override fun setKillSwitch(on: Boolean) {
        killSwitch = on
        // Turning it off while blocked: stop holding the traffic.
        if (!on && _state.value is VpnState.Blocked) disconnect()
    }

    override fun connect(server: Server, protocol: VpnProtocol, dns: DnsChoice) {
        val config = server.openVpnConfig
        if (config.isNullOrBlank()) {
            _state.value = VpnState.Failed("This server has no OpenVPN settings. Pick another one.")
            return
        }
        dnsMode = false
        current = server; currentDns = dns; userStopped = false; wasConnected = false; attemptStarted = false
        currentProtocol = if (config.contains("proto tcp")) VpnProtocol.OpenVpnTcp else VpnProtocol.OpenVpnUdp
        _traffic.value = Traffic()
        _state.value = VpnState.Connecting(server, "Reaching server")
        tunnel.startVpn("Openlane · ${server.country}", config, listOfNotNull(dns.primary, dns.secondary), killSwitch)
        timeout?.cancel()
        timeout = scope.launch {
            delay(30_000)
            if (_state.value is VpnState.Connecting && !wasConnected) {
                _state.value = VpnState.Failed("${server.country} server didn't answer. Try another one.")
                tunnel.stop()
            }
        }
    }

    override fun connectDnsOnly(dns: DnsChoice) {
        val primary = dns.primary
        if (primary == null) { _state.value = VpnState.Failed("Pick a DNS server first."); return }
        val s = _state.value
        val switching = dnsMode && s is VpnState.Connected
        dnsMode = true
        currentDns = dns; userStopped = false
        timeout?.cancel()
        tunnel.startDns(dns.id, primary, dns.secondary, encrypted = dns.id != "custom")
        if (switching) {
            _state.value = (s as VpnState.Connected).copy(dns = dns)
            return
        }
        wasConnected = false; attemptStarted = false; current = null
        _traffic.value = Traffic()
        _state.value = VpnState.Connecting(null, "Turning on ${dns.name} DNS")
    }

    override fun disconnect() {
        userStopped = true
        timeout?.cancel()
        if (_state.value is VpnState.Disconnected) return
        _state.value = VpnState.Disconnecting
        tunnel.stop()
    }

    override fun onError(message: String) {
        timeout?.cancel()
        _state.value = VpnState.Failed(message)
    }

    override fun onStatus(status: Int) {
        val s = _state.value
        if (status == CONNECTING || status == CONNECTED || status == REASSERTING) attemptStarted = true
        when (status) {
            CONNECTING -> when {
                // iOS restarting the tunnel (kill switch rule) after it was up: traffic is held.
                wasConnected && !dnsMode && killSwitch -> _state.value = VpnState.Blocked(current)
                s is VpnState.Disconnected || s is VpnState.Connected -> _state.value = VpnState.Connecting(current, "Reaching server")
            }
            CONNECTED -> {
                timeout?.cancel()
                wasConnected = true
                if (s !is VpnState.Connected) {
                    if (s is VpnState.Disconnected) resume()
                    _state.value = VpnState.Connected(
                        if (dnsMode) null else current, TimeSource.Monotonic.markNow(),
                        if (dnsMode) null else currentProtocol, currentDns,
                    )
                }
                countTraffic()
            }
            REASSERTING -> if (!dnsMode) {
                _state.value = if (killSwitch) VpnState.Blocked(current) else VpnState.Connecting(current, "Reconnecting")
            }
            DISCONNECTING -> if (userStopped) _state.value = VpnState.Disconnecting
            DISCONNECTED, INVALID -> {
                if (s is VpnState.Connecting && !attemptStarted && !userStopped) return
                counter?.cancel()
                timeout?.cancel()
                when {
                    userStopped || s is VpnState.Disconnecting -> _state.value = VpnState.Disconnected
                    s is VpnState.Connecting && !wasConnected -> _state.value = VpnState.Failed(failure())
                    s is VpnState.Connected || s is VpnState.Blocked -> _state.value = VpnState.Disconnected
                }
                wasConnected = false
            }
        }
    }

    /** The app was reopened while the tunnel was already running. */
    private fun resume() {
        val mode = tunnel.activeMode() ?: return
        dnsMode = mode.startsWith("dns")
        if (dnsMode) {
            val id = mode.substringAfter('|', "")
            currentDns = DnsChoice.PROVIDERS.firstOrNull { it.id == id } ?: currentDns
        }
    }

    private fun failure(): String {
        if (dnsMode) return "Couldn't turn on DNS only. Try again."
        val where = current?.country ?: "The"
        return when (tunnel.lastError()) {
            "authentication" -> "The server refused the login. Pick another one."
            "tlsInitialization", "tlsServerVerification", "tlsHandshake", "encryptionInitialization" ->
                "Couldn't set up encryption with this server. Pick another one."
            "serverCompression", "lzo" -> "This server uses settings Openlane doesn't support. Pick another one."
            else -> "$where server didn't answer. Try another one."
        }
    }

    private fun countTraffic() {
        counter?.cancel()
        counter = scope.launch {
            while (true) {
                _traffic.value = Traffic(tunnel.bytesIn(), tunnel.bytesOut(), if (dnsMode) tunnel.lookups() else null)
                delay(1000)
            }
        }
    }

    private companion object {
        const val INVALID = 0
        const val DISCONNECTED = 1
        const val CONNECTING = 2
        const val CONNECTED = 3
        const val REASSERTING = 4
        const val DISCONNECTING = 5
    }
}
