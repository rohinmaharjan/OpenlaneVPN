package com.openlane.vpn.model

enum class VpnProtocol(val label: String, val detail: String) {
    Auto("Automatic", "Uses the fastest server on either protocol"),
    OpenVpnUdp("OpenVPN (UDP)", "Often faster, but fewer servers offer it"),
    OpenVpnTcp("OpenVPN (TCP)", "Most reliable on strict networks");

    /** Each server offers its own protocol, so choosing one narrows the servers the app can use. */
    fun matches(server: Server) = this == Auto || this in server.protocols
}

enum class ThemeMode(val label: String) { System("System"), Light("Light"), Dark("Dark") }

enum class SplitMode(val label: String) { Off("All apps"), Exclude("Exclude"), Only("Only") }

/** Which apps the tun device takes: [apps] are either the ones left out or the only ones let in. */
data class AppRouting(val apps: Set<String>, val listedAreExcluded: Boolean)

/** Which apps use Full VPN. With no apps chosen every app uses it, so nothing is left unprotected by accident. */
data class SplitTunnel(val mode: SplitMode = SplitMode.Off, val apps: Set<String> = emptySet()) {
    val isActive get() = mode != SplitMode.Off && apps.isNotEmpty()

    /** The VPN itself. Openlane stays inside in "Only" mode so its speed test measures the VPN. */
    fun tunnelRouting(ownPackage: String): AppRouting = when {
        !isActive -> AppRouting(emptySet(), listedAreExcluded = true)
        mode == SplitMode.Exclude -> AppRouting(apps - ownPackage, listedAreExcluded = true)
        else -> AppRouting(apps + ownPackage, listedAreExcluded = false)
    }

    /**
     * The kill switch's dead-end tunnel: it holds back only the apps that use the VPN.
     * Openlane always stays outside it so OpenVPN can reconnect.
     */
    fun killSwitchRouting(ownPackage: String): AppRouting {
        val onlyApps = apps - ownPackage
        return when {
            isActive && mode == SplitMode.Only && onlyApps.isNotEmpty() -> AppRouting(onlyApps, listedAreExcluded = false)
            isActive && mode == SplitMode.Exclude -> AppRouting(apps + ownPackage, listedAreExcluded = true)
            else -> AppRouting(setOf(ownPackage), listedAreExcluded = true)
        }
    }
}

data class Server(
    val id: String,
    val countryCode: String,
    val country: String,
    val host: String,
    val ip: String,
    /** A TCP port we can time a connection to, or null when the server only takes UDP. */
    val tcpPort: Int?,
    /** Latency the list itself reports (measured from the list's side, not ours). */
    val reportedPingMs: Int?,
    val speedMbps: Double,
    val sessions: Int,
    val score: Long,
    val protocols: Set<VpnProtocol>,
    val openVpnConfig: String?,
    val operator: String,
)

/** "JP" -> 🇯🇵 using the two regional-indicator letters. */
fun flagEmoji(countryCode: String): String {
    val cc = countryCode.uppercase()
    if (cc.length != 2 || !cc.all { it in 'A'..'Z' }) return "🌐"
    val sb = StringBuilder()
    for (c in cc) {
        val cp = 0x1F1E6 + (c - 'A')
        val v = cp - 0x10000
        sb.append((0xD800 + (v shr 10)).toChar())
        sb.append((0xDC00 + (v and 0x3FF)).toChar())
    }
    return sb.toString()
}

private val niceNames = mapOf(
    "Korea Republic of" to "South Korea",
    "Korea, Republic of" to "South Korea",
    "Russian Federation" to "Russia",
    "Viet Nam" to "Vietnam",
    "Iran, Islamic Republic of" to "Iran",
    "Taiwan, Province of China" to "Taiwan",
    "United States of America" to "United States",
)

fun prettyCountry(name: String): String = niceNames[name.trim()] ?: name.trim()

enum class Quality { Great, Good, Slow, Unknown }

fun latencyQuality(ms: Int?): Quality = when {
    ms == null -> Quality.Unknown
    ms < 120 -> Quality.Great
    ms < 250 -> Quality.Good
    else -> Quality.Slow
}

enum class ConnectMode(val label: String) { Vpn("Full VPN"), DnsOnly("DNS only") }

/** A DNS resolver. [primary] is null only for [DnsChoice.AUTO], which picks the fastest one we measured. */
data class DnsChoice(
    val id: String,
    val name: String,
    val detail: String,
    val primary: String?,
    val secondary: String? = null,
) {
    companion object {
        val AUTO = DnsChoice("auto", "Automatic", "Uses the fastest DNS below", null)
        val PROVIDERS = listOf(
            DnsChoice("cloudflare", "Cloudflare", "Fast and private", "1.1.1.1", "1.0.0.1"),
            DnsChoice("google", "Google", "Reliable worldwide", "8.8.8.8", "8.8.4.4"),
            DnsChoice("quad9", "Quad9", "Blocks malicious sites", "9.9.9.9", "149.112.112.112"),
            DnsChoice("adguard", "AdGuard", "Blocks ads and trackers", "94.140.14.14", "94.140.15.15"),
            DnsChoice("opendns", "OpenDNS", "Cisco, with phishing protection", "208.67.222.222", "208.67.220.220"),
        )
        fun custom(ip: String) = DnsChoice("custom", "Custom", ip, ip)
    }
}

fun isIpv4(s: String): Boolean {
    val p = s.trim().split('.')
    return p.size == 4 && p.all { part -> part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) && part.toInt() in 0..255 }
}
