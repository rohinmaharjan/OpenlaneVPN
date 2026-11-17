package com.openlane.vpn.vpn

import com.openlane.vpn.model.DnsChoice
import com.openlane.vpn.model.Server
import com.openlane.vpn.model.VpnProtocol
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.TimeMark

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
    /** Opens the system's VPN settings (Always-on and Block connections without VPN). Null when there are none. */
    val openSystemVpnSettings: (() -> Unit)? get() = null
}
