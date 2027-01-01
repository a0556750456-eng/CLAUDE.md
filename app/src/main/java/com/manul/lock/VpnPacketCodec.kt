package com.manul.lock

import java.net.InetAddress

internal data class VpnDnsPacket(
    val source: ByteArray,
    val destination: ByteArray,
    val sourcePort: Int,
    val destinationPort: Int,
    val dns: ByteArray,
)

internal object VpnPacketCodec {
    fun publicDnsResolvers(): List<InetAddress> = listOf(
        InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8)),
        InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)),
    )

    fun selectDnsResolvers(strict: Boolean, netFree: Boolean, physical: List<InetAddress>): List<InetAddress> {
        if (!strict && !netFree) return publicDnsResolvers()
        val localDns = byteArrayOf(10, 111, 222.toByte(), 1)
        return physical.filterNot {
            it.address.contentEquals(localDns) || it.isLoopbackAddress || it.isAnyLocalAddress || it.isMulticastAddress
        }.distinct()
    }

    fun readU16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)

    fun writeU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 8).toByte()
        bytes[offset + 1] = value.toByte()
    }

    /** True when a DNS response has the TC (truncated) bit set. */
    fun isTruncatedDnsResponse(response: ByteArray): Boolean =
        response.size >= 4 && readU16(response, 2) and 0x0200 != 0

    /** DNS-over-TCP framing: two-byte big-endian length, then the message. */
    fun dnsTcpFrame(query: ByteArray): ByteArray {
        require(query.size in 1..65535)
        val frame = ByteArray(query.size + 2)
        writeU16(frame, 0, query.size)
        query.copyInto(frame, 2)
        return frame
    }

    fun parseIpv4(packet: ByteArray, length: Int): VpnDnsPacket? {
        if (length < 28 || length > packet.size || (packet[0].toInt() and 0xf0) != 0x40 ||
            (packet[9].toInt() and 0xff) != 17
        ) return null
        val headerLength = (packet[0].toInt() and 0x0f) * 4
        if (headerLength < 20 || headerLength + 8 > length) return null
        val totalLength = readU16(packet, 2)
        if (totalLength < headerLength + 8 || totalLength > length || readU16(packet, 6) and 0x3fff != 0) return null
        val udpLength = readU16(packet, headerLength + 4)
        if (udpLength < 20 || headerLength + udpLength > totalLength || readU16(packet, headerLength + 2) != 53) return null
        return VpnDnsPacket(
            source = packet.copyOfRange(12, 16),
            destination = packet.copyOfRange(16, 20),
            sourcePort = readU16(packet, headerLength),
            destinationPort = readU16(packet, headerLength + 2),
            dns = packet.copyOfRange(headerLength + 8, headerLength + udpLength),
        )
    }

    fun ipv4Response(query: VpnDnsPacket, dns: ByteArray): ByteArray? {
        if (query.source.size != 4 || query.destination.size != 4 || dns.size > 65507) return null
        val packet = ByteArray(28 + dns.size)
        packet[0] = 0x45
        writeU16(packet, 2, packet.size)
        packet[8] = 64
        packet[9] = 17
        query.destination.copyInto(packet, 12)
        query.source.copyInto(packet, 16)
        writeU16(packet, 10, checksum(packet, 20))
        writeU16(packet, 20, query.destinationPort)
        writeU16(packet, 22, query.sourcePort)
        writeU16(packet, 24, 8 + dns.size)
        dns.copyInto(packet, 28)
        return packet
    }

    fun dnsResponse(query: ByteArray, questionEnd: Int, rcode: Int, ipv4: ByteArray? = null): ByteArray {
        require(questionEnd in 17..query.size && rcode in 0..15)
        require(ipv4 == null || (ipv4.size == 4 && rcode == 0))
        val response = query.copyOf(questionEnd + if (ipv4 == null) 0 else 16)
        val flags = readU16(query, 2)
        writeU16(response, 2, (flags and 0x7900) or 0x8080 or rcode)
        writeU16(response, 6, if (ipv4 == null) 0 else 1)
        writeU16(response, 8, 0)
        writeU16(response, 10, 0)
        if (ipv4 != null) {
            val answer = questionEnd
            writeU16(response, answer, 0xc00c)
            writeU16(response, answer + 2, 1)
            writeU16(response, answer + 4, 1)
            response[answer + 9] = 60
            writeU16(response, answer + 10, 4)
            ipv4.copyInto(response, answer + 12)
        }
        return response
    }

    fun safeSearchResponse(query: ByteArray, questionEnd: Int, qtype: Int, target: String): ByteArray? {
        val address = when (target) {
            "forcesafesearch.google.com" -> byteArrayOf(216.toByte(), 239.toByte(), 38, 120)
            "restrict.youtube.com" -> byteArrayOf(216.toByte(), 239.toByte(), 38, 119)
            "strict.bing.com" -> byteArrayOf(204.toByte(), 79, 197.toByte(), 220.toByte())
            else -> return null
        }
        val isIpv4Question = qtype == 1 && readU16(query, questionEnd - 2) == 1
        return dnsResponse(query, questionEnd, 0, address.takeIf { isIpv4Question })
    }

    fun checksum(bytes: ByteArray, length: Int): Int {
        var sum = 0L
        var index = 0
        while (index < length) {
            sum += (bytes[index].toInt() and 0xff) shl 8
            if (index + 1 < length) sum += bytes[index + 1].toInt() and 0xff
            index += 2
        }
        while (sum ushr 16 != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }
}
