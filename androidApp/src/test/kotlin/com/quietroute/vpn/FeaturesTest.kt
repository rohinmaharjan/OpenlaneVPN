package com.quietroute.vpn

import com.quietroute.vpn.model.AutoAction
import com.quietroute.vpn.model.AutoConnectRules
import com.quietroute.vpn.model.ConnectMode
import com.quietroute.vpn.model.ConnectionProfile
import com.quietroute.vpn.model.DnsFilter
import com.quietroute.vpn.model.NetworkKind
import com.quietroute.vpn.model.Protection
import com.quietroute.vpn.model.VpnProtocol
import com.quietroute.vpn.model.normalizeDomain
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeaturesTest {
    private fun query(name: String): ByteArray {
        val labels = name.split('.').flatMap { l -> listOf(l.length.toByte()) + l.toByteArray().toList() }
        return byteArrayOf(0x12, 0x34, 0x01, 0, 0, 1, 0, 0, 0, 0, 0, 0) + labels + byteArrayOf(0, 0, 1, 0, 1)
    }

    @Test fun `domains are cleaned up from what people paste`() {
        assertEquals("example.com", normalizeDomain(" https://www.Example.com/path?x=1 "))
        assertEquals("ads.example.co.uk", normalizeDomain("*.ads.example.co.uk:443"))
        for (bad in listOf("", "localhost", "1.2.3.4", "-bad.com", "exa mple.com", "a..com")) assertNull(normalizeDomain(bad), bad)
    }

    @Test fun `a blocked domain covers its subdomains only`() {
        val list = setOf("example.com")
        assertTrue(DnsFilter.isBlocked("example.com", list))
        assertTrue(DnsFilter.isBlocked("A.B.Example.com.", list))
        assertFalse(DnsFilter.isBlocked("notexample.com", list))
        assertFalse(DnsFilter.isBlocked("com", list))
    }

    @Test fun `blocked reply says no such domain and echoes the question`() {
        val q = query("ads.example.com")
        assertEquals("ads.example.com", DnsFilter.queriedName(q))
        val r = assertNotNull(DnsFilter.blockedReply(q + byteArrayOf(0, 0, 41, 16, 0, 0, 0, 0, 0, 0, 0)))
        assertEquals(q.size, r.size)
        assertEquals(0x12, r[0].toInt()); assertEquals(0x34, r[1].toInt())
        assertEquals(0x81, r[2].toInt() and 0xFF); assertEquals(0x83, r[3].toInt() and 0xFF)
        assertContentEquals(byteArrayOf(0, 1, 0, 0, 0, 0, 0, 0), r.copyOfRange(4, 12))
        assertContentEquals(q.copyOfRange(12, q.size), r.copyOfRange(12, r.size))
    }

    @Test fun `malformed messages are not answered`() {
        assertNull(DnsFilter.queriedName(ByteArray(5)))
        assertNull(DnsFilter.blockedReply(query("example.com").copyOf(20)))
        assertNull(DnsFilter.queriedName(query("example.com").also { it[2] = 0x80.toByte() }))
    }

    @Test fun `rules connect by network and respect trusted wifi`() {
        val rules = AutoConnectRules(onWifi = true, onMobile = false, trustedWifi = setOf("Home"))
        assertEquals(AutoAction.Connect, rules.decide(NetworkKind.Wifi, "Cafe", killSwitch = false))
        assertEquals(AutoAction.Connect, rules.decide(NetworkKind.Wifi, null, killSwitch = false))
        assertEquals(AutoAction.StayOff, rules.decide(NetworkKind.Wifi, "Home", killSwitch = false))
        assertEquals(AutoAction.Connect, rules.decide(NetworkKind.Wifi, "Home", killSwitch = true))
        assertEquals(AutoAction.Nothing, rules.decide(NetworkKind.Mobile, null, killSwitch = false))
    }

    @Test fun `profiles survive saving and bad lines are skipped`() {
        val p = ConnectionProfile("p1", "Travel", ConnectMode.Vpn, null, VpnProtocol.OpenVpnUdp, "auto", Protection.Family)
        assertEquals(p, ConnectionProfile.decode(p.encode()))
        assertNull(ConnectionProfile.decode("nonsense"))
        assertEquals("Ab", ConnectionProfile.cleanName(" A\tb\n"))
    }
}
