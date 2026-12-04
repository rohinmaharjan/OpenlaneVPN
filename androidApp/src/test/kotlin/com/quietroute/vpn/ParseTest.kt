package com.quietroute.vpn

import com.quietroute.vpn.data.parseVpnGateCsv
import com.quietroute.vpn.model.VpnProtocol
import com.quietroute.vpn.model.flagEmoji
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ParseTest {
    @OptIn(ExperimentalEncodingApi::class)
    private fun row(host: String, ip: String, cc: String, country: String, proto: String, score: Long = 100) =
        "$host,$ip,$score,12,52000000,$country,$cc,7,1000,10,10,2weeks,Op,,${Base64.encode("client\nproto $proto\nremote $ip 1443\n".encodeToByteArray())}"

    @Test
    fun parsesServersAndPorts() {
        val csv = listOf(
            "*vpn_servers",
            "#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64",
            row("a", "1.2.3.4", "KR", "Korea Republic of", "tcp", 200),
            row("b", "5.6.7.8", "JP", "Japan", "udp"),
            row("dup", "1.2.3.4", "KR", "Korea Republic of", "tcp", 50),
            "*",
        ).joinToString("\r\n")
        val list = parseVpnGateCsv(csv)
        assertEquals(2, list.size)
        val kr = list.first()
        assertEquals("South Korea", kr.country)
        assertEquals(1443, kr.tcpPort)
        assertEquals(setOf(VpnProtocol.OpenVpnTcp), kr.protocols)
        assertEquals(52.0, kr.speedMbps)
        assertNull(list[1].tcpPort, "UDP servers can't be probed over TCP")
    }

    @Test
    fun flags() {
        assertEquals("🇯🇵", flagEmoji("jp"))
        assertEquals("🌐", flagEmoji("??"))
    }
}

class DnsTest {
    @Test
    fun ipv4Check() {
        kotlin.test.assertTrue(com.quietroute.vpn.model.isIpv4("1.1.1.1"))
        kotlin.test.assertTrue(com.quietroute.vpn.model.isIpv4(" 94.140.14.14 "))
        kotlin.test.assertFalse(com.quietroute.vpn.model.isIpv4("256.1.1.1"))
        kotlin.test.assertFalse(com.quietroute.vpn.model.isIpv4("1.1.1"))
        kotlin.test.assertFalse(com.quietroute.vpn.model.isIpv4("dns.google"))
    }
}

class SpeedVerdictTest {
    private fun s(down: Double, ping: Int) = com.quietroute.vpn.speed.SpeedState(downMbps = down, pingMs = ping)

    @Test
    fun verdicts() {
        assertEquals(com.quietroute.vpn.speed.Verdict.Great, com.quietroute.vpn.speed.verdictFor(s(120.0, 20)))
        assertEquals(com.quietroute.vpn.speed.Verdict.Good, com.quietroute.vpn.speed.verdictFor(s(120.0, 120)))
        assertEquals(com.quietroute.vpn.speed.Verdict.Okay, com.quietroute.vpn.speed.verdictFor(s(6.0, 300)))
        assertEquals(com.quietroute.vpn.speed.Verdict.Slow, com.quietroute.vpn.speed.verdictFor(s(1.5, 40)))
        assertNull(com.quietroute.vpn.speed.verdictFor(com.quietroute.vpn.speed.SpeedState()))
    }

    @Test
    fun mbpsFormat() {
        assertEquals("4.5", com.quietroute.vpn.ui.formatMbps(4.54))
        assertEquals("87", com.quietroute.vpn.ui.formatMbps(87.9))
        assertEquals("—", com.quietroute.vpn.ui.formatMbps(null))
    }
}
