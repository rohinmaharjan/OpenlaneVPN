package com.quietroute.vpn.vpn

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TunnelWatchTest {
    @Test fun `a running tunnel that stops counts as ended`() {
        assertTrue(TunnelWatch().apply { connected() }.ended())
    }

    @Test fun `a status from before the tunnel came up is ignored`() {
        assertFalse(TunnelWatch().ended())
    }

    @Test fun `one failure is reported once`() {
        val watch = TunnelWatch().apply { connected() }
        watch.ended()
        assertFalse(watch.ended())
    }

    @Test fun `a tunnel that comes back can end again`() {
        val watch = TunnelWatch().apply { connected(); ended(); connected() }
        assertTrue(watch.ended())
    }
}
