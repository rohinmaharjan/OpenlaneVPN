package com.quietroute.vpn.vpn

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PacketsTest {
    private val dns = byteArrayOf(0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 3, 'f'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 0, 0, 1, 0, 1)

    private fun udpPacket(dstPort: Int, proto: Int = 17): ByteArray {
        val total = 28 + dns.size
        val p = ByteArray(total)
        p[0] = 0x45; p[2] = (total shr 8).toByte(); p[3] = total.toByte(); p[8] = 64; p[9] = proto.toByte()
        byteArrayOf(10, 111, 222.toByte(), 1).copyInto(p, 12)
        byteArrayOf(10, 111, 222.toByte(), 2).copyInto(p, 16)
        p[20] = (40000 shr 8).toByte(); p[21] = 40000.toByte()
        p[22] = (dstPort shr 8).toByte(); p[23] = dstPort.toByte()
        p[24] = ((8 + dns.size) shr 8).toByte(); p[25] = (8 + dns.size).toByte()
        dns.copyInto(p, 28)
        return p
    }

    @Test fun readsDnsQueryAndBuildsReply() {
        val pkt = udpPacket(53)
        val q = assertNotNull(Packets.parseDnsQuery(pkt, pkt.size))
        assertContentEquals(dns, q.payload)
        assertEquals(40000, q.srcPort)

        val answer = dns.copyOf().also { it[2] = 0x81.toByte() }
        val reply = Packets.buildReply(q, answer)
        assertEquals(28 + answer.size, reply.size)
        // Addresses and ports swapped, so the reply goes back to the app.
        assertContentEquals(byteArrayOf(10, 111, 222.toByte(), 2), reply.copyOfRange(12, 16))
        assertContentEquals(byteArrayOf(10, 111, 222.toByte(), 1), reply.copyOfRange(16, 20))
        assertEquals(53, ((reply[20].toInt() and 0xFF) shl 8) or (reply[21].toInt() and 0xFF))
        assertEquals(40000, ((reply[22].toInt() and 0xFF) shl 8) or (reply[23].toInt() and 0xFF))
        // A valid IPv4 header checksums to zero.
        assertEquals(0, Packets.checksum(reply, 0, 20))
        assertContentEquals(answer, reply.copyOfRange(28, reply.size))
    }

    @Test fun ignoresOtherTraffic() {
        val other = udpPacket(443)
        assertNull(Packets.parseDnsQuery(other, other.size))
        val tcp = udpPacket(53, proto = 6)
        assertNull(Packets.parseDnsQuery(tcp, tcp.size))
    }
}
