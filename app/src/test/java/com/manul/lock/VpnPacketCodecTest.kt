package com.manul.lock

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VpnPacketCodecTest {
    @Test
    fun upstreamResolversAreAlwaysPublicAndExcludeTunnelAddress() {
        assertEquals(
            listOf("8.8.8.8", "1.1.1.1"),
            VpnPacketCodec.publicDnsResolvers().map { it.hostAddress },
        )
    }

    @Test
    fun netFreeUsesPhysicalResolversButNeverTheVpnResolver() {
        val router = java.net.InetAddress.getByName("192.168.1.1")
        val tunnel = java.net.InetAddress.getByName("10.111.222.1")
        val physical = listOf(tunnel, router, router)
        assertEquals(VpnPacketCodec.publicDnsResolvers(), VpnPacketCodec.selectDnsResolvers(false, false, physical))
        assertEquals(listOf(router), VpnPacketCodec.selectDnsResolvers(true, false, physical))
        assertEquals(listOf(router), VpnPacketCodec.selectDnsResolvers(false, true, physical))
        assertEquals(emptyList<java.net.InetAddress>(), VpnPacketCodec.selectDnsResolvers(true, false, listOf(tunnel)))
    }

    private val dnsQuery = byteArrayOf(
        0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x01, 0x61, 0x03, 0x63,
        0x6f, 0x6d, 0x00, 0x00, 0x01, 0x00, 0x01,
    )

    @Test
    fun responseSwapsAddressesAndPortsAndHasValidChecksum() {
        val request = VpnDnsPacket(
            byteArrayOf(10, 111, 1, 2), byteArrayOf(10, 111, 1, 1),
            49000, 53, dnsQuery,
        )
        val dns = VpnPacketCodec.dnsResponse(dnsQuery, dnsQuery.size, 3)
        val response = requireNotNull(VpnPacketCodec.ipv4Response(request, dns))
        assertArrayEquals(request.destination, response.copyOfRange(12, 16))
        assertArrayEquals(request.source, response.copyOfRange(16, 20))
        assertEquals(53, VpnPacketCodec.readU16(response, 20))
        assertEquals(49000, VpnPacketCodec.readU16(response, 22))
        assertEquals(response.size, VpnPacketCodec.readU16(response, 2))
        assertEquals(dns.size + 8, VpnPacketCodec.readU16(response, 24))
        assertEquals(0, VpnPacketCodec.readU16(response, 26))
        assertEquals(0, VpnPacketCodec.checksum(response, 20))
        assertArrayEquals(dns, response.copyOfRange(28, response.size))
    }

    @Test
    fun truncatedResponseAndTcpFramingAreRecognized() {
        val response = VpnPacketCodec.dnsResponse(dnsQuery, dnsQuery.size, 0)
        org.junit.Assert.assertFalse(VpnPacketCodec.isTruncatedDnsResponse(response))
        val truncated = response.copyOf()
        VpnPacketCodec.writeU16(
            truncated, 2, VpnPacketCodec.readU16(truncated, 2) or 0x0200,
        )
        org.junit.Assert.assertTrue(VpnPacketCodec.isTruncatedDnsResponse(truncated))
        org.junit.Assert.assertFalse(VpnPacketCodec.isTruncatedDnsResponse(byteArrayOf(1, 2)))

        val frame = VpnPacketCodec.dnsTcpFrame(dnsQuery)
        assertEquals(dnsQuery.size, VpnPacketCodec.readU16(frame, 0))
        assertArrayEquals(dnsQuery, frame.copyOfRange(2, frame.size))
    }

    @Test
    fun nxdomainHasOriginalQuestionAndNoAnswers() {
        val response = VpnPacketCodec.dnsResponse(dnsQuery, dnsQuery.size, 3)
        assertEquals(0x1234, VpnPacketCodec.readU16(response, 0))
        assertEquals(0x8183, VpnPacketCodec.readU16(response, 2))
        assertEquals(1, VpnPacketCodec.readU16(response, 4))
        assertEquals(0, VpnPacketCodec.readU16(response, 6))
        assertEquals(0, VpnPacketCodec.readU16(response, 8))
        assertEquals(0, VpnPacketCodec.readU16(response, 10))
        assertArrayEquals(dnsQuery.copyOfRange(12, dnsQuery.size), response.copyOfRange(12, response.size))
    }

    @Test
    fun zeroAddressAnswerHasValidDnsRecord() {
        val response = VpnPacketCodec.dnsResponse(dnsQuery, dnsQuery.size, 0, byteArrayOf(0, 0, 0, 0))
        val answer = dnsQuery.size
        assertEquals(0x8180, VpnPacketCodec.readU16(response, 2))
        assertEquals(1, VpnPacketCodec.readU16(response, 6))
        assertEquals(0xc00c, VpnPacketCodec.readU16(response, answer))
        assertEquals(1, VpnPacketCodec.readU16(response, answer + 2))
        assertEquals(1, VpnPacketCodec.readU16(response, answer + 4))
        assertEquals(60, response[answer + 9].toInt())
        assertEquals(4, VpnPacketCodec.readU16(response, answer + 10))
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), response.copyOfRange(answer + 12, answer + 16))
    }

    @Test
    fun safeSearchUsesValidVipAndDoesNotReturnUnsafeAaaa() {
        val addresses = mapOf(
            "forcesafesearch.google.com" to byteArrayOf(216.toByte(), 239.toByte(), 38, 120),
            "restrict.youtube.com" to byteArrayOf(216.toByte(), 239.toByte(), 38, 119),
            "strict.bing.com" to byteArrayOf(204.toByte(), 79, 197.toByte(), 220.toByte()),
        )
        for ((target, address) in addresses) {
            val response = requireNotNull(VpnPacketCodec.safeSearchResponse(dnsQuery, dnsQuery.size, 1, target))
            assertEquals(1, VpnPacketCodec.readU16(response, 6))
            assertArrayEquals(address, response.copyOfRange(response.size - 4, response.size))
            assertArrayEquals(dnsQuery.copyOfRange(12, dnsQuery.size), response.copyOfRange(12, dnsQuery.size))
        }
        val ipv6Query = dnsQuery.copyOf()
        VpnPacketCodec.writeU16(ipv6Query, ipv6Query.size - 4, 28)
        val ipv6Response = requireNotNull(
            VpnPacketCodec.safeSearchResponse(ipv6Query, ipv6Query.size, 28, "forcesafesearch.google.com"),
        )
        assertEquals(0x8180, VpnPacketCodec.readU16(ipv6Response, 2))
        assertEquals(0, VpnPacketCodec.readU16(ipv6Response, 6))
        assertEquals(ipv6Query.size, ipv6Response.size)
        assertNull(VpnPacketCodec.safeSearchResponse(dnsQuery, dnsQuery.size, 1, "unknown.example"))
    }

    @Test
    fun parsesIpv4OptionsAndRejectsFragmentsAndTruncatedUdp() {
        val packet = ByteArray(32 + dnsQuery.size)
        packet[0] = 0x46
        packet[9] = 17
        VpnPacketCodec.writeU16(packet, 2, packet.size)
        byteArrayOf(10, 0, 0, 2).copyInto(packet, 12)
        byteArrayOf(10, 0, 0, 1).copyInto(packet, 16)
        VpnPacketCodec.writeU16(packet, 24, 12345)
        VpnPacketCodec.writeU16(packet, 26, 53)
        VpnPacketCodec.writeU16(packet, 28, dnsQuery.size + 8)
        dnsQuery.copyInto(packet, 32)
        val parsed = requireNotNull(VpnPacketCodec.parseIpv4(packet, packet.size))
        assertEquals(12345, parsed.sourcePort)
        assertArrayEquals(dnsQuery, parsed.dns)
        VpnPacketCodec.writeU16(packet, 6, 0x2000)
        assertNull(VpnPacketCodec.parseIpv4(packet, packet.size))
        VpnPacketCodec.writeU16(packet, 6, 0)
        VpnPacketCodec.writeU16(packet, 28, dnsQuery.size + 9)
        assertNull(VpnPacketCodec.parseIpv4(packet, packet.size))
    }
}
