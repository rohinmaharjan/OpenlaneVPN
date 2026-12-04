package com.quietroute.vpn.vpn

import com.quietroute.vpn.model.DnsChoice
import com.quietroute.vpn.model.Server
import com.quietroute.vpn.model.SplitTunnel
import com.quietroute.vpn.model.VpnProtocol
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.TimeMark

/** The [VpnState.Connecting] step while the tunnel is paused from its notification. */
const val PAUSED = "Paused"

sealed interface VpnState {
    data object Disconnected : VpnState
    /** [server] is null in DNS-only mode. */
    data class Connecting(val server: Server?, val step: String) : VpnState {
        val paused get() = step == PAUSED
    }
    /** [lockdown]: Android's "Block connections without VPN" is on, so DNS only leaves no internet. */
    data class Connected(
        val server: Server?,
        val since: TimeMark,
        val protocol: VpnProtocol?,
        val dns: DnsChoice,
        val lockdown: Boolean = false,
    ) : VpnState
    data object Disconnecting : VpnState
    data class Failed(val reason: String) : VpnState
    /** The VPN dropped and the kill switch is holding all traffic while it reconnects. */
    data class Blocked(val server: Server?) : VpnState
}

/** [lookups] counts DNS queries answered (DNS only), or null when the engine doesn't count them. */
data class Traffic(val downBytes: Long = 0, val upBytes: Long = 0, val lookups: Long? = null)

/** The tunnel: [OpenVpnEngine] for a full VPN, [DnsVpnService] for DNS only. */
interface VpnEngine {
    val state: StateFlow<VpnState>
    val traffic: StateFlow<Traffic>
    /** Full tunnel through [server], resolving names with [dns]. */
    fun connect(server: Server, protocol: VpnProtocol, dns: DnsChoice)
    /** No tunnel: only DNS lookups go to [dns]. Lighter and faster when the VPN servers are far away. */
    fun connectDnsOnly(dns: DnsChoice)
    fun disconnect()
    /** Kill switch: when the VPN drops, block the internet until it's back. */
    fun setKillSwitch(on: Boolean) {}
    /** Which apps the next Full VPN connection carries. */
    fun setSplitTunnel(split: SplitTunnel) {}
    /** The user's own block list, answered inside the DNS only tunnel. */
    fun setBlockedDomains(domains: Set<String>) {}
    /** Whether the next Full VPN connection leaves printers, casting and other local devices reachable. */
    fun setAllowLocalNetwork(allow: Boolean) {}
    /**
     * After a drop with the kill switch on, the engine first retries the same server; when that doesn't
     * answer, it asks this for the next one to try. Null (or a null answer) keeps the same server.
     */
    var serverAfterDrop: ((dropped: Server) -> Server?)?
        get() = null
        set(_) {}
    /** Opens the system's VPN settings (Always-on and Block connections without VPN). Null when there are none. */
    val openSystemVpnSettings: (() -> Unit)? get() = null
}
