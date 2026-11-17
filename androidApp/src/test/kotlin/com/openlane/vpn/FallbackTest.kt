package com.openlane.vpn

import com.openlane.vpn.data.KeyValueStore
import com.openlane.vpn.data.ServerSource
import com.openlane.vpn.model.DnsChoice
import com.openlane.vpn.model.Server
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
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
class FallbackTest {
    private class MemoryStore : KeyValueStore {
        val map = mutableMapOf<String, String>()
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
        override fun connect(server: Server, protocol: VpnProtocol, dns: DnsChoice) {
            tried += server.id
            state.value = VpnState.Connecting(server, "Reaching server")
        }
        override fun connectDnsOnly(dns: DnsChoice) {}
        override fun disconnect() { state.value = VpnState.Disconnected }
        fun fail() { state.value = VpnState.Failed("refused") }
        fun succeed() {
            val s = (state.value as VpnState.Connecting).server
            state.value = VpnState.Connected(s, TimeSource.Monotonic.markNow(), VpnProtocol.OpenVpnTcp, DnsChoice.PROVIDERS[0])
        }
    }

    private fun server(id: String) = Server(
        id = id, countryCode = "JP", country = id, host = id, ip = "192.0.2.1", tcpPort = null,
        reportedPingMs = null, speedMbps = 1.0, sessions = 1, score = 1, protocols = setOf(VpnProtocol.OpenVpnTcp),
        openVpnConfig = "client", operator = "",
    )

    /** Servers a..e, measured fastest first. */
    private fun setup(scope: CoroutineScope): Pair<AppModel, FakeEngine> {
        val engine = FakeEngine()
        val list = listOf("a", "b", "c", "d", "e").map(::server)
        val model = AppModel(MemoryStore(), engine, FakeSource(list), scope)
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
}
