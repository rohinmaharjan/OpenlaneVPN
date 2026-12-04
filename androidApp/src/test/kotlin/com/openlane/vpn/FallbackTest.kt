package com.openlane.vpn

import com.openlane.vpn.data.KeyValueStore
import com.openlane.vpn.data.ServerSource
import com.openlane.vpn.model.AppRouting
import com.openlane.vpn.model.AutoConnectRules
import com.openlane.vpn.model.DnsChoice
import com.openlane.vpn.model.NetworkKind
import com.openlane.vpn.model.Protection
import com.openlane.vpn.model.Server
import com.openlane.vpn.model.SplitMode
import com.openlane.vpn.model.SplitTunnel
import com.openlane.vpn.model.VpnProtocol
import com.openlane.vpn.vpn.Traffic
import com.openlane.vpn.vpn.VpnEngine
import com.openlane.vpn.vpn.VpnState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
class FallbackTest {
    private class MemoryStore(consented: Boolean = true) : KeyValueStore {
        val map = mutableMapOf<String, String>().apply { if (consented) put("vpnConsent", "1") }
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private class FakeSource(val list: List<Server>) : ServerSource {
        override val name = "fake"
        override suspend fun fetch() = list
    }

    /** Records which servers were tried; the test decides how each attempt ends. */
    private class FakeEngine : VpnEngine {
        override val state = MutableStateFlow<VpnState>(VpnState.Disconnected)
        override val traffic = MutableStateFlow(Traffic())
        val tried = mutableListOf<String>()
        var split: SplitTunnel? = null
        override fun setSplitTunnel(split: SplitTunnel) { this.split = split }
        var lastDns: DnsChoice? = null
        override fun connect(server: Server, protocol: VpnProtocol, dns: DnsChoice) {
            tried += server.id
            lastDns = dns
            state.value = VpnState.Connecting(server, "Reaching server")
        }
        override fun connectDnsOnly(dns: DnsChoice) {}
        override fun disconnect() { state.value = VpnState.Disconnected }
        override var serverAfterDrop: ((dropped: Server) -> Server?)? = null
        fun fail() { state.value = VpnState.Failed("refused") }
        fun succeed() {
            val s = (state.value as VpnState.Connecting).server
            state.value = VpnState.Connected(s, TimeSource.Monotonic.markNow(), VpnProtocol.OpenVpnTcp, DnsChoice.PROVIDERS[0])
        }
    }

    @Test fun `protection decides the dns and reconnects a running vpn`() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.toggleConnection()
        engine.succeed()
        model.updateProtection(Protection.Family)
        assertEquals("94.140.14.15", model.dnsInUse.primary)
        assertEquals("94.140.14.15", engine.lastDns?.primary)
        assertEquals(2, engine.tried.size)
    }

    @Test fun `a profile restores settings with one reconnect`() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.updateProtection(Protection.Malware)
        assertTrue(model.saveProfile("Safe"))
        val saved = model.profiles.single()
        assertEquals(saved.id, model.activeProfile?.id)
        model.updateProtection(Protection.Off)
        assertEquals(null, model.activeProfile)
        model.toggleConnection()
        engine.succeed()
        model.applyProfile(saved)
        assertEquals(Protection.Malware, model.protection)
        assertEquals(2, engine.tried.size)
    }

    @Test fun `rules connect but leave a manual disconnect alone until the network changes`() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.updateAutoRules(AutoConnectRules(onWifi = true))
        model.networkChanged(NetworkKind.Wifi, "Cafe")
        assertEquals(1, engine.tried.size)
        engine.succeed()
        model.toggleConnection()
        model.networkChanged(NetworkKind.Wifi, "Cafe")
        assertEquals(1, engine.tried.size)
        model.networkChanged(NetworkKind.Wifi, "Hotel")
        assertEquals(2, engine.tried.size)
    }

    @Test fun `trusted wifi turns off only what a rule started`() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.updateKillSwitch(false)
        model.updateAutoRules(AutoConnectRules(onWifi = true, trustedWifi = setOf("Home")))
        model.networkChanged(NetworkKind.Wifi, "Cafe")
        engine.succeed()
        model.networkChanged(NetworkKind.Wifi, "Home")
        assertEquals(VpnState.Disconnected, engine.state.value)
        model.toggleConnection()
        engine.succeed()
        model.networkChanged(NetworkKind.Mobile, null)
        model.networkChanged(NetworkKind.Wifi, "Home")
        assertTrue(engine.state.value is VpnState.Connected)
    }

    private fun server(id: String, protocol: VpnProtocol = VpnProtocol.OpenVpnTcp) = Server(
        id = id, countryCode = "JP", country = id, host = id, ip = "192.0.2.1", tcpPort = null,
        reportedPingMs = null, speedMbps = 1.0, sessions = 1, score = 1, protocols = setOf(protocol),
        openVpnConfig = "client", operator = "",
    )

    /** TCP servers t1 and t2 are timed; UDP servers u1 and u2 can't be. */
    private fun mixedSetup(scope: CoroutineScope, store: MemoryStore = MemoryStore()): Pair<AppModel, FakeEngine> {
        val engine = FakeEngine()
        val list = listOf(
            server("u1", VpnProtocol.OpenVpnUdp), server("t1"), server("u2", VpnProtocol.OpenVpnUdp), server("t2"),
        )
        val model = AppModel(store, engine, FakeSource(list), scope)
        model.refresh()
        model.measured["t1"] = 50
        model.measured["t2"] = 60
        return model to engine
    }

    @Test
    fun protocolLimitsTheServersAndFallbacks() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = mixedSetup(backgroundScope)
        assertEquals("t1", model.selected?.id)
        model.updateProtocol(VpnProtocol.OpenVpnUdp)
        assertEquals(listOf("u1", "u2"), model.usableServers.map { it.id })
        model.toggleConnection()
        engine.fail()
        assertEquals(listOf("u1", "u2"), engine.tried)
    }

    @Test
    fun aPickedServerReturnsWhenItsProtocolDoes() = runTest(UnconfinedTestDispatcher()) {
        val (model, _) = mixedSetup(backgroundScope)
        model.select(model.servers.first { it.id == "t2" })
        model.updateProtocol(VpnProtocol.OpenVpnUdp)
        assertEquals("u1", model.selected?.id)
        assertEquals(true, model.isAutoPick)
        model.updateProtocol(VpnProtocol.Auto)
        assertEquals("t2", model.selected?.id)
    }

    @Test
    fun changingProtocolReconnectsOnlyWhenTheServerNoLongerFits() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = mixedSetup(backgroundScope)
        model.toggleConnection()
        engine.succeed()
        model.updateProtocol(VpnProtocol.OpenVpnTcp)
        assertEquals(listOf("t1"), engine.tried)
        model.updateProtocol(VpnProtocol.OpenVpnUdp)
        assertEquals(listOf("t1", "u1"), engine.tried)
    }

    @Test
    fun aSavedWireGuardChoiceBecomesAutomatic() = runTest(UnconfinedTestDispatcher()) {
        val store = MemoryStore().apply { map["protocol"] = "WireGuard" }
        val (model, _) = mixedSetup(backgroundScope, store)
        assertEquals(VpnProtocol.Auto, model.protocol)
    }

    @Test
    fun splitTunnelIsSavedSentToTheEngineAndReconnects() = runTest(UnconfinedTestDispatcher()) {
        val store = MemoryStore()
        val (model, engine) = mixedSetup(backgroundScope, store)
        model.toggleConnection()
        engine.succeed()
        model.updateSplitTunnel(SplitTunnel(SplitMode.Only)) // no apps: routes the same, so no reconnect
        assertEquals(listOf("t1"), engine.tried)
        val split = SplitTunnel(SplitMode.Exclude, setOf("com.example.bank"))
        model.updateSplitTunnel(split)
        assertEquals(split, engine.split)
        assertEquals(listOf("t1", "t1"), engine.tried)
        model.updateSplitTunnel(split) // unchanged: no second reconnect
        assertEquals(2, engine.tried.size)
        assertEquals(split, mixedSetup(backgroundScope, store).first.splitTunnel)
    }

    @Test
    fun killSwitchBlocksTheSameAppsAsTheTunnel() {
        // Android hands the VPN over without a gap only when both list the same apps.
        val me = "com.openlane.vpn"
        val off = SplitTunnel()
        assertEquals(AppRouting(emptySet(), true), off.tunnelRouting(me))
        assertEquals(off.tunnelRouting(me), off.killSwitchRouting(me))

        val exclude = SplitTunnel(SplitMode.Exclude, setOf("a"))
        assertEquals(AppRouting(setOf("a"), true), exclude.tunnelRouting(me))
        assertEquals(exclude.tunnelRouting(me), exclude.killSwitchRouting(me))

        val only = SplitTunnel(SplitMode.Only, setOf("a"))
        assertEquals(AppRouting(setOf("a", me), false), only.tunnelRouting(me))
        assertEquals(only.tunnelRouting(me), only.killSwitchRouting(me))

        val excludeSelf = SplitTunnel(SplitMode.Exclude, setOf(me, "a"))
        assertEquals(AppRouting(setOf("a"), true), excludeSelf.killSwitchRouting(me))
    }

    @Test
    fun splitModesWithNoAppsProtectEverything() {
        val me = "com.openlane.vpn"
        for (mode in SplitMode.entries) {
            val split = SplitTunnel(mode)
            assertEquals(AppRouting(emptySet(), true), split.tunnelRouting(me))
            assertEquals(AppRouting(emptySet(), true), split.killSwitchRouting(me))
        }
    }

    @Test fun `nothing starts a vpn before the disclosure is accepted`() = runTest(UnconfinedTestDispatcher()) {
        val store = MemoryStore(consented = false)
        val (model, engine) = setup(backgroundScope, store)
        model.toggleConnection()
        model.quickToggle()
        model.updateAutoRules(AutoConnectRules(onWifi = true))
        model.networkChanged(NetworkKind.Wifi, "Cafe")
        assertTrue(engine.tried.isEmpty())

        model.acceptVpnDisclosure()
        assertEquals("1", store.map["vpnConsent"])
        model.toggleConnection()
        assertEquals(1, engine.tried.size)
    }

    /** Servers a..e, measured fastest first. */
    private fun setup(scope: CoroutineScope, store: MemoryStore = MemoryStore()): Pair<AppModel, FakeEngine> {
        val engine = FakeEngine()
        val list = listOf("a", "b", "c", "d", "e").map(::server)
        val model = AppModel(store, engine, FakeSource(list), scope)
        model.refresh()
        list.forEachIndexed { i, s -> model.measured[s.id] = 50 + i * 10 }
        return model to engine
    }

    @Test
    fun autoPickTriesTheNextTwoFastest() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.toggleConnection()
        engine.fail()
        engine.fail()
        engine.fail()
        assertEquals(listOf("a", "b", "c"), engine.tried) // then it gives up and shows the error
        assertEquals(VpnState.Failed("refused"), engine.state.value)
    }

    @Test
    fun stopsFallingBackOnceConnected() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.toggleConnection()
        engine.fail()
        engine.succeed()
        assertEquals(listOf("a", "b"), engine.tried)
        assertEquals("b", (engine.state.value as VpnState.Connected).server?.id)
    }

    @Test
    fun failedServersAreSkippedNextTime() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.toggleConnection()
        engine.fail() // a
        engine.succeed() // b
        model.toggleConnection() // off
        assertEquals("b", model.selected?.id) // a is skipped as the fastest now
        model.toggleConnection()
        assertEquals("b", engine.tried.last())
    }

    @Test
    fun aServerPickedByHandHasNoFallback() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.select(model.servers.first { it.id == "c" })
        model.toggleConnection()
        engine.fail()
        assertEquals(listOf("c"), engine.tried)
    }

    @Test
    fun asksForARatingOnceAfterTheThirdConnect() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        repeat(REVIEW_AFTER_CONNECTS - 1) {
            model.toggleConnection(); engine.succeed(); model.toggleConnection()
        }
        assertEquals(false, model.askForReview)
        model.toggleConnection(); engine.succeed()
        assertEquals(true, model.askForReview)
        model.reviewRequested()
        model.toggleConnection(); model.toggleConnection(); engine.succeed()
        assertEquals(false, model.askForReview) // never twice
    }

    @Test
    fun afterADropAnAutoPickMovesToTheNextFastest() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.toggleConnection()
        engine.succeed() // a
        val a = model.servers.first { it.id == "a" }
        assertEquals("b", engine.serverAfterDrop?.invoke(a)?.id)
        assertEquals("b", model.selected?.id) // a is skipped for the rest of the session
        val b = model.servers.first { it.id == "b" }
        assertEquals("c", engine.serverAfterDrop?.invoke(b)?.id)
    }

    @Test
    fun afterADropAServerPickedByHandIsKept() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        val c = model.servers.first { it.id == "c" }
        model.select(c)
        model.toggleConnection()
        engine.succeed()
        assertEquals(null, engine.serverAfterDrop?.invoke(c))
        assertEquals("c", model.selected?.id)
    }

    @Test
    fun afterADropEveryServerFailingStillGivesOne() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        val all = model.servers
        var last: Server? = null
        for (s in all) last = engine.serverAfterDrop?.invoke(s)
        // Every server has dropped once: the list starts over rather than giving up.
        assertTrue(last != null)
    }
}
