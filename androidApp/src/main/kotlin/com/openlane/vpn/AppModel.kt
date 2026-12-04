package com.openlane.vpn

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.openlane.vpn.data.KeyValueStore
import com.openlane.vpn.data.ServerSource
import com.openlane.vpn.data.tcpConnectMillis
import com.openlane.vpn.model.AutoAction
import com.openlane.vpn.model.AutoConnectRules
import com.openlane.vpn.model.ConnectMode
import com.openlane.vpn.model.ConnectionProfile
import com.openlane.vpn.model.DnsChoice
import com.openlane.vpn.model.MAX_BLOCKED_DOMAINS
import com.openlane.vpn.model.NetworkKind
import com.openlane.vpn.model.Protection
import com.openlane.vpn.model.Server
import com.openlane.vpn.model.SplitMode
import com.openlane.vpn.model.SplitTunnel
import com.openlane.vpn.model.ThemeMode
import com.openlane.vpn.model.VpnProtocol
import com.openlane.vpn.model.isIpv4
import com.openlane.vpn.model.normalizeDomain
import com.openlane.vpn.speed.SpeedState
import com.openlane.vpn.speed.SpeedTest
import com.openlane.vpn.vpn.VpnEngine
import com.openlane.vpn.vpn.VpnState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Everything the screens show and do. */
class AppModel(
    private val store: KeyValueStore,
    val engine: VpnEngine,
    private val source: ServerSource,
    private val scope: CoroutineScope,
    /** Whether traffic gets out through the tunnel; asked after each Full VPN connect. */
    private val trafficCheck: suspend () -> Boolean = { true },
) {
    val sourceName get() = source.name

    var servers by mutableStateOf<List<Server>>(emptyList()); private set
    var loading by mutableStateOf(false); private set

    /** Turns true once, after the third successful connect: the UI then asks the store for a rating. */
    var askForReview by mutableStateOf(false); private set
    fun reviewRequested() { askForReview = false }

    /** True once, so the notification prompt isn't repeated on every connection. */
    fun takeNotificationPrompt(): Boolean {
        if (store.get("askedNotifications") == "1") return false
        store.put("askedNotifications", "1")
        return true
    }
    private var wasConnected = false

    private fun countConnect() {
        if (store.get("reviewAsked") != null) return
        val n = (store.get("connects")?.toIntOrNull() ?: 0) + 1
        store.put("connects", n.toString())
        if (n >= REVIEW_AFTER_CONNECTS) {
            store.put("reviewAsked", "1")
            askForReview = true
        }
    }
    var loadError by mutableStateOf<String?>(null); private set
    /** Our own measured latency per server id. */
    val measured = mutableStateMapOf<String, Int>()

    var onboarded by mutableStateOf(store.get("onboarded") == "1"); private set
    /** The user agreed to the VPN disclosure (Play's VpnService policy). Nothing starts a VPN before that. */
    var vpnConsent by mutableStateOf(store.get("vpnConsent") == "1"); private set
    var theme by mutableStateOf(store.get("theme")?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.System); private set
    var protocol by mutableStateOf(store.get("protocol")?.let { runCatching { VpnProtocol.valueOf(it) }.getOrNull() } ?: VpnProtocol.Auto); private set
    var autoConnect by mutableStateOf(store.get("autoConnect") == "1"); private set
    var killSwitch by mutableStateOf(store.get("killSwitch") != "0"); private set
    var favourites by mutableStateOf(store.get("favourites")?.split('|')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()); private set
    var splitTunnel by mutableStateOf(
        SplitTunnel(
            store.get("splitMode")?.let { runCatching { SplitMode.valueOf(it) }.getOrNull() } ?: SplitMode.Off,
            store.get("splitApps")?.split('|')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet(),
        ),
    ); private set
    var protection by mutableStateOf(store.get("protection")?.let { runCatching { Protection.valueOf(it) }.getOrNull() } ?: Protection.Off); private set
    var blockedDomains by mutableStateOf(store.get("blockedDomains")?.split('|')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()); private set
    var allowLocalNetwork by mutableStateOf(store.get("allowLocalNetwork") != "0"); private set
    var autoRules by mutableStateOf(
        AutoConnectRules(
            onWifi = store.get("autoWifi") == "1",
            onMobile = store.get("autoMobile") == "1",
            trustedWifi = store.get("trustedWifi")?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet(),
        ),
    ); private set
    var profiles by mutableStateOf(store.get("profiles")?.lines()?.mapNotNull(ConnectionProfile::decode).orEmpty()); private set
    private var selectedId by mutableStateOf(store.get("selected"))

    var mode by mutableStateOf(store.get("mode")?.let { runCatching { ConnectMode.valueOf(it) }.getOrNull() } ?: ConnectMode.Vpn); private set
    private var dnsId by mutableStateOf(store.get("dns") ?: DnsChoice.AUTO.id)
    var customDns by mutableStateOf(store.get("customDns").orEmpty()); private set
    /** Measured latency per DNS server IP. */
    val dnsLatency = mutableStateMapOf<String, Int>()

    /** Everything the DNS picker lists (Custom only once an address is saved). */
    val dnsChoices: List<DnsChoice>
        get() = listOf(DnsChoice.AUTO) + DnsChoice.PROVIDERS + listOfNotNull(customDns.takeIf(::isIpv4)?.let(DnsChoice::custom))

    /** What the user picked; may be [DnsChoice.AUTO]. */
    val dnsSelection: DnsChoice get() = dnsChoices.firstOrNull { it.id == dnsId } ?: DnsChoice.AUTO

    /** The resolver actually used: a protection level decides it, else Automatic means the fastest measured provider. */
    val dnsInUse: DnsChoice get() = protection.dns ?: dnsSelection.takeIf { it.primary != null } ?: fastestDns

    /** The quickest of the built-in providers (what Automatic uses). */
    val fastestDns: DnsChoice
        get() = DnsChoice.PROVIDERS.filter { dnsLatency[it.primary] != null }.minByOrNull { dnsLatency[it.primary]!! }
            ?: DnsChoice.PROVIDERS.first()

    fun dnsLatencyOf(d: DnsChoice): Int? = (d.primary ?: fastestDns.primary)?.let { dnsLatency[it] }

    /** True when the VPN server is far enough away that DNS only would feel noticeably faster. */
    val vpnLooksSlow: Boolean get() = selected?.let(::latencyOf)?.let { it >= 150 } == true

    /** Only our own measurement: the list's ping is taken from its side of the world, not the user's. */
    fun latencyOf(s: Server): Int? = measured[s.id]

    /** The servers that offer the protocol chosen in Settings. */
    val usableServers: List<Server> get() = servers.filter(protocol::matches)

    fun serverCount(p: VpnProtocol) = servers.count(p::matches)

    /** The server the user picked, or the fastest one we know of. */
    val selected: Server?
        get() = usableServers.firstOrNull { it.id == selectedId } ?: fastest

    val fastest: Server?
        get() = ranked().firstOrNull()

    /** Servers that refused us this session; automatic picks skip them. */
    private val failing = mutableStateMapOf<String, Boolean>()
    /** When we picked the server, the next ones to try if it fails. */
    private var fallbacks = ArrayDeque<Server>()
    private var attempting: Server? = null

    private var checking: Job? = null
    /** The server [checking] is about, while it runs. */
    private var checkingId: String? = null
    /** Dead servers swapped since the user last pressed connect (an automatic pick moves on at most this often). */
    private var deadSwaps = 0
    /** The hand-picked server connected but passes no traffic: the Connect screen offers the fastest one instead. */
    var connectedButNoTraffic by mutableStateOf(false); private set

    /** Fastest first. UDP servers can't be timed, so they and other unmeasured ones follow in list order. */
    private fun ranked(): List<Server> {
        val (timed, untimed) = usableServers.partition { latencyOf(it) != null }
        val all = timed.sortedBy { latencyOf(it)!! } + untimed
        return all.filter { it.id !in failing }.ifEmpty { all }
    }

    val isAutoPick get() = usableServers.none { it.id == selectedId }

    fun finishOnboarding() { onboarded = true; store.put("onboarded", "1") }
    fun replayOnboarding() { onboarded = false; store.put("onboarded", null) }
    fun acceptVpnDisclosure() { vpnConsent = true; store.put("vpnConsent", "1") }
    fun updateTheme(t: ThemeMode) { theme = t; store.put("theme", t.name) }

    fun updateProtocol(p: VpnProtocol) {
        protocol = p
        store.put("protocol", p.name)
        // Move off the current server only if it doesn't offer the new protocol.
        val live = liveServer
        if (mode == ConnectMode.Vpn && live != null && !p.matches(live)) connectNow()
    }

    fun updateSplitTunnel(s: SplitTunnel) {
        if (s == splitTunnel) return
        // A mode with no apps routes like Off, so moving between those needs no reconnect.
        val routingChanged = s.isActive != splitTunnel.isActive || s.isActive
        splitTunnel = s
        store.put("splitMode", s.mode.name)
        store.put("splitApps", s.apps.sorted().joinToString("|"))
        engine.setSplitTunnel(s)
        if (routingChanged && mode == ConnectMode.Vpn) reconnectIfActive()
    }

    fun updateProtection(p: Protection) {
        if (p == protection) return
        protection = p
        store.put("protection", p.name)
        reconnectIfActive()
    }

    /** Adds a domain to the user's own block list. Returns false if it isn't a domain or the list is full. */
    fun addBlockedDomain(text: String): Boolean {
        val domain = normalizeDomain(text) ?: return false
        if (domain !in blockedDomains && blockedDomains.size >= MAX_BLOCKED_DOMAINS) return false
        writeBlockedDomains(blockedDomains + domain)
        return true
    }

    fun removeBlockedDomain(domain: String) = writeBlockedDomains(blockedDomains - domain)

    private fun writeBlockedDomains(domains: Set<String>) {
        if (domains == blockedDomains) return
        blockedDomains = domains
        store.put("blockedDomains", domains.sorted().joinToString("|"))
        engine.setBlockedDomains(domains)
        // DNS only swaps the list without dropping; Full VPN doesn't use it.
        if (mode == ConnectMode.DnsOnly) reconnectIfActive()
    }

    fun updateAllowLocalNetwork(v: Boolean) {
        if (v == allowLocalNetwork) return
        allowLocalNetwork = v
        store.put("allowLocalNetwork", if (v) "1" else "0")
        engine.setAllowLocalNetwork(v)
        if (mode == ConnectMode.Vpn) reconnectIfActive()
    }

    // Connection profiles

    /** The saved profile that matches the current settings, if any. */
    val activeProfile: ConnectionProfile?
        get() = profiles.firstOrNull {
            it.mode == mode && it.serverId == selectedId && it.protocol == protocol && it.dnsId == dnsId && it.protection == protection
        }

    /** Saves the current settings under [name], replacing a profile of the same name. */
    fun saveProfile(name: String): Boolean {
        val clean = ConnectionProfile.cleanName(name)
        if (clean.isEmpty()) return false
        val old = profiles.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        val profile = ConnectionProfile(old?.id ?: "p${System.currentTimeMillis()}", clean, mode, selectedId, protocol, dnsId, protection)
        writeProfiles(if (old == null) profiles + profile else profiles.map { if (it === old) profile else it })
        return true
    }

    fun deleteProfile(p: ConnectionProfile) = writeProfiles(profiles.filter { it.id != p.id })

    private fun writeProfiles(list: List<ConnectionProfile>) {
        profiles = list
        store.put("profiles", list.joinToString("\n") { it.encode() })
    }

    /** Switches every setting at once, so a running connection changes only one time. */
    fun applyProfile(p: ConnectionProfile) {
        mode = p.mode; store.put("mode", p.mode.name)
        selectedId = p.serverId; store.put("selected", p.serverId)
        protocol = p.protocol; store.put("protocol", p.protocol.name)
        dnsId = p.dnsId; store.put("dns", p.dnsId)
        protection = p.protection; store.put("protection", p.protection.name)
        reconnectIfActive()
    }

    // Auto-connect rules

    private var network = NetworkKind.None
    private var networkSsid: String? = null
    /** The user turned the VPN off here, so rules leave it off until the network changes. */
    private var manualOff = false
    private var startedByRule = false
    /** Asked to connect before the server list had loaded. */
    private var connectWhenReady = false

    fun updateAutoRules(rules: AutoConnectRules) {
        if (rules == autoRules) return
        autoRules = rules
        store.put("autoWifi", if (rules.onWifi) "1" else "0")
        store.put("autoMobile", if (rules.onMobile) "1" else "0")
        store.put("trustedWifi", rules.trustedWifi.sorted().joinToString("\n"))
        applyAutoRules()
    }

    fun networkChanged(kind: NetworkKind, ssid: String?) {
        if (kind == network && ssid == networkSsid) return
        network = kind
        networkSsid = ssid
        manualOff = false
        applyAutoRules()
    }

    private fun applyAutoRules() {
        when (autoRules.decide(network, networkSsid, killSwitch)) {
            AutoAction.Connect -> if (!manualOff && !isActive()) {
                startedByRule = true
                connectOrWait()
            }
            AutoAction.StayOff -> {
                connectWhenReady = false
                if (startedByRule && isActive()) { startedByRule = false; engine.disconnect() }
            }
            AutoAction.Nothing -> {}
        }
    }

    private fun connectOrWait() {
        if (!vpnConsent) return
        if (canConnect) connectNow() else connectWhenReady = true
    }

    /** The Quick Settings tile and the home screen widget. */
    fun quickToggle() { if (onboarded && vpnConsent) toggleConnection() }

    fun updateAutoConnect(v: Boolean) { autoConnect = v; store.put("autoConnect", if (v) "1" else "0") }
    fun updateKillSwitch(v: Boolean) { killSwitch = v; store.put("killSwitch", if (v) "1" else "0"); engine.setKillSwitch(v) }

    fun updateMode(m: ConnectMode) {
        if (m == mode) return
        mode = m
        store.put("mode", m.name)
        reconnectIfActive()
    }

    fun selectDns(d: DnsChoice) {
        dnsId = d.id
        store.put("dns", d.id)
        reconnectIfActive()
    }

    /** Saves a custom resolver and switches to it. Returns false if [ip] isn't an IPv4 address. */
    fun setCustomDns(ip: String): Boolean {
        val v = ip.trim()
        if (!isIpv4(v)) return false
        customDns = v
        store.put("customDns", v)
        scope.launch { tcpConnectMillis(v, 53, 2500)?.let { dnsLatency[v] = it } }
        selectDns(DnsChoice.custom(v))
        return true
    }

    private fun isActive() = engine.state.value.let { it is VpnState.Connected || it is VpnState.Connecting || it is VpnState.Blocked }

    private fun reconnectIfActive() { if (isActive()) connectNow() }

    /** The server the tunnel is on or getting onto, if any. */
    private val liveServer: Server?
        get() = when (val s = engine.state.value) {
            is VpnState.Connected -> s.server
            is VpnState.Connecting -> s.server
            is VpnState.Blocked -> s.server
            else -> null
        }

    private fun stopTrafficCheck() {
        checking?.cancel()
        checking = null
        checkingId = null
        connectedButNoTraffic = false
    }

    /**
     * Some VPN Gate servers accept the connection and then pass nothing, so "Protected" alone proves little.
     * An automatic pick moves on to the next fastest server; a hand-picked one stays, with a hint.
     */
    private fun checkTraffic(server: Server) {
        if (checkingId == server.id) return // already checking this one
        stopTrafficCheck()
        checkingId = server.id
        checking = scope.launch {
            val works = trafficCheck()
            checkingId = null
            // Still on this server (connected, or briefly reconnecting to it)?
            if (works || liveServer?.id != server.id) return@launch
            failing[server.id] = true
            if (isAutoPick && deadSwaps < MAX_DEAD_SWAPS) {
                deadSwaps++
                connectNow()
            } else {
                connectedButNoTraffic = true
            }
        }
    }

    /** From the no-traffic hint: give up the hand-picked server for the fastest working one. */
    fun useFastestInstead() {
        deadSwaps = 0
        select(null)
        if (!isActive()) connectNow()
    }

    private fun connectNow() {
        if (!vpnConsent) return
        stopTrafficCheck()
        when (mode) {
            ConnectMode.Vpn -> {
                val first = selected ?: return
                fallbacks = if (isAutoPick) ArrayDeque(ranked().filter { it.id != first.id }.take(2)) else ArrayDeque()
                attempting = first
                engine.connect(first, protocol, dnsInUse)
            }
            ConnectMode.DnsOnly -> engine.connectDnsOnly(dnsInUse)
        }
    }

    val canConnect get() = mode == ConnectMode.DnsOnly || selected != null

    fun toggleFavourite(s: Server) {
        favourites = if (s.id in favourites) favourites - s.id else favourites + s.id
        store.put("favourites", favourites.joinToString("|"))
    }

    /** Pick a server (null = fastest). Reconnects if already connected. */
    fun select(s: Server?) {
        deadSwaps = 0
        selectedId = s?.id
        store.put("selected", s?.id)
        if (mode == ConnectMode.Vpn) reconnectIfActive()
    }

    fun toggleConnection() {
        // A block left from while the app was closed: nothing is retrying, so the button reconnects.
        val waitingForReconnect = engine.state.value.let { it is VpnState.Blocked && it.server == null }
        if (isActive() && !waitingForReconnect) {
            manualOff = true
            startedByRule = false
            connectWhenReady = false
            engine.disconnect()
        } else {
            manualOff = false
            deadSwaps = 0
            connectOrWait()
        }
    }

    fun refresh(thenAutoConnect: Boolean = false) {
        if (loading) return
        failing.clear() // a fresh list gets a fresh chance
        scope.launch {
            loading = true
            loadError = null
            if (servers.isEmpty()) {
                servers = source.cached()
                if (servers.isNotEmpty()) scope.launch { measureLatency() }
            }
            try {
                val fresh = source.fetch()
                if (fresh.isNotEmpty()) servers = fresh
                if (servers.isEmpty()) loadError = "No servers are available right now."
            } catch (e: Throwable) {
                if (servers.isEmpty()) loadError = "Couldn't load servers. Check your internet connection."
            }
            loading = false
            val wanted = connectWhenReady || (thenAutoConnect && autoConnect)
            connectWhenReady = false
            if (wanted && engine.state.value is VpnState.Disconnected) connectNow()
            measureLatency()
        }
    }

    private suspend fun measureLatency() {
        val gate = Semaphore(12)
        servers.filter { it.tcpPort != null }.map { s ->
            scope.async {
                gate.withPermit {
                    tcpConnectMillis(s.ip, s.tcpPort!!, 2500)?.let { measured[s.id] = it }
                }
            }
        }.awaitAll()
    }

    fun measureDns() {
        val ips = (DnsChoice.PROVIDERS.mapNotNull { it.primary } + Protection.entries.mapNotNull { it.dns?.primary } +
            listOfNotNull(customDns.takeIf(::isIpv4))).distinct()
        for (ip in ips) scope.launch { tcpConnectMillis(ip, 53, 2500)?.let { dnsLatency[ip] = it } }
    }

    // Speed test

    val speedTest = SpeedTest(scope)
    var speedHistory by mutableStateOf(loadHistory()); private set

    /** What a speed test would measure right now, in words. */
    val speedContext: String
        get() = when (val s = engine.state.value) {
            is VpnState.Connected -> s.server?.let { "VPN · ${it.country}" } ?: "DNS only · ${s.dns.name}"
            else -> "Without VPN"
        }

    fun runSpeedTest() {
        val ctx = speedContext
        speedTest.start { result -> saveResult(ctx, result) }
    }

    private fun saveResult(ctx: String, r: SpeedState) {
        val entry = SpeedResult(ctx, r.pingMs ?: 0, r.downMbps ?: 0.0, r.upMbps ?: 0.0)
        speedHistory = (listOf(entry) + speedHistory).take(5)
        store.put("speedHistory", speedHistory.joinToString("\n") { "${it.context}|${it.pingMs}|${it.downMbps}|${it.upMbps}" })
    }

    private fun loadHistory(): List<SpeedResult> =
        store.get("speedHistory")?.lines()?.mapNotNull { line ->
            val p = line.split('|')
            if (p.size != 4) null else SpeedResult(p[0], p[1].toIntOrNull() ?: 0, p[2].toDoubleOrNull() ?: 0.0, p[3].toDoubleOrNull() ?: 0.0)
        }.orEmpty()

    /**
     * The server to try when the one in use dropped and didn't come back on a quick retry. An automatic
     * pick moves on to the next fastest (the dropped one is skipped for the session); a server the user
     * picked is kept, as with a failed connect.
     */
    fun serverAfterDrop(dropped: Server): Server? {
        if (mode != ConnectMode.Vpn || !isAutoPick) return null
        failing[dropped.id] = true
        return ranked().firstOrNull { it.id != dropped.id }
    }

    init {
        engine.serverAfterDrop = ::serverAfterDrop
        scope.launch {
            engine.state.collect { s ->
                if (s is VpnState.Connected && !wasConnected) countConnect()
                wasConnected = s is VpnState.Connected
                when (s) {
                    is VpnState.Failed -> {
                        attempting?.let { failing[it.id] = true }
                        val next = fallbacks.removeFirstOrNull()
                        if (next != null && mode == ConnectMode.Vpn) {
                            attempting = next
                            engine.connect(next, protocol, dnsInUse)
                        }
                    }
                    is VpnState.Connected -> {
                        fallbacks.clear()
                        attempting = null
                        if (mode == ConnectMode.Vpn) s.server?.let(::checkTraffic)
                    }
                    VpnState.Disconnected -> { fallbacks.clear(); attempting = null; stopTrafficCheck() }
                    else -> {} // a brief reconnect of the same server doesn't stop its check
                }
            }
        }
    }

    fun start() {
        engine.setKillSwitch(killSwitch)
        engine.setSplitTunnel(splitTunnel)
        engine.setBlockedDomains(blockedDomains)
        engine.setAllowLocalNetwork(allowLocalNetwork)
        measureDns()
        refresh(thenAutoConnect = true)
    }
}

/** Dead servers an automatic pick swaps per connect before it settles and shows the hint. */
const val MAX_DEAD_SWAPS = 3

/** Successful connects before the app asks for a store rating (once). */
const val REVIEW_AFTER_CONNECTS = 3

data class SpeedResult(val context: String, val pingMs: Int, val downMbps: Double, val upMbps: Double)
