package com.quietroute.vpn.vpn

import kotlin.test.Test
import kotlin.test.assertEquals

class DnsStatusTest {
    @Test fun `reads each status the service sends`() {
        DnsVpnService.Status.entries.forEach { assertEquals(it, DnsVpnService.Status.from(it.name)) }
    }

    @Test fun `a missing service counts as off`() {
        assertEquals(DnsVpnService.Status.Off, DnsVpnService.Status.from(null))
    }

    @Test fun `an unknown status counts as off`() {
        assertEquals(DnsVpnService.Status.Off, DnsVpnService.Status.from("Paused"))
    }
}
