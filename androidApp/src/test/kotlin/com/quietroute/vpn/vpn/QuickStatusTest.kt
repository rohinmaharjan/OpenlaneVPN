package com.quietroute.vpn.vpn

import com.quietroute.vpn.model.DnsChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.TimeSource

class QuickStatusTest {
    private val connected = VpnState.Connected(null, TimeSource.Monotonic.markNow(), null, DnsChoice.AUTO)
    private val off = QuickStatus(false, "Not protected")

    @Test fun `connected is believed only while the VPN exists`() {
        assertEquals(QuickStatus(true, "DNS only · ${DnsChoice.AUTO.name}"), quickStatus(connected, vpnUp = true))
        assertEquals(off, quickStatus(connected, vpnUp = false))
    }

    @Test fun `blocked without a VPN is not protected`() {
        assertEquals(QuickStatus(true, "Internet blocked"), quickStatus(VpnState.Blocked(null), vpnUp = true))
        assertEquals(off, quickStatus(VpnState.Blocked(null), vpnUp = false))
    }

    @Test fun `a VPN the app has not reported still shows as on`() {
        assertEquals(QuickStatus(true, "VPN on"), quickStatus(null, vpnUp = true))
        assertEquals(QuickStatus(true, "VPN on"), quickStatus(VpnState.Disconnected, vpnUp = true))
        assertEquals(off, quickStatus(null, vpnUp = false))
    }

    @Test fun `changes in progress are kept`() {
        assertEquals(QuickStatus(true, "Connecting…"), quickStatus(VpnState.Connecting(null, "x"), vpnUp = false))
        assertEquals(QuickStatus(false, "Turning off…"), quickStatus(VpnState.Disconnecting, vpnUp = true))
    }
}
