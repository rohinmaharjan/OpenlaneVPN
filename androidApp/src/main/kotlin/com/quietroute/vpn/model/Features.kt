package com.quietroute.vpn.model

/** Each level adds to the one before it. The blocking is done by the filtering DNS service it names. */
enum class Protection(val label: String, val detail: String, val dns: DnsChoice?) {
    Off("Off", "Uses the DNS you pick in Settings", null),
    Malware(
        "Malware",
        "Blocks known malware and phishing sites",
        DnsChoice("protect-malware", "Cloudflare Security", "Blocks malware", "1.1.1.2", "1.0.0.2"),
    ),
    AdsTrackers(
        "Malware, ads and trackers",
        "Also blocks ad and tracking domains. Some sites may break",
        DnsChoice("protect-ads", "AdGuard", "Blocks ads and trackers", "94.140.14.14", "94.140.15.15"),
    ),
    Family(
        "Adult sites too",
        "Also blocks adult sites and turns on safe search",
        DnsChoice("protect-family", "AdGuard Family", "Blocks adult sites", "94.140.14.15", "94.140.15.16"),
    ),
}

const val MAX_BLOCKED_DOMAINS = 500

/** Turns what someone typed or pasted ("https://www.Example.com/a") into "example.com", or null if it isn't a domain. */
fun normalizeDomain(input: String): String? {
    val host = input.trim().lowercase()
        .substringAfter("://")
        .substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        .removePrefix("*.").removePrefix("www.").trimEnd('.')
    if (host.length > 253) return null
    val labels = host.split('.')
    if (labels.size < 2 || labels.last().all(Char::isDigit)) return null
    val valid = labels.all { l ->
        l.length in 1..63 && !l.startsWith('-') && !l.endsWith('-') && l.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
    }
    return host.takeIf { valid }
}

/** Reads and answers DNS messages for the user's own blocked domains. */
object DnsFilter {
    /** True for a listed domain and everything under it. */
    fun isBlocked(name: String, domains: Set<String>): Boolean {
        if (domains.isEmpty()) return false
        var rest = name.lowercase().trimEnd('.')
        while (true) {
            if (rest in domains) return true
            val dot = rest.indexOf('.')
            if (dot < 0) return false
            rest = rest.substring(dot + 1)
        }
    }

    /** The name asked about, or null if the message isn't a plain query. */
    fun queriedName(query: ByteArray): String? = question(query)?.first

    /** "No such domain", answered here so the lookup never leaves the phone. */
    fun blockedReply(query: ByteArray): ByteArray? {
        val end = question(query)?.second ?: return null
        val reply = query.copyOf(end)
        reply[2] = (0x80 or (query[2].toInt() and 0x01)).toByte() // a response, keeping "recursion desired"
        reply[3] = 0x83.toByte() // recursion available, NXDOMAIN
        reply[4] = 0; reply[5] = 1 // one question
        for (i in 6 until 12) reply[i] = 0 // no other records
        return reply
    }

    /** The first question's name and where the question ends. */
    private fun question(m: ByteArray): Pair<String, Int>? {
        if (m.size < 17 || m[2].toInt() and 0x80 != 0) return null
        if (((m[4].toInt() and 0xFF) shl 8 or (m[5].toInt() and 0xFF)) < 1) return null
        val name = StringBuilder()
        var i = 12
        while (true) {
            if (i >= m.size) return null
            val len = m[i].toInt() and 0xFF
            i++
            if (len == 0) break
            if (len > 63 || i + len > m.size) return null // compression never appears in a question we accept
            if (name.isNotEmpty()) name.append('.')
            for (j in i until i + len) name.append((m[j].toInt() and 0xFF).toChar().lowercaseChar())
            i += len
        }
        val end = i + 4 // type and class
        return if (name.isEmpty() || end > m.size) null else name.toString() to end
    }
}

enum class NetworkKind { None, Wifi, Mobile, Other }

enum class AutoAction { Connect, StayOff, Nothing }

data class AutoConnectRules(
    val onWifi: Boolean = false,
    val onMobile: Boolean = false,
    val trustedWifi: Set<String> = emptySet(),
) {
    /** The kill switch keeps the VPN on everywhere, so trusted Wi-Fi doesn't apply while it is on. */
    fun decide(network: NetworkKind, ssid: String?, killSwitch: Boolean): AutoAction = when {
        network == NetworkKind.Wifi && !killSwitch && ssid != null && ssid in trustedWifi -> AutoAction.StayOff
        network == NetworkKind.Wifi && onWifi -> AutoAction.Connect
        network == NetworkKind.Mobile && onMobile -> AutoAction.Connect
        else -> AutoAction.Nothing
    }
}

/** A saved set of connection choices. [serverId] null means the fastest server. */
data class ConnectionProfile(
    val id: String,
    val name: String,
    val mode: ConnectMode,
    val serverId: String?,
    val protocol: VpnProtocol,
    val dnsId: String,
    val protection: Protection,
) {
    fun encode() = listOf(id, name, mode.name, serverId.orEmpty(), protocol.name, dnsId, protection.name).joinToString("\t")

    companion object {
        fun cleanName(name: String) = name.filterNot(Char::isISOControl).trim().take(40)

        fun decode(line: String): ConnectionProfile? {
            val p = line.split('\t')
            if (p.size != 7) return null
            return ConnectionProfile(
                id = p[0],
                name = p[1],
                mode = enumValueOrNull<ConnectMode>(p[2]) ?: return null,
                serverId = p[3].ifEmpty { null },
                protocol = enumValueOrNull<VpnProtocol>(p[4]) ?: return null,
                dnsId = p[5],
                protection = enumValueOrNull<Protection>(p[6]) ?: return null,
            )
        }

        private inline fun <reified T : Enum<T>> enumValueOrNull(name: String) = enumValues<T>().firstOrNull { it.name == name }
    }
}
