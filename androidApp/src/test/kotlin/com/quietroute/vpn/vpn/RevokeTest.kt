package com.quietroute.vpn.vpn

import com.quietroute.vpn.model.DnsChoice
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class RevokeTest {
    private val connected = VpnState.Connected(null, TimeSource.Monotonic.markNow(), null, DnsChoice.AUTO)
    private val connecting = VpnState.Connecting(null, "Reaching server")

    @Test fun `turning the VPN off in Android ends a connection`() = assertTrue(endsOnRevoke(connected, blocking = false))

    @Test fun `it ends a block`() = assertTrue(endsOnRevoke(VpnState.Blocked(null), blocking = true))

    @Test fun `it ends a retry behind a block`() = assertTrue(endsOnRevoke(connecting, blocking = true))

    @Test fun `a connection the user just started goes on`() = assertFalse(endsOnRevoke(connecting, blocking = false))

    @Test fun `nothing to end when already off`() = assertFalse(endsOnRevoke(VpnState.Disconnected, blocking = false))
}
