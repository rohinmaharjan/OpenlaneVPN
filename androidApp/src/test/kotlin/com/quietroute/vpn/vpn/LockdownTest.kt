package com.quietroute.vpn.vpn

import com.quietroute.vpn.model.DnsChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class LockdownTest {
    private val dns = DnsChoice.AUTO
    private val on = VpnState.Connected(null, TimeSource.Monotonic.markNow(), null, dns)

    @Test fun `a connected DNS only state shows lockdown`() {
        assertTrue((withLockdown(on, true) as VpnState.Connected).lockdown)
    }

    @Test fun `lockdown turned off clears the warning`() {
        assertEquals(false, (withLockdown(on.copy(lockdown = true), false) as VpnState.Connected).lockdown)
    }

    @Test fun `an unchanged state is kept as is`() {
        assertSame(on, withLockdown(on, false))
    }

    @Test fun `only a connected state carries it`() {
        assertSame(VpnState.Disconnected, withLockdown(VpnState.Disconnected, true))
    }
}
