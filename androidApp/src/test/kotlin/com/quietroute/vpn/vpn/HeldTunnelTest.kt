package com.quietroute.vpn.vpn

import kotlin.test.Test
import kotlin.test.assertEquals

class HeldTunnelTest {
    private val closed = mutableListOf<String>()
    private val waiting = mutableListOf<() -> Unit>()
    private val held = HeldTunnel<String>(close = { closed += it }, later = { waiting += it })

    private fun later() { waiting.toList().forEach { it() }; waiting.clear() }

    @Test fun `a held tunnel stays open`() {
        held.hold("a")
        later()
        assertEquals(emptyList(), closed)
    }

    @Test fun `release closes it at once`() {
        held.hold("a")
        held.release()
        assertEquals(listOf("a"), closed)
    }

    @Test fun `the block lets the dead tunnel go a moment later`() {
        held.hold("a")
        held.releaseLater()
        assertEquals(emptyList(), closed)
        later()
        assertEquals(listOf("a"), closed)
    }

    @Test fun `a new tunnel replaces the last one a moment later`() {
        held.hold("a")
        held.hold("b")
        assertEquals(emptyList(), closed)
        later()
        assertEquals(listOf("a"), closed)
    }

    @Test fun `a delayed release leaves a newer tunnel alone`() {
        held.hold("a")
        held.releaseLater()
        held.hold("b")
        later()
        assertEquals(listOf("a"), closed)
    }

    @Test fun `turning off does not wait for a delayed release`() {
        held.hold("a")
        held.releaseLater()
        held.hold("b")
        held.release()
        assertEquals(setOf("a", "b"), closed.toSet())
        later()
        assertEquals(2, closed.size)
    }

    @Test fun `a tunnel that arrives after the service ended is closed`() {
        held.shut()
        held.hold("late")
        assertEquals(listOf("late"), closed)
    }

    @Test fun `a tunnel can be held again after a release`() {
        held.hold("a")
        held.release()
        held.hold("b")
        assertEquals(listOf("a"), closed)
    }
}
