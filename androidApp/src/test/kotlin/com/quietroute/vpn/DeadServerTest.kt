package com.quietroute.vpn

import com.quietroute.vpn.data.KeyValueStore
import com.quietroute.vpn.data.ServerSource
import com.quietroute.vpn.model.ConnectMode
import com.quietroute.vpn.model.DnsChoice
import com.quietroute.vpn.model.Server
import com.quietroute.vpn.model.VpnProtocol
import com.quietroute.vpn.vpn.Traffic
import com.quietroute.vpn.vpn.VpnEngine
import com.quietroute.vpn.vpn.VpnState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** Servers that connect but pass no traffic (the check after each Full VPN connect). */
class DeadServerTest {
    private class MemoryStore : KeyValueStore {
        val map = mutableMapOf("vpnConsent" to "1")
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private class FakeSource(val list: List<Server>) : ServerSource {
        override val name = "fake"
        override suspend fun fetch() = list
    }

    private class FakeEngine : VpnEngine {
        override val state = MutableStateFlow<VpnState>(VpnState.Disconnected)
        override val traffic = MutableStateFlow(Traffic())
        val tried = mutableListOf<String>()
        override fun connect(server: Server, protocol: VpnProtocol, dns: DnsChoice) {
            tried += server.id
            state.value = VpnState.Connecting(server, "Reaching server")
        }
        override fun connectDnsOnly(dns: DnsChoice) { state.value = VpnState.Connected(null, TimeSource.Monotonic.markNow(), null, dns) }
        override fun disconnect() { state.value = VpnState.Disconnected }
        fun succeed() {
            val s = (state.value as VpnState.Connecting).server
            state.value = VpnState.Connected(s, TimeSource.Monotonic.markNow(), VpnProtocol.OpenVpnTcp, DnsChoice.PROVIDERS[0])
        }
    }

    /** Each traffic check waits here until the test gives its verdict. */
    private val checks = mutableListOf<CompletableDeferred<Boolean>>()
    private fun verdict(works: Boolean) = checks.last().complete(works)

    private fun server(id: String) = Server(
        id = id, countryCode = "JP", country = id, host = id, ip = "192.0.2.1", tcpPort = null,
        reportedPingMs = null, speedMbps = 1.0, sessions = 1, score = 1, protocols = setOf(VpnProtocol.OpenVpnTcp),
        openVpnConfig = "client", operator = "",
    )

    /** Servers a..f, measured fastest first. */
    private fun setup(scope: CoroutineScope): Pair<AppModel, FakeEngine> {
        val engine = FakeEngine()
        val list = listOf("a", "b", "c", "d", "e", "f").map(::server)
        val check: suspend () -> Boolean = { CompletableDeferred<Boolean>().also { checks += it }.await() }
        val model = AppModel(MemoryStore(), engine, FakeSource(list), scope, trafficCheck = check)
        model.refresh()
        list.forEachIndexed { i, s -> model.measured[s.id] = 50 + i * 10 }
        return model to engine
    }

    @Test fun `a server that passes traffic stays`() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.toggleConnection()
        engine.succeed()
        assertEquals(1, checks.size)
        verdict(true)
        assertEquals(listOf("a"), engine.tried)
        assertFalse(model.connectedButNoTraffic)
    }

    @Test fun `an automatic pick moves on from a dead server`() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.toggleConnection()
        engine.succeed()
        verdict(false)
        assertEquals(listOf("a", "b"), engine.tried)
        engine.succeed()
        verdict(true)
        assertEquals(listOf("a", "b"), engine.tried)
        assertFalse(model.connectedButNoTraffic)
        // The dead one is skipped for the session.
        model.toggleConnection()
        model.toggleConnection()
        assertEquals("b", engine.tried.last())
    }

    @Test fun `an automatic pick gives up after three swaps and shows the hint`() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.toggleConnection()
        repeat(MAX_DEAD_SWAPS + 1) { engine.succeed(); verdict(false) }
        assertEquals(listOf("a", "b", "c", "d"), engine.tried)
        assertTrue(model.connectedButNoTraffic)
        assertTrue(engine.state.value is VpnState.Connected)
        // Pressing connect again starts a fresh count.
        model.toggleConnection()
        assertFalse(model.connectedButNoTraffic)
        model.toggleConnection()
        engine.succeed(); verdict(false)
        assertEquals("f", engine.tried.last())
    }

    @Test fun `a hand-picked dead server stays, and use fastest moves off it`() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.select(model.servers.first { it.id == "c" })
        model.toggleConnection()
        engine.succeed()
        verdict(false)
        assertEquals(listOf("c"), engine.tried)
        assertTrue(model.connectedButNoTraffic)

        model.useFastestInstead()
        assertFalse(model.connectedButNoTraffic)
        assertEquals("a", engine.tried.last())
        assertTrue(model.isAutoPick)
    }

    @Test fun `a verdict that arrives after disconnecting changes nothing`() = runTest(UnconfinedTestDispatcher()) {
        val (model, engine) = setup(backgroundScope)
        model.toggleConnection()
        engine.succeed()
        model.toggleConnection()
        verdict(false)
        assertEquals(listOf("a"), engine.tried)
        assertTrue(engine.state.value is VpnState.Disconnected)
        assertFalse(model.connectedButNoTraffic)
    }

    @Test fun `dns only is not checked`() = runTest(UnconfinedTestDispatcher()) {
        val (model, _) = setup(backgroundScope)
        model.updateMode(ConnectMode.DnsOnly)
        model.toggleConnection()
        assertTrue(checks.isEmpty())
    }
}
