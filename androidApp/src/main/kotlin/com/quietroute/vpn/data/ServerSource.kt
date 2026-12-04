package com.quietroute.vpn.data

import com.quietroute.vpn.model.Server
import com.quietroute.vpn.model.VpnProtocol
import com.quietroute.vpn.model.prettyCountry
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Where the server list comes from. Add your own (e.g. your WireGuard servers) by implementing this. */
interface ServerSource {
    val name: String
    suspend fun fetch(): List<Server>
    /** The last list fetched, so the app can show servers straight away while it updates. */
    fun cached(): List<Server> = emptyList()
}

/**
 * VPN Gate (University of Tsukuba): a free list of volunteer-run public relay servers.
 * Good for trying the app; volunteers may keep logs, so use your own servers for a real launch.
 */
class VpnGateSource(
    private val cache: KeyValueStore? = null,
    private val url: String = "https://www.vpngate.net/api/iphone/",
) : ServerSource {
    override val name = "VPN Gate public servers"
    override suspend fun fetch(): List<Server> {
        val text = httpGetText(url)
        val list = parseVpnGateCsv(text)
        if (list.isNotEmpty()) cache?.put("vpngate.csv", text)
        return list
    }
    override fun cached(): List<Server> = cache?.get("vpngate.csv")?.let(::parseVpnGateCsv).orEmpty()
}

private data class OvpnInfo(val proto: String?, val port: Int?)

private fun readOvpn(config: String): OvpnInfo {
    var proto: String? = null
    var port: Int? = null
    for (raw in config.lineSequence()) {
        val line = raw.trim()
        if (line.startsWith("proto ")) proto = line.removePrefix("proto ").trim().lowercase()
        if (line.startsWith("remote ")) port = line.split(Regex("\\s+")).getOrNull(2)?.toIntOrNull()
    }
    return OvpnInfo(proto, port)
}

@OptIn(ExperimentalEncodingApi::class)
fun parseVpnGateCsv(text: String): List<Server> {
    val out = mutableListOf<Server>()
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("*") || line.startsWith("#")) continue
        val f = line.split(',')
        if (f.size < 15) continue
        val host = f[0]
        val ip = f[1]
        val cc = f[6].uppercase()
        if (ip.isBlank() || cc.length != 2) continue
        val config = runCatching { Base64.decode(f.last()).decodeToString() }.getOrNull()
        val info = config?.let(::readOvpn) ?: OvpnInfo(null, null)
        val protocols = buildSet {
            when (info.proto) {
                "tcp", "tcp-client" -> add(VpnProtocol.OpenVpnTcp)
                "udp" -> add(VpnProtocol.OpenVpnUdp)
            }
        }
        out += Server(
            id = "vpngate:$host:$ip",
            countryCode = cc,
            country = prettyCountry(f[5]),
            host = host,
            ip = ip,
            tcpPort = if (VpnProtocol.OpenVpnTcp in protocols) info.port else null,
            reportedPingMs = f[3].toIntOrNull()?.takeIf { it > 0 },
            speedMbps = (f[4].toLongOrNull() ?: 0L) / 1_000_000.0,
            sessions = f[7].toIntOrNull() ?: 0,
            score = f[2].toLongOrNull() ?: 0L,
            protocols = protocols,
            openVpnConfig = config,
            operator = f.getOrNull(12)?.takeIf { f.size == 15 }.orEmpty(),
        )
    }
    // Duplicate IPs appear occasionally; keep the best-scored one.
    return out.groupBy { it.ip }.map { (_, v) -> v.maxBy { it.score } }.sortedByDescending { it.score }
}
