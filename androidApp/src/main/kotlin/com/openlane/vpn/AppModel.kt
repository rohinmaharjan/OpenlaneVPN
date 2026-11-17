package com.openlane.vpn

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.openlane.vpn.data.KeyValueStore
import com.openlane.vpn.data.ServerSource
import com.openlane.vpn.data.tcpConnectMillis
import com.openlane.vpn.model.ConnectMode
import com.openlane.vpn.model.DnsChoice
import com.openlane.vpn.model.Server
import com.openlane.vpn.model.ThemeMode
import com.openlane.vpn.model.VpnProtocol
import com.openlane.vpn.model.isIpv4
import com.openlane.vpn.speed.SpeedState
import com.openlane.vpn.speed.SpeedTest
import com.openlane.vpn.vpn.VpnEngine
import com.openlane.vpn.vpn.VpnState
import kotlinx.coroutines.CoroutineScope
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
) {
    val sourceName get() = source.name

    var servers by mutableStateOf<List<Server>>(emptyList()); private set
    var loading by mutableStateOf(false); private set

    /** Turns true once, after the third successful connect: the UI then asks the store for a rating. */
    var askForReview by mutableStateOf(false); private set
    fun reviewRequested() { askForReview = false }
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
    var theme by mutableStateOf(store.get("theme")?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.System); private set
    var protocol by mutableStateOf(store.get("protocol")?.let { runCatching { VpnProtocol.valueOf(it) }.getOrNull() } ?: VpnProtocol.Auto); private set
    var autoConnect by mutableStateOf(store.get("autoConnect") == "1"); private set
    var killSwitch by mutableStateOf(store.get("killSwitch") != "0"); private set
    var favourites by mutableStateOf(store.get("favourites")?.split('|')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()); private set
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

    /** The resolver actually used: Automatic resolves to the fastest measured provider. */
    val dnsInUse: DnsChoice get() = dnsSelection.takeIf { it.primary != null } ?: fastestDns

    /** The quickest of the built-in providers (what Automatic uses). */
    val fastestDns: DnsChoice
        get() = DnsChoice.PROVIDERS.filter { dnsLatency[it.primary] != null }.minByOrNull { dnsLatency[it.primary]!! }
            ?: DnsChoice.PROVIDERS.first()

    fun dnsLatencyOf(d: DnsChoice): Int? = (d.primary ?: fastestDns.primary)?.let { dnsLatency[it] }

    /** True when the VPN server is far enough away that DNS only would feel noticeably faster. */
    val vpnLooksSlow: Boolean get() = selected?.let(::latencyOf)?.let { it >= 150 } == true

    /** Only our own measurement: the list's ping is taken from its side of the world, not the user's. */
    fun latencyOf(s: Server): Int? = measured[s.id]

    /** The server the user picked, or the fastest one we know of. */
    val selected: Server?
        get() = servers.firstOrNull { it.id == selectedId } ?: fastest

    val fastest: Server?
        get() = byLatency().firstOrNull() ?: servers.firstOrNull()

    /** Servers that refused us this session; automatic picks skip them. */
    private val failing = mutableStateMapOf<String, Boolean>()
    /** When we picked the server, the next ones to try if it fails. */
    private var fallbacks = ArrayDeque<Server>()
    private var attempting: Server? = null

    private fun byLatency(): List<Server> {
        val measuredServers = servers.filter { latencyOf(it) != null }.sortedBy { latencyOf(it)!! }
        return measuredServers.filter { it.id !in failing }.ifEmpty { measuredServers }
    }

    val isAutoPick get() = servers.none { it.id == selectedId }

    fun finishOnboarding() { onboarded = true; store.put("onboarded", "1") }
    fun replayOnboarding() { onboarded = false; store.put("onboarded", null) }
    fun updateTheme(t: ThemeMode) { theme = t; store.put("theme", t.name) }
    fun updateProtocol(p: VpnProtocol) { protocol = p; store.put("protocol", p.name) }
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

    private fun connectNow() {
        when (mode) {
            ConnectMode.Vpn -> {
                val first = selected ?: return
                fallbacks = if (isAutoPick) ArrayDeque(byLatency().filter { it.id != first.id }.take(2)) else ArrayDeque()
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
        selectedId = s?.id
        store.put("selected", s?.id)
        if (mode == ConnectMode.Vpn) reconnectIfActive()
    }

    fun toggleConnection() {
        if (isActive()) engine.disconnect() else connectNow()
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
            if (thenAutoConnect && autoConnect && engine.state.value is VpnState.Disconnected) connectNow()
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
        val ips = (DnsChoice.PROVIDERS.mapNotNull { it.primary } + listOfNotNull(customDns.takeIf(::isIpv4))).distinct()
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

    init {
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
                    is VpnState.Connected, VpnState.Disconnected -> { fallbacks.clear(); attempting = null }
                    else -> {}
                }
            }
        }
    }

    fun start() {
        engine.setKillSwitch(killSwitch)
        measureDns()
        refresh(thenAutoConnect = true)
    }
}

/** Successful connects before the app asks for a store rating (once). */
const val REVIEW_AFTER_CONNECTS = 3

data class SpeedResult(val context: String, val pingMs: Int, val downMbps: Double, val upMbps: Double)
