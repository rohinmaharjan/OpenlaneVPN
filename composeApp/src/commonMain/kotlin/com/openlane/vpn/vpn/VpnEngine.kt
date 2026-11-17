package com.openlane.vpn.vpn

import com.openlane.vpn.data.tcpConnectMillis
import com.openlane.vpn.model.DnsChoice
import com.openlane.vpn.model.Server
import com.openlane.vpn.model.VpnProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.TimeMark
import kotlin.time.TimeSource

sealed interface VpnState {
    data object Disconnected : VpnState
    /** [server] is null in DNS-only mode. */
    data class Connecting(val server: Server?, val step: String) : VpnState
    data class Connected(val server: Server?, val since: TimeMark, val protocol: VpnProtocol?, val dns: DnsChoice) : VpnState
    data object Disconnecting : VpnState
    data class Failed(val reason: String) : VpnState
    /** The VPN dropped and the kill switch is holding all traffic while it reconnects. */
    data class Blocked(val server: Server?) : VpnState
}

/** [lookups] counts DNS queries answered (DNS only), or null when the engine doesn't count them. */
data class Traffic(val downBytes: Long = 0, val upBytes: Long = 0, val lookups: Long? = null)

/**
 * The tunnel. Swap [DemoVpnEngine] for a real one:
 * Android: a VpnService running WireGuard (com.wireguard.android:tunnel) or OpenVPN.
 * iOS: NETunnelProviderManager + a Packet Tunnel extension (WireGuardKit).
 * DNS only: Android, a VpnService that routes just DNS; iOS, NEDNSSettingsManager (DNS over HTTPS/TLS).
 */
interface VpnEngine {
    val state: StateFlow<VpnState>
    val traffic: StateFlow<Traffic>
    /** True when a full VPN connection is simulated. */
    val isDemo: Boolean
    /** True when DNS only is simulated. */
    val dnsOnlyIsDemo: Boolean get() = isDemo
    /** Full tunnel through [server], resolving names with [dns]. */
    fun connect(server: Server, protocol: VpnProtocol, dns: DnsChoice)
    /** No tunnel: only DNS lookups go to [dns]. Lighter and faster when the VPN servers are far away. */
    fun connectDnsOnly(dns: DnsChoice)
    fun disconnect()
    /** Kill switch: when the VPN drops, block the internet until it's back. */
    fun setKillSwitch(on: Boolean) {}
    /** Opens the system's VPN settings (Android: Always-on and Block connections without VPN). Null when there are none. */
    val openSystemVpnSettings: (() -> Unit)? get() = null
}

/** Walks through the real connection steps (and checks the server answers) but doesn't tunnel traffic. */
class DemoVpnEngine(private val scope: CoroutineScope) : VpnEngine {
    private val _state = MutableStateFlow<VpnState>(VpnState.Disconnected)
    private val _traffic = MutableStateFlow(Traffic())
    override val state: StateFlow<VpnState> = _state
    override val traffic: StateFlow<Traffic> = _traffic
    override val isDemo = true
    private var job: Job? = null

    override fun connect(server: Server, protocol: VpnProtocol, dns: DnsChoice) {
        job?.cancel()
        job = scope.launch {
            val chosen = if (protocol == VpnProtocol.Auto) server.protocols.firstOrNull() ?: VpnProtocol.WireGuard else protocol
            _state.value = VpnState.Connecting(server, "Reaching server")
            val port = server.tcpPort
            if (port != null && tcpConnectMillis(server.ip, port, 4000) == null) {
                _state.value = VpnState.Failed("${server.country} server isn't answering. Try another one.")
                return@launch
            }
            delay(450)
            _state.value = VpnState.Connecting(server, "Exchanging keys")
            delay(650)
            _state.value = VpnState.Connecting(server, "Securing traffic")
            delay(500)
            _traffic.value = Traffic()
            _state.value = VpnState.Connected(server, TimeSource.Monotonic.markNow(), chosen, dns)
            countTraffic(1.0)
        }
    }

    override fun connectDnsOnly(dns: DnsChoice) {
        job?.cancel()
        job = scope.launch {
            val ip = dns.primary
            _state.value = VpnState.Connecting(null, "Checking ${dns.name} DNS")
            if (ip == null || tcpConnectMillis(ip, 53, 3000) == null) {
                _state.value = VpnState.Failed("${dns.name} DNS isn't answering. Pick another one.")
                return@launch
            }
            delay(300)
            _state.value = VpnState.Connecting(null, "Turning on secure DNS")
            delay(400)
            _traffic.value = Traffic()
            _state.value = VpnState.Connected(null, TimeSource.Monotonic.markNow(), null, dns)
            countTraffic(0.02)
        }
    }

    /** Simulated counters ([scale] is smaller for DNS only, which carries only lookups). */
    private suspend fun countTraffic(scale: Double) {
        while (true) { // delay() stops this when the job is cancelled
            delay(1000)
            val t = _traffic.value
            _traffic.value = Traffic(
                t.downBytes + (Random.nextLong(20_000, 900_000) * scale).toLong(),
                t.upBytes + (Random.nextLong(4_000, 120_000) * scale).toLong(),
            )
        }
    }

    override fun disconnect() {
        job?.cancel()
        scope.launch {
            _state.value = VpnState.Disconnecting
            delay(350)
            _state.value = VpnState.Disconnected
        }
    }
}
