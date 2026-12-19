package com.manul.lock

/**
 * Self-contained IPv4/IPv6 + TCP/UDP packet codec for the Manul VPN engine.
 *
 * Everything lives inside [TrafficPacketCodec] so the file adds exactly one
 * top-level declaration (internal) and cannot collide with other classes in
 * the package. No external dependencies: only the Kotlin standard library.
 *
 * Conventions:
 * - Parsing never throws on malformed network data; structural problems
 *   return null. A bad checksum does not reject the packet, it is reported
 *   through the `checksumValid` fields so the caller decides what to do.
 * - Parsed results keep a reference to the caller's buffer (no copy) and
 *   expose absolute offsets into it. The caller must not mutate the buffer
 *   while using a parsed result. Use `payloadBytes()` / `transportBytes()`
 *   for an owned copy.
 * - Building validates its arguments and throws [IllegalArgumentException]
 *   on programmer error (bad port, mismatched IP versions, oversized payload).
 * - TCP sequence/acknowledgement numbers are unsigned 32-bit values carried
 *   in a [Long] (range 0..0xFFFFFFFF).
 */
internal object TrafficPacketCodec {

    const val PROTOCOL_TCP: Int = 6
    const val PROTOCOL_UDP: Int = 17
    const val PROTOCOL_IPV6_HOP_BY_HOP: Int = 0
    const val PROTOCOL_IPV6_ROUTING: Int = 43
    const val PROTOCOL_IPV6_FRAGMENT: Int = 44
    const val PROTOCOL_IPV6_ESP: Int = 50
    const val PROTOCOL_IPV6_AH: Int = 51
    const val PROTOCOL_IPV6_NO_NEXT_HEADER: Int = 59
    const val PROTOCOL_IPV6_DESTINATION_OPTIONS: Int = 60
    const val PROTOCOL_IPV6_MOBILITY: Int = 135

    const val MAX_IP_PACKET_LENGTH: Int = 65_535
    const val DEFAULT_TTL_OR_HOP_LIMIT: Int = 64
    const val DEFAULT_TCP_WINDOW_SIZE: Int = 65_535

    private const val UINT32_MAX: Long = 0xFFFF_FFFFL
    private const val MAX_TLS_RECORD_LENGTH: Int = 18_432
    private const val MAX_TLS_HANDSHAKE_LENGTH: Int = 262_144
    private const val MAX_HTTP_HEADER_LENGTH: Int = 65_536
    private const val MAX_HTTP_REQUEST_LINE_LENGTH: Int = 8_192

    // ------------------------------------------------------------------
    // Addresses
    // ------------------------------------------------------------------

    enum class IpVersion { V4, V6 }

    sealed interface IpAddress {
        val version: IpVersion
        val byteLength: Int

        /** Defensive copy of the raw address bytes (4 for IPv4, 16 for IPv6). */
        val bytes: ByteArray

        fun copyBytesInto(destination: ByteArray, destinationOffset: Int = 0)

        companion object {
            /** Parses a dotted-quad IPv4 or a textual IPv6 address, or null. */
            fun parseOrNull(text: String): IpAddress? =
                if (text.contains(':')) Ipv6Address.parseOrNull(text)
                else Ipv4Address.parseOrNull(text)
        }
    }

    class Ipv4Address(addressBytes: ByteArray) : IpAddress {
        private val stored: ByteArray = addressBytes.copyOf()

        init {
            require(stored.size == 4) { "IPv4 address must be 4 bytes, was ${stored.size}" }
        }

        override val version: IpVersion get() = IpVersion.V4
        override val byteLength: Int get() = 4
        override val bytes: ByteArray get() = stored.copyOf()

        override fun copyBytesInto(destination: ByteArray, destinationOffset: Int) {
            stored.copyInto(destination, destinationOffset)
        }

        override fun equals(other: Any?): Boolean =
            other is Ipv4Address && stored.contentEquals(other.stored)

        override fun hashCode(): Int = stored.contentHashCode()

        override fun toString(): String =
            "${stored[0].toInt() and 0xFF}.${stored[1].toInt() and 0xFF}." +
                "${stored[2].toInt() and 0xFF}.${stored[3].toInt() and 0xFF}"

        companion object {
            fun parseOrNull(text: String): Ipv4Address? {
                val parts = text.split('.')
                if (parts.size != 4) return null
                val out = ByteArray(4)
                for (i in 0 until 4) {
                    val part = parts[i]
                    if (part.isEmpty() || part.length > 3) return null
                    if (part.length > 1 && part[0] == '0') return null
                    var value = 0
                    for (c in part) {
                        if (c !in '0'..'9') return null
                        value = value * 10 + (c - '0')
                    }
                    if (value > 255) return null
                    out[i] = value.toByte()
                }
                return Ipv4Address(out)
            }
        }
    }

    class Ipv6Address(addressBytes: ByteArray) : IpAddress {
        private val stored: ByteArray = addressBytes.copyOf()

        init {
            require(stored.size == 16) { "IPv6 address must be 16 bytes, was ${stored.size}" }
        }

        override val version: IpVersion get() = IpVersion.V6
        override val byteLength: Int get() = 16
        override val bytes: ByteArray get() = stored.copyOf()

        /** True for ::1. */
        val isLoopback: Boolean
            get() = stored.copyOfRange(0, 15).all { it == 0.toByte() } && stored[15] == 1.toByte()

        /** True for the unspecified address ::. */
        val isUnspecified: Boolean get() = stored.all { it == 0.toByte() }

        override fun copyBytesInto(destination: ByteArray, destinationOffset: Int) {
            stored.copyInto(destination, destinationOffset)
        }

        override fun equals(other: Any?): Boolean =
            other is Ipv6Address && stored.contentEquals(other.stored)

        override fun hashCode(): Int = stored.contentHashCode()

        /** RFC 5952 style text: lowercase, longest zero run (>= 2 groups) compressed. */
        override fun toString(): String {
            val groups = IntArray(8) { i ->
                ((stored[i * 2].toInt() and 0xFF) shl 8) or (stored[i * 2 + 1].toInt() and 0xFF)
            }
            var bestStart = -1
            var bestLength = 0
            var i = 0
            while (i < 8) {
                if (groups[i] == 0) {
                    var j = i
                    while (j < 8 && groups[j] == 0) j++
                    if (j - i > bestLength) {
                        bestStart = i
                        bestLength = j - i
                    }
                    i = j
                } else {
                    i++
                }
            }
            if (bestLength < 2) bestStart = -1

            val sb = StringBuilder()
            i = 0
            while (i < 8) {
                if (i == bestStart) {
                    sb.append("::")
                    i += bestLength
                    continue
                }
                if (sb.isNotEmpty() && sb[sb.length - 1] != ':') sb.append(':')
                sb.append(groups[i].toString(16))
                i++
            }
            if (sb.isEmpty()) return "::"
            return sb.toString()
        }

        companion object {
            /**
             * Parses textual IPv6 including "::" compression and an embedded
             * trailing IPv4 part (e.g. ::ffff:192.0.2.1). Zone ids are rejected.
             */
            fun parseOrNull(text: String): Ipv6Address? {
                if (text.isEmpty() || text.contains('%')) return null
                val compressionIndex = text.indexOf("::")
                val groups: List<Int>
                if (compressionIndex >= 0) {
                    if (text.indexOf("::", compressionIndex + 1) >= 0) return null
                    val left = parseSide(text.substring(0, compressionIndex), allowIpv4AtEnd = false)
                        ?: return null
                    val right = parseSide(text.substring(compressionIndex + 2), allowIpv4AtEnd = true)
                        ?: return null
                    if (left.size + right.size > 7) return null
                    val zeros = 8 - left.size - right.size
                    groups = left + List(zeros) { 0 } + right
                } else {
                    if (text.startsWith(':') || text.endsWith(':')) return null
                    groups = parseSide(text, allowIpv4AtEnd = true) ?: return null
                    if (groups.size != 8) return null
                }
                val out = ByteArray(16)
                for (i in 0 until 8) {
                    out[i * 2] = (groups[i] ushr 8).toByte()
                    out[i * 2 + 1] = groups[i].toByte()
                }
                return Ipv6Address(out)
            }

            private fun parseSide(side: String, allowIpv4AtEnd: Boolean): List<Int>? {
                if (side.isEmpty()) return emptyList()
                val tokens = side.split(':')
                val groups = ArrayList<Int>(tokens.size + 1)
                for (index in tokens.indices) {
                    val token = tokens[index]
                    if (token.isEmpty()) return null
                    if (token.contains('.')) {
                        if (!allowIpv4AtEnd || index != tokens.lastIndex) return null
                        val v4 = Ipv4Address.parseOrNull(token) ?: return null
                        val b = v4.bytes
                        groups.add(((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF))
                        groups.add(((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF))
                    } else {
                        if (token.length > 4) return null
                        var value = 0
                        for (c in token) {
                            val digit = when (c) {
                                in '0'..'9' -> c - '0'
                                in 'a'..'f' -> c - 'a' + 10
                                in 'A'..'F' -> c - 'A' + 10
                                else -> return null
                            }
                            value = (value shl 4) or digit
                        }
                        groups.add(value)
                    }
                }
                return groups
            }
        }
    }

    // ------------------------------------------------------------------
    // TCP flags and options
    // ------------------------------------------------------------------

    data class TcpFlags(
        val ns: Boolean = false,
        val cwr: Boolean = false,
        val ece: Boolean = false,
        val urg: Boolean = false,
        val ack: Boolean = false,
        val psh: Boolean = false,
        val rst: Boolean = false,
        val syn: Boolean = false,
        val fin: Boolean = false,
    ) {
        /** The 9 flag bits as they appear in the TCP header (NS is bit 8). */
        val bits: Int
            get() = (if (ns) 0x100 else 0) or (if (cwr) 0x080 else 0) or
                (if (ece) 0x040 else 0) or (if (urg) 0x020 else 0) or
                (if (ack) 0x010 else 0) or (if (psh) 0x008 else 0) or
                (if (rst) 0x004 else 0) or (if (syn) 0x002 else 0) or
                (if (fin) 0x001 else 0)

        infix fun or(other: TcpFlags): TcpFlags = fromBits(bits or other.bits)

        companion object {
            val NONE: TcpFlags = TcpFlags()
            val SYN: TcpFlags = TcpFlags(syn = true)
            val ACK: TcpFlags = TcpFlags(ack = true)
            val RST: TcpFlags = TcpFlags(rst = true)
            val FIN: TcpFlags = TcpFlags(fin = true)
            val SYN_ACK: TcpFlags = TcpFlags(syn = true, ack = true)
            val FIN_ACK: TcpFlags = TcpFlags(fin = true, ack = true)
            val PSH_ACK: TcpFlags = TcpFlags(psh = true, ack = true)
            val RST_ACK: TcpFlags = TcpFlags(rst = true, ack = true)

            fun fromBits(bits: Int): TcpFlags = TcpFlags(
                ns = bits and 0x100 != 0,
                cwr = bits and 0x080 != 0,
                ece = bits and 0x040 != 0,
                urg = bits and 0x020 != 0,
                ack = bits and 0x010 != 0,
                psh = bits and 0x008 != 0,
                rst = bits and 0x004 != 0,
                syn = bits and 0x002 != 0,
                fin = bits and 0x001 != 0,
            )
        }
    }

    class TcpOption(val kind: Int, data: ByteArray) {
        private val storedData: ByteArray = data.copyOf()

        /** Option value bytes, excluding kind and length bytes. Defensive copy. */
        val data: ByteArray get() = storedData.copyOf()

        init {
            require(kind in 0..255) { "TCP option kind must be 0..255, was $kind" }
            require(storedData.size <= 253) { "TCP option data too long: ${storedData.size}" }
            require(kind > 1 || storedData.isEmpty()) { "EOL/NOP options carry no data" }
        }

        override fun equals(other: Any?): Boolean =
            other is TcpOption && kind == other.kind && storedData.contentEquals(other.storedData)

        override fun hashCode(): Int = 31 * kind + storedData.contentHashCode()

        override fun toString(): String = "TcpOption(kind=$kind, dataLength=${storedData.size})"

        companion object {
            const val KIND_END_OF_LIST: Int = 0
            const val KIND_NO_OPERATION: Int = 1
            const val KIND_MSS: Int = 2
            const val KIND_WINDOW_SCALE: Int = 3
            const val KIND_SACK_PERMITTED: Int = 4
            const val KIND_SACK: Int = 5
            const val KIND_TIMESTAMP: Int = 8

            fun endOfList(): TcpOption = TcpOption(KIND_END_OF_LIST, ByteArray(0))
            fun noOperation(): TcpOption = TcpOption(KIND_NO_OPERATION, ByteArray(0))

            fun mss(value: Int): TcpOption {
                require(value in 1..65_535) { "MSS must be 1..65535, was $value" }
                return TcpOption(KIND_MSS, byteArrayOf((value ushr 8).toByte(), value.toByte()))
            }

            fun windowScale(shiftCount: Int): TcpOption {
                require(shiftCount in 0..14) { "Window scale must be 0..14, was $shiftCount" }
                return TcpOption(KIND_WINDOW_SCALE, byteArrayOf(shiftCount.toByte()))
            }

            fun sackPermitted(): TcpOption = TcpOption(KIND_SACK_PERMITTED, ByteArray(0))

            fun timestamp(timestampValue: Long, echoReply: Long): TcpOption {
                require(
                    timestampValue in 0..0xFFFF_FFFFL && echoReply in 0..0xFFFF_FFFFL,
                ) {
                    "TCP timestamp values must be unsigned 32-bit"
                }
                val data = ByteArray(8)
                for (i in 0 until 4) {
                    data[i] = (timestampValue ushr (24 - i * 8)).toByte()
                    data[4 + i] = (echoReply ushr (24 - i * 8)).toByte()
                }
                return TcpOption(KIND_TIMESTAMP, data)
            }
        }
    }

    // ------------------------------------------------------------------
    // Parsed packet model
    // ------------------------------------------------------------------

    enum class TransportProtocol { TCP, UDP, OTHER }

    /** One IPv6 extension header that was walked during parsing. */
    data class Ipv6ExtensionHeader(
        val type: Int,
        /** Offset of this header relative to the start of the IP packet. */
        val offset: Int,
        val length: Int,
        /** Next-header value inside it, or null for ESP (payload is opaque). */
        val nextHeader: Int?,
    )

    class ParsedIpPacket internal constructor(
        /** The caller's buffer; offsets below are absolute indexes into it. */
        val buffer: ByteArray,
        val packetOffset: Int,
        val version: IpVersion,
        val source: IpAddress,
        val destination: IpAddress,
        /** Final upper-layer protocol number (after IPv6 extension headers). */
        val protocol: Int,
        val transportProtocol: TransportProtocol,
        /**
         * IP header length including IPv4 options / IPv6 extension headers.
         * For ESP it is the offset where the opaque ESP payload starts.
         */
        val headerLength: Int,
        /** Fixed part only: 20..60 for IPv4 (with options), 40 for IPv6. */
        val baseHeaderLength: Int,
        /** Declared total packet length; trailing buffer bytes are ignored. */
        val totalLength: Int,
        val transportOffset: Int,
        val transportLength: Int,
        val ttlOrHopLimit: Int,
        /** IPv4 TOS byte / IPv6 traffic class. */
        val trafficClass: Int,
        /** IPv6 flow label, 0 for IPv4. */
        val flowLabel: Int,
        /** IPv4 identification, or IPv6 fragment identification when present. */
        val identification: Long?,
        /** IPv4 DF flag, null for IPv6. */
        val dontFragment: Boolean?,
        val moreFragments: Boolean,
        val fragmentOffsetBytes: Int,
        /** IPv4 header checksum result, null for IPv6 (no header checksum). */
        val ipv4HeaderChecksumValid: Boolean?,
        val extensionHeaders: List<Ipv6ExtensionHeader>,
    ) {
        val isFragmented: Boolean get() = moreFragments || fragmentOffsetBytes > 0
        val isFirstFragment: Boolean get() = fragmentOffsetBytes == 0

        /** Owned copy of the upper-layer bytes (transport header + payload). */
        fun transportBytes(): ByteArray =
            buffer.copyOfRange(transportOffset, transportOffset + transportLength)

        override fun toString(): String =
            "ParsedIpPacket($version $source -> $destination proto=$protocol " +
                "totalLength=$totalLength headerLength=$headerLength)"
    }

    class ParsedTcpSegment internal constructor(
        val buffer: ByteArray,
        /** Absolute offset of the TCP header inside [buffer]. */
        val segmentOffset: Int,
        val segmentLength: Int,
        val sourcePort: Int,
        val destinationPort: Int,
        val sequenceNumber: Long,
        val acknowledgementNumber: Long,
        val headerLength: Int,
        val flags: TcpFlags,
        val windowSize: Int,
        val checksum: Int,
        val urgentPointer: Int,
        val options: List<TcpOption>,
        /** MSS option value when present and well formed, else null. */
        val mss: Int?,
        /** Window-scale shift when present and well formed, else null. */
        val windowScale: Int?,
        val payloadOffset: Int,
        val payloadLength: Int,
        /** Null when the IP addresses needed for the pseudo-header are unknown. */
        val checksumValid: Boolean?,
    ) {
        val hasPayload: Boolean get() = payloadLength > 0

        /** Sequence number just past this segment (payload + SYN/FIN each consume one). */
        val nextSequenceNumber: Long
            get() = (sequenceNumber + payloadLength +
                (if (flags.syn) 1 else 0) + (if (flags.fin) 1 else 0)) and 0xFFFF_FFFFL

        fun payloadBytes(): ByteArray =
            buffer.copyOfRange(payloadOffset, payloadOffset + payloadLength)

        override fun toString(): String =
            "ParsedTcpSegment($sourcePort -> $destinationPort seq=$sequenceNumber " +
                "ack=$acknowledgementNumber flags=${flags.bits.toString(16)} " +
                "payloadLength=$payloadLength mss=$mss)"
    }

    class ParsedUdpDatagram internal constructor(
        val buffer: ByteArray,
        val datagramOffset: Int,
        /** Declared UDP length (header + payload); may be shorter than the IP payload. */
        val datagramLength: Int,
        val sourcePort: Int,
        val destinationPort: Int,
        val checksum: Int,
        val payloadOffset: Int,
        val payloadLength: Int,
        /**
         * Null when the checksum field is 0 over IPv4 (not computed) or the IP
         * addresses are unknown. A zero checksum over IPv6 reports false.
         */
        val checksumValid: Boolean?,
    ) {
        val hasPayload: Boolean get() = payloadLength > 0

        fun payloadBytes(): ByteArray =
            buffer.copyOfRange(payloadOffset, payloadOffset + payloadLength)

        override fun toString(): String =
            "ParsedUdpDatagram($sourcePort -> $destinationPort payloadLength=$payloadLength)"
    }

    /**
     * IP packet plus its parsed transport header when applicable.
     * [tcp]/[udp] are null for other protocols, non-first fragments, ESP, or a
     * transport header too malformed/truncated to parse (inspect [ip] then).
     */
    class ParsedPacket internal constructor(
        val ip: ParsedIpPacket,
        val tcp: ParsedTcpSegment?,
        val udp: ParsedUdpDatagram?,
    ) {
        val buffer: ByteArray get() = ip.buffer

        /** Absolute payload offset: after the TCP/UDP header, else the IP payload. */
        val payloadOffset: Int
            get() = tcp?.payloadOffset ?: udp?.payloadOffset ?: ip.transportOffset

        val payloadLength: Int
            get() = tcp?.payloadLength ?: udp?.payloadLength ?: ip.transportLength

        fun payloadBytes(): ByteArray =
            buffer.copyOfRange(payloadOffset, payloadOffset + payloadLength)

        override fun toString(): String =
            "ParsedPacket($ip tcp=$tcp udp=$udp)"
    }

    // ------------------------------------------------------------------
    // Parsing
    // ------------------------------------------------------------------

    /**
     * Parses an IPv4 or IPv6 header (including basic IPv6 extension headers:
     * Hop-by-Hop, Routing, Fragment, Destination Options, Mobility, AH; ESP
     * and No-Next-Header terminate the walk). Returns null on any structural
     * problem. Extra bytes past the declared total length are ignored, which
     * tolerates TUN padding. A wrong IPv4 header checksum is reported, not
     * rejected.
     */
    fun parseIpPacket(
        packet: ByteArray,
        offset: Int = 0,
        length: Int = packet.size - offset,
    ): ParsedIpPacket? {
        if (!isValidRange(packet, offset, length) || length < 1) return null
        return when (packet[offset].toInt() ushr 4 and 0x0F) {
            4 -> parseIpv4Packet(packet, offset, length)
            6 -> parseIpv6Packet(packet, offset, length)
            else -> null
        }
    }

    /**
     * Parses a full packet: IP header plus TCP/UDP header when the protocol
     * matches and this is a first (or unfragmented) fragment. Returns null
     * only when the IP header itself is structurally invalid.
     */
    fun parsePacket(
        packet: ByteArray,
        offset: Int = 0,
        length: Int = packet.size - offset,
        verifyChecksums: Boolean = true,
    ): ParsedPacket? {
        val ip = parseIpPacket(packet, offset, length) ?: return null
        var tcp: ParsedTcpSegment? = null
        var udp: ParsedUdpDatagram? = null
        if (ip.isFirstFragment) {
            when (ip.transportProtocol) {
                TransportProtocol.TCP -> tcp = parseTcpSegment(
                    packet, ip.transportOffset, ip.transportLength,
                    ip.source.takeIf { verifyChecksums },
                    ip.destination.takeIf { verifyChecksums },
                )
                TransportProtocol.UDP -> udp = parseUdpDatagram(
                    packet, ip.transportOffset, ip.transportLength,
                    ip.source.takeIf { verifyChecksums },
                    ip.destination.takeIf { verifyChecksums },
                )
                TransportProtocol.OTHER -> Unit
            }
        }
        return ParsedPacket(ip, tcp, udp)
    }

    private fun parseIpv4Packet(packet: ByteArray, offset: Int, length: Int): ParsedIpPacket? {
        if (length < 20) return null
        val ihl = packet[offset].toInt() and 0x0F
        if (ihl < 5) return null
        val headerLength = ihl * 4
        if (headerLength > length) return null
        val totalLength = readU16(packet, offset + 2)
        if (totalLength < headerLength || totalLength > length) return null

        val flagsAndFragment = readU16(packet, offset + 6)
        val protocol = packet[offset + 9].toInt() and 0xFF
        return ParsedIpPacket(
            buffer = packet,
            packetOffset = offset,
            version = IpVersion.V4,
            source = Ipv4Address(packet.copyOfRange(offset + 12, offset + 16)),
            destination = Ipv4Address(packet.copyOfRange(offset + 16, offset + 20)),
            protocol = protocol,
            transportProtocol = transportProtocolOf(protocol),
            headerLength = headerLength,
            baseHeaderLength = headerLength,
            totalLength = totalLength,
            transportOffset = offset + headerLength,
            transportLength = totalLength - headerLength,
            ttlOrHopLimit = packet[offset + 8].toInt() and 0xFF,
            trafficClass = packet[offset + 1].toInt() and 0xFF,
            flowLabel = 0,
            identification = readU16(packet, offset + 4).toLong(),
            dontFragment = flagsAndFragment and 0x4000 != 0,
            moreFragments = flagsAndFragment and 0x2000 != 0,
            fragmentOffsetBytes = (flagsAndFragment and 0x1FFF) * 8,
            ipv4HeaderChecksumValid =
                internetChecksum(packet, offset, headerLength) == 0,
            extensionHeaders = emptyList(),
        )
    }

    private fun parseIpv6Packet(packet: ByteArray, offset: Int, length: Int): ParsedIpPacket? {
        if (length < 40) return null
        val payloadLength = readU16(packet, offset + 4)
        val totalLength = 40 + payloadLength
        if (totalLength > length) return null

        val trafficClass = ((packet[offset].toInt() and 0x0F) shl 4) or
            ((packet[offset + 1].toInt() and 0xFF) ushr 4)
        val flowLabel = ((packet[offset + 1].toInt() and 0x0F) shl 16) or
            readU16(packet, offset + 2)
        var nextHeader = packet[offset + 6].toInt() and 0xFF
        val hopLimit = packet[offset + 7].toInt() and 0xFF
        val source = Ipv6Address(packet.copyOfRange(offset + 8, offset + 24))
        val destination = Ipv6Address(packet.copyOfRange(offset + 24, offset + 40))

        val extensionHeaders = ArrayList<Ipv6ExtensionHeader>()
        var cursor = 40 // relative to packet start
        var protocol = nextHeader
        var transportStart = cursor
        var moreFragments = false
        var fragmentOffsetBytes = 0
        var identification: Long? = null
        var walking = true

        while (walking) {
            when (nextHeader) {
                PROTOCOL_IPV6_HOP_BY_HOP,
                PROTOCOL_IPV6_ROUTING,
                PROTOCOL_IPV6_DESTINATION_OPTIONS,
                PROTOCOL_IPV6_MOBILITY,
                -> {
                    if (totalLength - cursor < 2) return null
                    val extLength = ((packet[offset + cursor + 1].toInt() and 0xFF) + 1) * 8
                    if (extLength > totalLength - cursor) return null
                    val following = packet[offset + cursor].toInt() and 0xFF
                    extensionHeaders.add(
                        Ipv6ExtensionHeader(nextHeader, cursor, extLength, following),
                    )
                    cursor += extLength
                    nextHeader = following
                }

                PROTOCOL_IPV6_AH -> {
                    if (totalLength - cursor < 2) return null
                    val extLength = ((packet[offset + cursor + 1].toInt() and 0xFF) + 2) * 4
                    if (extLength > totalLength - cursor) return null
                    val following = packet[offset + cursor].toInt() and 0xFF
                    extensionHeaders.add(
                        Ipv6ExtensionHeader(nextHeader, cursor, extLength, following),
                    )
                    cursor += extLength
                    nextHeader = following
                }

                PROTOCOL_IPV6_FRAGMENT -> {
                    if (totalLength - cursor < 8) return null
                    val following = packet[offset + cursor].toInt() and 0xFF
                    val fragmentField = readU16(packet, offset + cursor + 2)
                    fragmentOffsetBytes = (fragmentField ushr 3) * 8
                    moreFragments = fragmentField and 0x0001 != 0
                    identification = readU32(packet, offset + cursor + 4)
                    extensionHeaders.add(
                        Ipv6ExtensionHeader(nextHeader, cursor, 8, following),
                    )
                    cursor += 8
                    nextHeader = following
                    if (fragmentOffsetBytes > 0) {
                        // Everything after this is fragment payload, not headers.
                        protocol = nextHeader
                        transportStart = cursor
                        walking = false
                    }
                }

                PROTOCOL_IPV6_ESP -> {
                    // Encrypted/opaque: the transport header is not visible.
                    extensionHeaders.add(
                        Ipv6ExtensionHeader(nextHeader, cursor, totalLength - cursor, null),
                    )
                    protocol = nextHeader
                    transportStart = cursor
                    walking = false
                }

                PROTOCOL_IPV6_NO_NEXT_HEADER -> {
                    protocol = nextHeader
                    transportStart = cursor
                    walking = false
                }

                else -> {
                    protocol = nextHeader
                    transportStart = cursor
                    walking = false
                }
            }
        }

        return ParsedIpPacket(
            buffer = packet,
            packetOffset = offset,
            version = IpVersion.V6,
            source = source,
            destination = destination,
            protocol = protocol,
            transportProtocol = transportProtocolOf(protocol),
            headerLength = transportStart,
            baseHeaderLength = 40,
            totalLength = totalLength,
            transportOffset = offset + transportStart,
            transportLength = totalLength - transportStart,
            ttlOrHopLimit = hopLimit,
            trafficClass = trafficClass,
            flowLabel = flowLabel,
            identification = identification,
            dontFragment = null,
            moreFragments = moreFragments,
            fragmentOffsetBytes = fragmentOffsetBytes,
            ipv4HeaderChecksumValid = null,
            extensionHeaders = extensionHeaders,
        )
    }

    /**
     * Parses a TCP segment. When both IP addresses are supplied (same version)
     * the checksum is verified against the pseudo-header; otherwise
     * [ParsedTcpSegment.checksumValid] is null. Returns null when the segment
     * is truncated or its option area is structurally invalid.
     */
    fun parseTcpSegment(
        segment: ByteArray,
        offset: Int = 0,
        length: Int = segment.size - offset,
        sourceAddress: IpAddress? = null,
        destinationAddress: IpAddress? = null,
    ): ParsedTcpSegment? {
        if (!isValidRange(segment, offset, length) || length < 20) return null
        val dataOffsetWords = segment[offset + 12].toInt() ushr 4 and 0x0F
        if (dataOffsetWords < 5) return null
        val headerLength = dataOffsetWords * 4
        if (headerLength > length) return null

        val flagsBits = ((segment[offset + 12].toInt() and 0x01) shl 8) or
            (segment[offset + 13].toInt() and 0xFF)

        // MSS/window-scale only matter on SYN. On every other segment
        // (the vast majority) validate the option area's structure
        // without allocating a list or copying option bytes per packet.
        val isSyn = flagsBits and TcpFlags.SYN.bits != 0
        val options: List<TcpOption> = if (isSyn) ArrayList() else emptyList()
        var mss: Int? = null
        var windowScale: Int? = null
        var cursor = offset + 20
        val optionsEnd = offset + headerLength
        while (cursor < optionsEnd) {
            val kind = segment[cursor].toInt() and 0xFF
            when (kind) {
                TcpOption.KIND_END_OF_LIST -> {
                    if (isSyn) (options as ArrayList).add(TcpOption.endOfList())
                    cursor = optionsEnd
                }
                TcpOption.KIND_NO_OPERATION -> {
                    if (isSyn) (options as ArrayList).add(TcpOption.noOperation())
                    cursor += 1
                }
                else -> {
                    if (cursor + 2 > optionsEnd) return null
                    val optionLength = segment[cursor + 1].toInt() and 0xFF
                    if (optionLength < 2 || cursor + optionLength > optionsEnd) return null
                    if (isSyn) {
                        val data = segment.copyOfRange(cursor + 2, cursor + optionLength)
                        (options as ArrayList).add(TcpOption(kind, data))
                        when {
                            kind == TcpOption.KIND_MSS && data.size == 2 && mss == null ->
                                mss = readU16(data, 0)
                            kind == TcpOption.KIND_WINDOW_SCALE && data.size == 1 &&
                                windowScale == null ->
                                windowScale = data[0].toInt() and 0xFF
                        }
                    }
                    cursor += optionLength
                }
            }
        }

        val checksumValid = if (
            sourceAddress != null && destinationAddress != null &&
            sourceAddress.version == destinationAddress.version
        ) {
            verifyTransportChecksum(
                sourceAddress, destinationAddress, PROTOCOL_TCP, segment, offset, length,
            )
        } else {
            null
        }

        return ParsedTcpSegment(
            buffer = segment,
            segmentOffset = offset,
            segmentLength = length,
            sourcePort = readU16(segment, offset),
            destinationPort = readU16(segment, offset + 2),
            sequenceNumber = readU32(segment, offset + 4),
            acknowledgementNumber = readU32(segment, offset + 8),
            headerLength = headerLength,
            flags = TcpFlags.fromBits(flagsBits),
            windowSize = readU16(segment, offset + 14),
            checksum = readU16(segment, offset + 16),
            urgentPointer = readU16(segment, offset + 18),
            options = options,
            mss = mss,
            windowScale = windowScale,
            payloadOffset = offset + headerLength,
            payloadLength = length - headerLength,
            checksumValid = checksumValid,
        )
    }

    /**
     * Parses a UDP datagram. The declared UDP length governs the payload;
     * extra trailing bytes are ignored. Checksum rules follow
     * [ParsedUdpDatagram.checksumValid].
     */
    fun parseUdpDatagram(
        datagram: ByteArray,
        offset: Int = 0,
        length: Int = datagram.size - offset,
        sourceAddress: IpAddress? = null,
        destinationAddress: IpAddress? = null,
    ): ParsedUdpDatagram? {
        if (!isValidRange(datagram, offset, length) || length < 8) return null
        val datagramLength = readU16(datagram, offset + 4)
        if (datagramLength < 8 || datagramLength > length) return null
        val checksum = readU16(datagram, offset + 6)

        val checksumValid: Boolean? = when {
            sourceAddress == null || destinationAddress == null -> null
            sourceAddress.version != destinationAddress.version -> null
            checksum == 0 -> if (sourceAddress.version == IpVersion.V6) false else null
            else -> verifyTransportChecksum(
                sourceAddress, destinationAddress, PROTOCOL_UDP,
                datagram, offset, datagramLength,
            )
        }

        return ParsedUdpDatagram(
            buffer = datagram,
            datagramOffset = offset,
            datagramLength = datagramLength,
            sourcePort = readU16(datagram, offset),
            destinationPort = readU16(datagram, offset + 2),
            checksum = checksum,
            payloadOffset = offset + 8,
            payloadLength = datagramLength - 8,
            checksumValid = checksumValid,
        )
    }

    private fun transportProtocolOf(protocol: Int): TransportProtocol = when (protocol) {
        PROTOCOL_TCP -> TransportProtocol.TCP
        PROTOCOL_UDP -> TransportProtocol.UDP
        else -> TransportProtocol.OTHER
    }

    // ------------------------------------------------------------------
    // Checksums
    // ------------------------------------------------------------------

    /**
     * Standard Internet checksum (RFC 1071) of a byte range. Verifying a
     * header that already contains its checksum yields 0.
     */
    fun internetChecksum(
        data: ByteArray,
        offset: Int = 0,
        length: Int = data.size - offset,
    ): Int {
        require(isValidRange(data, offset, length)) {
            "Checksum range out of bounds: offset=$offset length=$length size=${data.size}"
        }
        return finishChecksum(checksumSum(data, offset, length, initial = 0L))
    }

    private fun checksumSum(
        data: ByteArray,
        offset: Int,
        length: Int,
        initial: Long,
    ): Long {
        var sum = initial
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            sum += ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) {
            sum += (data[i].toInt() and 0xFF) shl 8
        }
        return sum
    }

    private fun finishChecksum(sum: Long): Int {
        var folded = sum
        while (folded ushr 16 != 0L) {
            folded = (folded and 0xFFFFL) + (folded ushr 16)
        }
        return (folded.inv() and 0xFFFFL).toInt()
    }

    private fun pseudoHeaderSum(
        source: IpAddress,
        destination: IpAddress,
        protocol: Int,
        transportLength: Int,
    ): Long {
        var sum = 0L
        val sourceBytes = source.bytes
        val destinationBytes = destination.bytes
        sum = checksumSum(sourceBytes, 0, sourceBytes.size, sum)
        sum = checksumSum(destinationBytes, 0, destinationBytes.size, sum)
        sum += if (source.version == IpVersion.V4) {
            // Zero byte + protocol, then the 16-bit transport length.
            (protocol.toLong() and 0xFFL) + transportLength.toLong()
        } else {
            // 32-bit upper-layer length, then three zero bytes + next header.
            transportLength.toLong() + (protocol.toLong() and 0xFFL)
        }
        return sum
    }

    private fun transportChecksum(
        source: IpAddress,
        destination: IpAddress,
        protocol: Int,
        segment: ByteArray,
        offset: Int,
        length: Int,
    ): Int = finishChecksum(
        checksumSum(
            segment, offset, length,
            pseudoHeaderSum(source, destination, protocol, length),
        ),
    )

    private fun verifyTransportChecksum(
        source: IpAddress,
        destination: IpAddress,
        protocol: Int,
        segment: ByteArray,
        offset: Int,
        length: Int,
    ): Boolean = transportChecksum(source, destination, protocol, segment, offset, length) == 0

    // ------------------------------------------------------------------
    // Building packets
    // ------------------------------------------------------------------

    /**
     * Builds a complete IPv4/IPv6 TCP packet with correct IP (IPv4) and TCP
     * checksums. [mss], when set, is emitted as the first TCP option;
     * [tcpOptions] must not then contain another MSS option. Options are
     * zero-padded to a 4-byte boundary. [identification] and [dontFragment]
     * apply to IPv4 only, [flowLabel] to IPv6 only.
     */
    fun buildTcpPacket(
        source: IpAddress,
        destination: IpAddress,
        sourcePort: Int,
        destinationPort: Int,
        sequenceNumber: Long,
        acknowledgementNumber: Long = 0L,
        flags: TcpFlags,
        windowSize: Int = DEFAULT_TCP_WINDOW_SIZE,
        payload: ByteArray = ByteArray(0),
        payloadOffset: Int = 0,
        payloadLength: Int = payload.size - payloadOffset,
        mss: Int? = null,
        tcpOptions: List<TcpOption> = emptyList(),
        urgentPointer: Int = 0,
        ttlOrHopLimit: Int = DEFAULT_TTL_OR_HOP_LIMIT,
        identification: Int = 0,
        trafficClass: Int = 0,
        flowLabel: Int = 0,
        dontFragment: Boolean = false,
    ): ByteArray {
        validateBuildArguments(
            source, destination, sourcePort, destinationPort,
            ttlOrHopLimit, identification, trafficClass, flowLabel,
        )
        require(sequenceNumber in 0..UINT32_MAX) {
            "Sequence number must be unsigned 32-bit, was $sequenceNumber"
        }
        require(acknowledgementNumber in 0..UINT32_MAX) {
            "Acknowledgement number must be unsigned 32-bit, was $acknowledgementNumber"
        }
        require(windowSize in 0..65_535) { "Window size must be 0..65535, was $windowSize" }
        require(urgentPointer in 0..65_535) {
            "Urgent pointer must be 0..65535, was $urgentPointer"
        }
        require(isValidRange(payload, payloadOffset, payloadLength)) {
            "Payload range out of bounds: offset=$payloadOffset " +
                "length=$payloadLength size=${payload.size}"
        }
        if (mss != null) {
            require(tcpOptions.none { it.kind == TcpOption.KIND_MSS }) {
                "MSS supplied both as mss parameter and inside tcpOptions"
            }
        }

        val optionsBytes = encodeTcpOptions(
            if (mss != null) listOf(TcpOption.mss(mss)) + tcpOptions else tcpOptions,
        )
        val tcpHeaderLength = 20 + optionsBytes.size
        val ipHeaderLength = if (source.version == IpVersion.V4) 20 else 40
        val transportLength = tcpHeaderLength + payloadLength
        require(
            transportLength <= MAX_IP_PACKET_LENGTH &&
                (source.version == IpVersion.V6 ||
                    ipHeaderLength + transportLength <= MAX_IP_PACKET_LENGTH),
        ) {
            "TCP packet too large: ${ipHeaderLength + transportLength} bytes"
        }

        val packet = ByteArray(ipHeaderLength + transportLength)
        writeIpHeader(
            packet, source, destination, PROTOCOL_TCP, transportLength,
            ttlOrHopLimit, identification, trafficClass, flowLabel, dontFragment,
        )

        val tcp = ipHeaderLength
        writeU16(packet, tcp, sourcePort)
        writeU16(packet, tcp + 2, destinationPort)
        writeU32(packet, tcp + 4, sequenceNumber)
        writeU32(packet, tcp + 8, acknowledgementNumber)
        packet[tcp + 12] = (((tcpHeaderLength / 4) shl 4) or
            (if (flags.ns) 0x01 else 0)).toByte()
        packet[tcp + 13] = (flags.bits and 0xFF).toByte()
        writeU16(packet, tcp + 14, windowSize)
        // Checksum field stays zero while computing, then is filled in.
        writeU16(packet, tcp + 18, urgentPointer)
        optionsBytes.copyInto(packet, tcp + 20)
        payload.copyInto(packet, tcp + tcpHeaderLength, payloadOffset, payloadOffset + payloadLength)
        writeU16(
            packet, tcp + 16,
            transportChecksum(source, destination, PROTOCOL_TCP, packet, tcp, transportLength),
        )
        return packet
    }

    /**
     * Builds a complete IPv4/IPv6 UDP packet with correct checksums.
     * [checksumEnabled] = false is only allowed for IPv4 (checksum field 0);
     * IPv6 always carries a checksum. A computed checksum of 0 is transmitted
     * as 0xFFFF, per RFC 768.
     */
    fun buildUdpPacket(
        source: IpAddress,
        destination: IpAddress,
        sourcePort: Int,
        destinationPort: Int,
        payload: ByteArray = ByteArray(0),
        payloadOffset: Int = 0,
        payloadLength: Int = payload.size - payloadOffset,
        checksumEnabled: Boolean = true,
        ttlOrHopLimit: Int = DEFAULT_TTL_OR_HOP_LIMIT,
        identification: Int = 0,
        trafficClass: Int = 0,
        flowLabel: Int = 0,
        dontFragment: Boolean = false,
    ): ByteArray {
        validateBuildArguments(
            source, destination, sourcePort, destinationPort,
            ttlOrHopLimit, identification, trafficClass, flowLabel,
        )
        require(isValidRange(payload, payloadOffset, payloadLength)) {
            "Payload range out of bounds: offset=$payloadOffset " +
                "length=$payloadLength size=${payload.size}"
        }
        require(checksumEnabled || source.version == IpVersion.V4) {
            "UDP checksum is mandatory over IPv6"
        }
        val ipHeaderLength = if (source.version == IpVersion.V4) 20 else 40
        val transportLength = 8 + payloadLength
        require(
            transportLength <= MAX_IP_PACKET_LENGTH &&
                (source.version == IpVersion.V6 ||
                    ipHeaderLength + transportLength <= MAX_IP_PACKET_LENGTH),
        ) {
            "UDP packet too large: ${ipHeaderLength + transportLength} bytes"
        }

        val packet = ByteArray(ipHeaderLength + transportLength)
        writeIpHeader(
            packet, source, destination, PROTOCOL_UDP, transportLength,
            ttlOrHopLimit, identification, trafficClass, flowLabel, dontFragment,
        )
        val udp = ipHeaderLength
        writeU16(packet, udp, sourcePort)
        writeU16(packet, udp + 2, destinationPort)
        writeU16(packet, udp + 4, transportLength)
        payload.copyInto(packet, udp + 8, payloadOffset, payloadOffset + payloadLength)
        if (checksumEnabled) {
            val computed = transportChecksum(
                source, destination, PROTOCOL_UDP, packet, udp, transportLength,
            )
            writeU16(packet, udp + 6, if (computed == 0) 0xFFFF else computed)
        }
        return packet
    }

    /**
     * Builds a TCP RST. When [acknowledgementNumber] is given the packet is
     * RST+ACK, otherwise a bare RST.
     */
    fun buildTcpRst(
        source: IpAddress,
        destination: IpAddress,
        sourcePort: Int,
        destinationPort: Int,
        sequenceNumber: Long,
        acknowledgementNumber: Long? = null,
        windowSize: Int = 0,
        ttlOrHopLimit: Int = DEFAULT_TTL_OR_HOP_LIMIT,
        identification: Int = 0,
        trafficClass: Int = 0,
        flowLabel: Int = 0,
    ): ByteArray = buildTcpPacket(
        source = source,
        destination = destination,
        sourcePort = sourcePort,
        destinationPort = destinationPort,
        sequenceNumber = sequenceNumber,
        acknowledgementNumber = acknowledgementNumber ?: 0L,
        flags = if (acknowledgementNumber != null) TcpFlags.RST_ACK else TcpFlags.RST,
        windowSize = windowSize,
        ttlOrHopLimit = ttlOrHopLimit,
        identification = identification,
        trafficClass = trafficClass,
        flowLabel = flowLabel,
    )

    /**
     * Builds the RFC 793 reset reply to an incoming TCP packet: addresses and
     * ports are swapped; if the incoming segment had ACK set, the RST carries
     * sequence = incoming acknowledgement and no ACK flag, otherwise sequence
     * 0 with ACK = incoming next sequence number. Returns null when
     * [incoming] has no parsed TCP header.
     */
    fun buildTcpRstFor(
        incoming: ParsedPacket,
        windowSize: Int = 0,
        ttlOrHopLimit: Int = DEFAULT_TTL_OR_HOP_LIMIT,
        identification: Int = 0,
    ): ByteArray? {
        val tcp = incoming.tcp ?: return null
        return if (tcp.flags.ack) {
            buildTcpRst(
                source = incoming.ip.destination,
                destination = incoming.ip.source,
                sourcePort = tcp.destinationPort,
                destinationPort = tcp.sourcePort,
                sequenceNumber = tcp.acknowledgementNumber,
                acknowledgementNumber = null,
                windowSize = windowSize,
                ttlOrHopLimit = ttlOrHopLimit,
                identification = identification,
                trafficClass = incoming.ip.trafficClass,
                flowLabel = incoming.ip.flowLabel,
            )
        } else {
            buildTcpRst(
                source = incoming.ip.destination,
                destination = incoming.ip.source,
                sourcePort = tcp.destinationPort,
                destinationPort = tcp.sourcePort,
                sequenceNumber = 0L,
                acknowledgementNumber = tcp.nextSequenceNumber,
                windowSize = windowSize,
                ttlOrHopLimit = ttlOrHopLimit,
                identification = identification,
                trafficClass = incoming.ip.trafficClass,
                flowLabel = incoming.ip.flowLabel,
            )
        }
    }

    /**
     * Builds an ICMP port-unreachable reply to an incoming UDP packet
     * (IPv4 type 3 code 3, IPv6 type 1 code 4), quoting the original IP
     * header + first 8 transport bytes. Used to refuse QUIC instantly so
     * the app falls back to TCP at once instead of waiting out its QUIC
     * timeout on every connection. Null when [incoming] has no UDP header.
     */
    fun buildIcmpPortUnreachable(incoming: ParsedPacket): ByteArray? {
        if (incoming.udp == null) return null
        val ip = incoming.ip
        val quoteLength = minOf(ip.totalLength, ip.headerLength + 8)
        val headerLength = if (ip.version == IpVersion.V4) 20 else 40
        val icmpLength = 8 + quoteLength
        val packet = ByteArray(headerLength + icmpLength)
        writeIpHeader(
            packet, ip.destination, ip.source,
            if (ip.version == IpVersion.V4) 1 else 58,
            icmpLength, DEFAULT_TTL_OR_HOP_LIMIT, 0, ip.trafficClass,
            ip.flowLabel, dontFragment = false,
        )
        val icmp = headerLength
        packet[icmp] = if (ip.version == IpVersion.V4) 3 else 1
        packet[icmp + 1] = if (ip.version == IpVersion.V4) 3 else 4
        ip.buffer.copyInto(
            packet, icmp + 8, ip.packetOffset, ip.packetOffset + quoteLength,
        )
        val checksum = if (ip.version == IpVersion.V4) {
            internetChecksum(packet, icmp, icmpLength)
        } else {
            transportChecksum(ip.destination, ip.source, 58, packet, icmp, icmpLength)
        }
        writeU16(packet, icmp + 2, checksum)
        return packet
    }

    /** Builds a TCP SYN-ACK, optionally advertising [mss] and extra options. */
    fun buildTcpSynAck(
        source: IpAddress,
        destination: IpAddress,
        sourcePort: Int,
        destinationPort: Int,
        sequenceNumber: Long,
        acknowledgementNumber: Long,
        mss: Int? = null,
        tcpOptions: List<TcpOption> = emptyList(),
        windowSize: Int = DEFAULT_TCP_WINDOW_SIZE,
        ttlOrHopLimit: Int = DEFAULT_TTL_OR_HOP_LIMIT,
        identification: Int = 0,
        trafficClass: Int = 0,
        flowLabel: Int = 0,
    ): ByteArray = buildTcpPacket(
        source = source,
        destination = destination,
        sourcePort = sourcePort,
        destinationPort = destinationPort,
        sequenceNumber = sequenceNumber,
        acknowledgementNumber = acknowledgementNumber,
        flags = TcpFlags.SYN_ACK,
        windowSize = windowSize,
        mss = mss,
        tcpOptions = tcpOptions,
        ttlOrHopLimit = ttlOrHopLimit,
        identification = identification,
        trafficClass = trafficClass,
        flowLabel = flowLabel,
    )

    /** Builds a bare TCP ACK (no payload). */
    fun buildTcpAck(
        source: IpAddress,
        destination: IpAddress,
        sourcePort: Int,
        destinationPort: Int,
        sequenceNumber: Long,
        acknowledgementNumber: Long,
        windowSize: Int = DEFAULT_TCP_WINDOW_SIZE,
        ttlOrHopLimit: Int = DEFAULT_TTL_OR_HOP_LIMIT,
        identification: Int = 0,
        trafficClass: Int = 0,
        flowLabel: Int = 0,
    ): ByteArray = buildTcpPacket(
        source = source,
        destination = destination,
        sourcePort = sourcePort,
        destinationPort = destinationPort,
        sequenceNumber = sequenceNumber,
        acknowledgementNumber = acknowledgementNumber,
        flags = TcpFlags.ACK,
        windowSize = windowSize,
        ttlOrHopLimit = ttlOrHopLimit,
        identification = identification,
        trafficClass = trafficClass,
        flowLabel = flowLabel,
    )

    /**
     * Builds a TCP FIN, with ACK when [acknowledgementNumber] is given and
     * optional final [payload] bytes.
     */
    fun buildTcpFin(
        source: IpAddress,
        destination: IpAddress,
        sourcePort: Int,
        destinationPort: Int,
        sequenceNumber: Long,
        acknowledgementNumber: Long? = null,
        payload: ByteArray = ByteArray(0),
        payloadOffset: Int = 0,
        payloadLength: Int = payload.size - payloadOffset,
        windowSize: Int = DEFAULT_TCP_WINDOW_SIZE,
        ttlOrHopLimit: Int = DEFAULT_TTL_OR_HOP_LIMIT,
        identification: Int = 0,
        trafficClass: Int = 0,
        flowLabel: Int = 0,
    ): ByteArray = buildTcpPacket(
        source = source,
        destination = destination,
        sourcePort = sourcePort,
        destinationPort = destinationPort,
        sequenceNumber = sequenceNumber,
        acknowledgementNumber = acknowledgementNumber ?: 0L,
        flags = if (acknowledgementNumber != null) TcpFlags.FIN_ACK else TcpFlags.FIN,
        windowSize = windowSize,
        payload = payload,
        payloadOffset = payloadOffset,
        payloadLength = payloadLength,
        ttlOrHopLimit = ttlOrHopLimit,
        identification = identification,
        trafficClass = trafficClass,
        flowLabel = flowLabel,
    )

    /**
     * Builds a TCP data segment (ACK, plus PSH when [push] and FIN when
     * [fin] are set).
     */
    fun buildTcpData(
        source: IpAddress,
        destination: IpAddress,
        sourcePort: Int,
        destinationPort: Int,
        sequenceNumber: Long,
        acknowledgementNumber: Long,
        payload: ByteArray,
        payloadOffset: Int = 0,
        payloadLength: Int = payload.size - payloadOffset,
        push: Boolean = true,
        fin: Boolean = false,
        windowSize: Int = DEFAULT_TCP_WINDOW_SIZE,
        ttlOrHopLimit: Int = DEFAULT_TTL_OR_HOP_LIMIT,
        identification: Int = 0,
        trafficClass: Int = 0,
        flowLabel: Int = 0,
    ): ByteArray {
        var flags = TcpFlags.ACK
        if (push) flags = flags or TcpFlags(psh = true)
        if (fin) flags = flags or TcpFlags.FIN
        return buildTcpPacket(
            source = source,
            destination = destination,
            sourcePort = sourcePort,
            destinationPort = destinationPort,
            sequenceNumber = sequenceNumber,
            acknowledgementNumber = acknowledgementNumber,
            flags = flags,
            windowSize = windowSize,
            payload = payload,
            payloadOffset = payloadOffset,
            payloadLength = payloadLength,
            ttlOrHopLimit = ttlOrHopLimit,
            identification = identification,
            trafficClass = trafficClass,
            flowLabel = flowLabel,
        )
    }

    /** Adds [delta] to a TCP sequence number with 32-bit wraparound. */
    fun tcpSequencePlus(sequenceNumber: Long, delta: Long): Long {
        require(sequenceNumber in 0..UINT32_MAX) {
            "Sequence number must be unsigned 32-bit, was $sequenceNumber"
        }
        return (sequenceNumber + delta) and UINT32_MAX
    }

    private fun validateBuildArguments(
        source: IpAddress,
        destination: IpAddress,
        sourcePort: Int,
        destinationPort: Int,
        ttlOrHopLimit: Int,
        identification: Int,
        trafficClass: Int,
        flowLabel: Int,
    ) {
        require(source.version == destination.version) {
            "Source and destination IP versions differ: ${source.version} vs ${destination.version}"
        }
        require(sourcePort in 0..65_535) { "Source port must be 0..65535, was $sourcePort" }
        require(destinationPort in 0..65_535) {
            "Destination port must be 0..65535, was $destinationPort"
        }
        require(ttlOrHopLimit in 1..255) {
            "TTL/hop limit must be 1..255, was $ttlOrHopLimit"
        }
        require(identification in 0..65_535) {
            "Identification must be 0..65535, was $identification"
        }
        require(trafficClass in 0..255) { "Traffic class must be 0..255, was $trafficClass" }
        require(flowLabel in 0..0xF_FFFF) { "Flow label must be 0..1048575, was $flowLabel" }
    }

    private fun encodeTcpOptions(options: List<TcpOption>): ByteArray {
        if (options.isEmpty()) return ByteArray(0)
        var size = 0
        for (option in options) {
            size += if (option.kind <= 1) 1 else 2 + option.data.size
        }
        val paddedSize = (size + 3) and 3.inv()
        require(paddedSize <= 40) {
            "TCP options too large: $paddedSize bytes (maximum 40)"
        }
        val out = ByteArray(paddedSize)
        var cursor = 0
        for (option in options) {
            out[cursor] = option.kind.toByte()
            cursor += 1
            if (option.kind > 1) {
                val data = option.data
                out[cursor] = (data.size + 2).toByte()
                cursor += 1
                data.copyInto(out, cursor)
                cursor += data.size
            }
        }
        return out
    }

    private fun writeIpHeader(
        packet: ByteArray,
        source: IpAddress,
        destination: IpAddress,
        protocol: Int,
        transportLength: Int,
        ttlOrHopLimit: Int,
        identification: Int,
        trafficClass: Int,
        flowLabel: Int,
        dontFragment: Boolean,
    ) {
        if (source.version == IpVersion.V4) {
            packet[0] = 0x45 // Version 4, IHL 5 (no options).
            packet[1] = trafficClass.toByte()
            writeU16(packet, 2, 20 + transportLength)
            writeU16(packet, 4, identification)
            writeU16(packet, 6, if (dontFragment) 0x4000 else 0)
            packet[8] = ttlOrHopLimit.toByte()
            packet[9] = protocol.toByte()
            source.copyBytesInto(packet, 12)
            destination.copyBytesInto(packet, 16)
            writeU16(packet, 10, internetChecksum(packet, 0, 20))
        } else {
            val firstWord = (6 shl 28) or (trafficClass shl 20) or flowLabel
            writeU32(packet, 0, firstWord.toLong() and UINT32_MAX)
            writeU16(packet, 4, transportLength)
            packet[6] = protocol.toByte()
            packet[7] = ttlOrHopLimit.toByte()
            source.copyBytesInto(packet, 8)
            destination.copyBytesInto(packet, 24)
        }
    }

    // ------------------------------------------------------------------
    // TLS SNI extraction
    // ------------------------------------------------------------------

    enum class TlsSniStatus {
        /** Complete ClientHello, SNI host name found. */
        CLIENT_HELLO_WITH_SNI,

        /** Complete ClientHello, but no server_name host entry. */
        CLIENT_HELLO_WITHOUT_SNI,

        /** Looks like the start of a TLS ClientHello; more bytes are needed. */
        INCOMPLETE,

        /** TLS record, but not a ClientHello handshake (e.g. application data). */
        NOT_CLIENT_HELLO,

        /** Definitely not a TLS record. */
        NOT_TLS,

        /** TLS-looking framing whose inner lengths are inconsistent. */
        MALFORMED,
    }

    data class TlsSniResult(
        val status: TlsSniStatus,
        /** Lowercase SNI host name, only for [TlsSniStatus.CLIENT_HELLO_WITH_SNI]. */
        val serverName: String?,
        /**
         * True when the bytes are TLS, false when they definitely are not,
         * null when too few bytes arrived to decide.
         */
        val isTls: Boolean?,
        /** ClientHello legacy version (e.g. 0x0303) when it could be read. */
        val clientVersion: Int?,
    ) {
        /** True when the caller should wait for more TCP payload and retry. */
        val needsMoreData: Boolean get() = status == TlsSniStatus.INCOMPLETE
    }

    /**
     * Extracts the SNI host name from a TLS ClientHello at the start of
     * [payload]. A ClientHello fragmented across several TLS records is
     * reassembled. When the available bytes are a strict prefix of a
     * ClientHello the result is [TlsSniStatus.INCOMPLETE] with a null
     * server name, so the caller can buffer more stream data and retry.
     * Non-TLS payloads are marked [TlsSniStatus.NOT_TLS].
     */
    fun extractTlsSni(
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size - offset,
    ): TlsSniResult {
        if (!isValidRange(payload, offset, length)) {
            return TlsSniResult(TlsSniStatus.MALFORMED, null, null, null)
        }
        if (length == 0) {
            return TlsSniResult(TlsSniStatus.INCOMPLETE, null, null, null)
        }

        // Reassembled handshake message (type + 3-byte length + body).
        var handshake = ByteArray(minOf(maxOf(length, 256), 16_384))
        var handshakeSize = 0
        var handshakeTotal = -1 // Known once the 4-byte handshake header arrived.

        fun appendHandshake(sourceOffset: Int, count: Int) {
            if (count <= 0) return
            if (handshakeSize + count > handshake.size) {
                var newSize = handshake.size * 2
                while (newSize < handshakeSize + count) newSize *= 2
                handshake = handshake.copyOf(newSize)
            }
            payload.copyInto(handshake, handshakeSize, sourceOffset, sourceOffset + count)
            handshakeSize += count
        }

        var cursor = offset
        val end = offset + length
        var firstRecord = true

        while (true) {
            if (handshakeTotal >= 0 && handshakeSize >= handshakeTotal) break
            val remaining = end - cursor
            if (remaining == 0) {
                return TlsSniResult(TlsSniStatus.INCOMPLETE, null, true, null)
            }
            if (remaining < 5) {
                // Decide from the partial record header when possible.
                val recordType = payload[cursor].toInt() and 0xFF
                val versionMajorOk = remaining < 2 ||
                    (payload[cursor + 1].toInt() and 0xFF) == 0x03
                val versionMinorOk = remaining < 3 ||
                    (payload[cursor + 2].toInt() and 0xFF) <= 0x04
                return when {
                    recordType == 22 && versionMajorOk && versionMinorOk ->
                        TlsSniResult(TlsSniStatus.INCOMPLETE, null, true, null)
                    firstRecord && recordType in 20..23 && versionMajorOk && versionMinorOk ->
                        TlsSniResult(TlsSniStatus.INCOMPLETE, null, null, null)
                    firstRecord ->
                        TlsSniResult(TlsSniStatus.NOT_TLS, null, false, null)
                    else ->
                        TlsSniResult(TlsSniStatus.MALFORMED, null, true, null)
                }
            }

            val recordType = payload[cursor].toInt() and 0xFF
            val versionMajor = payload[cursor + 1].toInt() and 0xFF
            val versionMinor = payload[cursor + 2].toInt() and 0xFF
            val recordLength = readU16(payload, cursor + 3)
            val plausibleVersion = versionMajor == 0x03 && versionMinor <= 0x04

            if (recordType != 22 || !plausibleVersion) {
                return when {
                    firstRecord && recordType in 20..23 && plausibleVersion ->
                        TlsSniResult(TlsSniStatus.NOT_CLIENT_HELLO, null, true, null)
                    firstRecord ->
                        TlsSniResult(TlsSniStatus.NOT_TLS, null, false, null)
                    else ->
                        TlsSniResult(TlsSniStatus.MALFORMED, null, true, null)
                }
            }
            if (recordLength > MAX_TLS_RECORD_LENGTH) {
                return TlsSniResult(TlsSniStatus.MALFORMED, null, true, null)
            }

            val fragmentAvailable = minOf(recordLength, remaining - 5)
            appendHandshake(cursor + 5, fragmentAvailable)

            if (handshakeSize >= 1 && (handshake[0].toInt() and 0xFF) != 1) {
                return TlsSniResult(TlsSniStatus.NOT_CLIENT_HELLO, null, true, null)
            }
            if (handshakeTotal < 0 && handshakeSize >= 4) {
                val bodyLength = ((handshake[1].toInt() and 0xFF) shl 16) or
                    ((handshake[2].toInt() and 0xFF) shl 8) or
                    (handshake[3].toInt() and 0xFF)
                if (bodyLength > MAX_TLS_HANDSHAKE_LENGTH) {
                    return TlsSniResult(TlsSniStatus.MALFORMED, null, true, null)
                }
                handshakeTotal = 4 + bodyLength
            }
            if (handshakeTotal >= 0 && handshakeSize >= handshakeTotal) break
            if (fragmentAvailable < recordLength) {
                // The record itself is cut off by the end of the buffer.
                return TlsSniResult(TlsSniStatus.INCOMPLETE, null, true, null)
            }
            cursor += 5 + recordLength
            firstRecord = false
        }

        return parseClientHelloBody(handshake, handshakeTotal)
    }

    /** SNI host name or null (incomplete, not TLS, no SNI, or malformed). */
    fun extractTlsSniOrNull(
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size - offset,
    ): String? = extractTlsSni(payload, offset, length).serverName

    private fun parseClientHelloBody(handshake: ByteArray, handshakeTotal: Int): TlsSniResult {
        fun malformed(clientVersion: Int? = null): TlsSniResult =
            TlsSniResult(TlsSniStatus.MALFORMED, null, true, clientVersion)

        val bodyEnd = handshakeTotal
        var cursor = 4 // Skip handshake type + length.
        if (bodyEnd - cursor < 2 + 32 + 1) return malformed()
        val clientVersion = readU16(handshake, cursor)
        cursor += 2 + 32 // Legacy version + random.

        val sessionIdLength = handshake[cursor].toInt() and 0xFF
        cursor += 1
        if (sessionIdLength > 32 || cursor + sessionIdLength > bodyEnd) {
            return malformed(clientVersion)
        }
        cursor += sessionIdLength

        if (cursor + 2 > bodyEnd) return malformed(clientVersion)
        val cipherSuitesLength = readU16(handshake, cursor)
        cursor += 2
        if (cipherSuitesLength < 2 || cipherSuitesLength % 2 != 0 ||
            cursor + cipherSuitesLength > bodyEnd
        ) {
            return malformed(clientVersion)
        }
        cursor += cipherSuitesLength

        if (cursor + 1 > bodyEnd) return malformed(clientVersion)
        val compressionLength = handshake[cursor].toInt() and 0xFF
        cursor += 1
        if (compressionLength < 1 || cursor + compressionLength > bodyEnd) {
            return malformed(clientVersion)
        }
        cursor += compressionLength

        if (cursor == bodyEnd) {
            return TlsSniResult(
                TlsSniStatus.CLIENT_HELLO_WITHOUT_SNI, null, true, clientVersion,
            )
        }
        if (cursor + 2 > bodyEnd) return malformed(clientVersion)
        val extensionsLength = readU16(handshake, cursor)
        cursor += 2
        if (cursor + extensionsLength != bodyEnd) return malformed(clientVersion)
        val extensionsEnd = cursor + extensionsLength

        val seenExtensionTypes = HashSet<Int>()
        var serverName: String? = null
        var sawServerNameExtension = false

        while (cursor < extensionsEnd) {
            if (cursor + 4 > extensionsEnd) return malformed(clientVersion)
            val extensionType = readU16(handshake, cursor)
            val extensionLength = readU16(handshake, cursor + 2)
            cursor += 4
            if (cursor + extensionLength > extensionsEnd) return malformed(clientVersion)
            if (!seenExtensionTypes.add(extensionType)) return malformed(clientVersion)

            if (extensionType == 0) { // server_name
                sawServerNameExtension = true
                serverName = parseServerNameExtension(
                    handshake, cursor, extensionLength,
                ) ?: return malformed(clientVersion)
            }
            cursor += extensionLength
        }

        return if (sawServerNameExtension && !serverName.isNullOrEmpty()) {
            TlsSniResult(TlsSniStatus.CLIENT_HELLO_WITH_SNI, serverName, true, clientVersion)
        } else {
            TlsSniResult(TlsSniStatus.CLIENT_HELLO_WITHOUT_SNI, null, true, clientVersion)
        }
    }

    /**
     * Parses a server_name extension value. Returns the first host_name entry
     * (lowercase), an empty string when the extension is well formed but has
     * no host_name entry, or null when it is malformed.
     */
    private fun parseServerNameExtension(
        data: ByteArray,
        offset: Int,
        length: Int,
    ): String? {
        if (length < 2) return null
        val listLength = readU16(data, offset)
        if (listLength != length - 2) return null
        var cursor = offset + 2
        val end = offset + length
        var found: String? = null
        while (cursor < end) {
            if (cursor + 3 > end) return null
            val nameType = data[cursor].toInt() and 0xFF
            val nameLength = readU16(data, cursor + 1)
            cursor += 3
            if (cursor + nameLength > end) return null
            if (nameType == 0 && found == null) {
                if (nameLength == 0) return null
                val raw = String(data, cursor, nameLength, Charsets.US_ASCII)
                found = normalizeHostname(raw) ?: return null
            }
            cursor += nameLength
        }
        return found ?: ""
    }

    // ------------------------------------------------------------------
    // HTTP Host extraction
    // ------------------------------------------------------------------

    enum class HttpHostStatus {
        /** Host determined (Host header, CONNECT authority, or absolute URI). */
        HOST_FOUND,

        /** Complete HTTP request without any host information. */
        NO_HOST,

        /** Looks like the start of an HTTP request; more bytes are needed. */
        INCOMPLETE,

        /** Definitely not an HTTP request. */
        NOT_HTTP,

        /** HTTP response (status line), not a request. */
        NOT_HTTP_REQUEST,

        /** HTTP-looking request with invalid header/host syntax. */
        MALFORMED,
    }

    data class HttpHostResult(
        val status: HttpHostStatus,
        /** Lowercase host name or IP literal (IPv6 without brackets). */
        val host: String?,
        /** Explicit port from the authority, when present. */
        val port: Int?,
        val method: String?,
        /**
         * True when the bytes are HTTP, false when they definitely are not,
         * null when too few bytes arrived to decide.
         */
        val isHttp: Boolean?,
    ) {
        val needsMoreData: Boolean get() = status == HttpHostStatus.INCOMPLETE
    }

    private val HTTP_METHODS: Set<String> = setOf(
        "GET", "POST", "PUT", "DELETE", "HEAD", "OPTIONS", "PATCH",
        "TRACE", "CONNECT",
    )

    /**
     * Extracts the target host from an HTTP request at the start of
     * [payload]: the Host header wins, then the CONNECT authority, then the
     * authority of an absolute-form URI. A complete Host header line is
     * enough to answer before the whole header block arrived. A strict
     * prefix of a request yields [HttpHostStatus.INCOMPLETE] so the caller
     * can buffer more stream data and retry.
     */
    fun extractHttpHost(
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size - offset,
    ): HttpHostResult {
        if (!isValidRange(payload, offset, length)) {
            return HttpHostResult(HttpHostStatus.MALFORMED, null, null, null, null)
        }
        if (length == 0) {
            return HttpHostResult(HttpHostStatus.INCOMPLETE, null, null, null, null)
        }
        val end = offset + length

        val firstLineSearchEnd = minOf(end, offset + MAX_HTTP_REQUEST_LINE_LENGTH + 2)
        val firstLf = indexOfByte(payload, '\n'.code.toByte(), offset, firstLineSearchEnd)
        if (firstLf < 0) {
            if (length > MAX_HTTP_REQUEST_LINE_LENGTH + 2) {
                val prefix = String(
                    payload, offset, minOf(length, 16), Charsets.ISO_8859_1,
                )
                val looksHttp = HTTP_METHODS.any { prefix.startsWith("$it ") } ||
                    prefix.startsWith("HTTP/")
                return if (looksHttp) {
                    HttpHostResult(HttpHostStatus.MALFORMED, null, null, null, true)
                } else {
                    HttpHostResult(HttpHostStatus.NOT_HTTP, null, null, null, false)
                }
            }
            return incompleteHttpPrefix(payload, offset, length)
        }

        var firstLineEnd = firstLf
        if (firstLineEnd > offset && payload[firstLineEnd - 1] == '\r'.code.toByte()) {
            firstLineEnd--
        }
        val firstLine = String(payload, offset, firstLineEnd - offset, Charsets.ISO_8859_1)
        if (firstLine.any { it.code < 0x20 || it.code == 0x7F }) {
            return HttpHostResult(HttpHostStatus.NOT_HTTP, null, null, null, false)
        }
        if (firstLine.startsWith("HTTP/")) {
            val versionToken = firstLine.substringBefore(' ')
            return if (isHttpVersion(versionToken) && firstLine.contains(' ')) {
                HttpHostResult(HttpHostStatus.NOT_HTTP_REQUEST, null, null, null, true)
            } else {
                HttpHostResult(HttpHostStatus.NOT_HTTP, null, null, null, false)
            }
        }

        val parts = firstLine.split(' ')
        if (parts.size !in 2..3 || parts.any { it.isEmpty() }) {
            return HttpHostResult(HttpHostStatus.NOT_HTTP, null, null, null, false)
        }
        val method = parts[0]
        val target = parts[1]
        val version = if (parts.size == 3) parts[2] else null
        val knownMethod = method in HTTP_METHODS
        if (!knownMethod) {
            // Accept extension methods (PROPFIND etc.) only with a clear
            // HTTP version and a plausible target, to avoid matching text.
            val plausibleTarget = target.startsWith('/') || target == "*" ||
                target.contains("://")
            if (version == null || !isHttpVersion(version) ||
                !isToken(method) || method != asciiUppercase(method) || !plausibleTarget
            ) {
                return HttpHostResult(HttpHostStatus.NOT_HTTP, null, null, null, false)
            }
        }
        if (version != null && !isHttpVersion(version)) {
            return HttpHostResult(HttpHostStatus.MALFORMED, null, null, method, true)
        }

        // Authority carried by the request target itself, if any.
        var targetAuthority: Authority? = null
        when {
            method == "CONNECT" -> {
                targetAuthority = parseAuthority(target)
                    ?: return HttpHostResult(
                        HttpHostStatus.MALFORMED, null, null, method, true,
                    )
            }
            target.contains("://") -> {
                val scheme = asciiLowercase(target.substringBefore("://"))
                if (scheme == "http" || scheme == "https") {
                    val afterScheme = target.substringAfter("://")
                    val authorityText = afterScheme
                        .substringBefore('/').substringBefore('?').substringBefore('#')
                        .substringAfterLast('@')
                    targetAuthority = parseAuthority(authorityText)
                        ?: return HttpHostResult(
                            HttpHostStatus.MALFORMED, null, null, method, true,
                        )
                }
            }
        }

        if (version == null) {
            // HTTP/0.9 style simple request: no headers follow.
            return if (targetAuthority != null) {
                HttpHostResult(
                    HttpHostStatus.HOST_FOUND, targetAuthority.host,
                    targetAuthority.port, method, true,
                )
            } else {
                HttpHostResult(HttpHostStatus.NO_HOST, null, null, method, true)
            }
        }

        var hostAuthority: Authority? = null
        var cursor = firstLf + 1
        while (true) {
            if (cursor >= end) {
                return if (hostAuthority != null) {
                    HttpHostResult(
                        HttpHostStatus.HOST_FOUND, hostAuthority.host,
                        hostAuthority.port, method, true,
                    )
                } else {
                    HttpHostResult(HttpHostStatus.INCOMPLETE, null, null, method, true)
                }
            }
            if (cursor - offset > MAX_HTTP_HEADER_LENGTH) {
                return HttpHostResult(HttpHostStatus.MALFORMED, null, null, method, true)
            }
            val lineSearchEnd = minOf(end, offset + MAX_HTTP_HEADER_LENGTH + 2)
            val lf = indexOfByte(payload, '\n'.code.toByte(), cursor, lineSearchEnd)
            if (lf < 0) {
                return when {
                    hostAuthority != null -> HttpHostResult(
                        HttpHostStatus.HOST_FOUND, hostAuthority.host,
                        hostAuthority.port, method, true,
                    )
                    end - offset > MAX_HTTP_HEADER_LENGTH ->
                        HttpHostResult(HttpHostStatus.MALFORMED, null, null, method, true)
                    else ->
                        HttpHostResult(HttpHostStatus.INCOMPLETE, null, null, method, true)
                }
            }
            var lineEnd = lf
            if (lineEnd > cursor && payload[lineEnd - 1] == '\r'.code.toByte()) lineEnd--
            val line = String(payload, cursor, lineEnd - cursor, Charsets.ISO_8859_1)
            cursor = lf + 1
            if (line.isEmpty()) break // End of the header block.
            if (line[0] == ' ' || line[0] == '\t') {
                return HttpHostResult(HttpHostStatus.MALFORMED, null, null, method, true)
            }
            val colon = line.indexOf(':')
            if (colon <= 0 || !isToken(line.substring(0, colon))) {
                return HttpHostResult(HttpHostStatus.MALFORMED, null, null, method, true)
            }
            val name = asciiLowercase(line.substring(0, colon))
            if (name == "host") {
                val value = line.substring(colon + 1).trim(' ', '\t')
                if (value.isEmpty()) {
                    return HttpHostResult(HttpHostStatus.MALFORMED, null, null, method, true)
                }
                val parsed = parseAuthority(value)
                    ?: return HttpHostResult(
                        HttpHostStatus.MALFORMED, null, null, method, true,
                    )
                if (hostAuthority != null && hostAuthority != parsed) {
                    return HttpHostResult(HttpHostStatus.MALFORMED, null, null, method, true)
                }
                hostAuthority = parsed
            }
        }

        val chosen = hostAuthority ?: targetAuthority
        return if (chosen != null) {
            HttpHostResult(
                HttpHostStatus.HOST_FOUND, chosen.host, chosen.port, method, true,
            )
        } else {
            HttpHostResult(HttpHostStatus.NO_HOST, null, null, method, true)
        }
    }

    /** HTTP host or null (incomplete, not HTTP, no host, or malformed). */
    fun extractHttpHostOrNull(
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size - offset,
    ): String? = extractHttpHost(payload, offset, length).host

    /** Classifies a buffer with no complete first line yet. */
    private fun incompleteHttpPrefix(
        payload: ByteArray,
        offset: Int,
        length: Int,
    ): HttpHostResult {
        var text = String(payload, offset, length, Charsets.ISO_8859_1)
        if (text.endsWith('\r')) text = text.dropLast(1)
        if (text.isEmpty()) {
            return HttpHostResult(HttpHostStatus.INCOMPLETE, null, null, null, null)
        }
        if (text.any { it.code < 0x20 || it.code == 0x7F }) {
            return HttpHostResult(HttpHostStatus.NOT_HTTP, null, null, null, false)
        }
        if ("HTTP/".startsWith(text)) {
            return HttpHostResult(HttpHostStatus.INCOMPLETE, null, null, null, null)
        }
        if (text.startsWith("HTTP/")) {
            val rest = text.substring(5)
            val plausible = rest.all { it.isDigit() || it == '.' || it == ' ' } ||
                rest.matches(Regex("""\d\.\d .*"""))
            return if (plausible) {
                HttpHostResult(HttpHostStatus.INCOMPLETE, null, null, null, true)
            } else {
                HttpHostResult(HttpHostStatus.NOT_HTTP, null, null, null, false)
            }
        }
        // Partial method name, e.g. "GE" on its way to "GET".
        if (text.all { it in 'A'..'Z' } && HTTP_METHODS.any { it.startsWith(text) }) {
            return HttpHostResult(HttpHostStatus.INCOMPLETE, null, null, null, null)
        }
        val parts = text.split(' ')
        if (parts.size in 2..3 && parts.none { it.isEmpty() }) {
            val method = parts[0]
            val target = parts[1]
            val versionPrefixOk = parts.size == 2 ||
                "HTTP/1.0".startsWith(parts[2]) || "HTTP/1.1".startsWith(parts[2]) ||
                isHttpVersion(parts[2])
            val targetOk = target.all { it.code in 0x21..0x7E }
            if (versionPrefixOk && targetOk && method in HTTP_METHODS) {
                return HttpHostResult(HttpHostStatus.INCOMPLETE, null, null, method, true)
            }
            // Extension method only when the target/version already look HTTP.
            if (versionPrefixOk && targetOk && isToken(method) &&
                method == asciiUppercase(method) &&
                (target.startsWith('/') || target == "*" || target.contains("://") ||
                    parts.size == 3)
            ) {
                return HttpHostResult(HttpHostStatus.INCOMPLETE, null, null, method, true)
            }
        }
        return HttpHostResult(HttpHostStatus.NOT_HTTP, null, null, null, false)
    }

    // ------------------------------------------------------------------
    // Combined hostname extraction
    // ------------------------------------------------------------------

    enum class HostnameSource { TLS_SNI, HTTP_HOST }

    enum class HostnameStatus {
        FOUND,
        /** Prefix of a TLS ClientHello or HTTP request; buffer more data. */
        INCOMPLETE,
        /** TLS/HTTP recognized, but it carries no host name. */
        NO_HOSTNAME,
        NOT_TLS_OR_HTTP,
        MALFORMED,
    }

    data class HostnameResult(
        val status: HostnameStatus,
        val hostname: String?,
        /** Explicit HTTP authority port; always null for TLS SNI. */
        val port: Int?,
        val source: HostnameSource?,
        val tls: TlsSniResult,
        val http: HttpHostResult,
    ) {
        val needsMoreData: Boolean get() = status == HostnameStatus.INCOMPLETE
    }

    /**
     * Best-effort destination host name from the first bytes of a TCP stream:
     * TLS SNI first, then HTTP Host. The individual [HostnameResult.tls] and
     * [HostnameResult.http] results are kept for callers that need detail.
     */
    fun extractHostname(
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size - offset,
    ): HostnameResult {
        val tls = extractTlsSni(payload, offset, length)
        val notHttp = HttpHostResult(HttpHostStatus.NOT_HTTP, null, null, null, false)
        when (tls.status) {
            TlsSniStatus.CLIENT_HELLO_WITH_SNI -> return HostnameResult(
                HostnameStatus.FOUND, tls.serverName, null,
                HostnameSource.TLS_SNI, tls, notHttp,
            )
            TlsSniStatus.CLIENT_HELLO_WITHOUT_SNI,
            TlsSniStatus.NOT_CLIENT_HELLO,
            -> return HostnameResult(
                HostnameStatus.NO_HOSTNAME, null, null, null, tls, notHttp,
            )
            TlsSniStatus.MALFORMED -> return HostnameResult(
                HostnameStatus.MALFORMED, null, null, null, tls, notHttp,
            )
            TlsSniStatus.INCOMPLETE -> {
                if (tls.isTls == true) {
                    return HostnameResult(
                        HostnameStatus.INCOMPLETE, null, null, null, tls, notHttp,
                    )
                }
                // Too few bytes to rule TLS in or out; HTTP may still match.
            }
            TlsSniStatus.NOT_TLS -> Unit
        }

        val http = extractHttpHost(payload, offset, length)
        return when (http.status) {
            HttpHostStatus.HOST_FOUND -> HostnameResult(
                HostnameStatus.FOUND, http.host, http.port,
                HostnameSource.HTTP_HOST, tls, http,
            )
            HttpHostStatus.INCOMPLETE -> HostnameResult(
                HostnameStatus.INCOMPLETE, null, null, null, tls, http,
            )
            HttpHostStatus.NO_HOST,
            HttpHostStatus.NOT_HTTP_REQUEST,
            -> HostnameResult(HostnameStatus.NO_HOSTNAME, null, null, null, tls, http)
            HttpHostStatus.MALFORMED -> HostnameResult(
                HostnameStatus.MALFORMED, null, null, null, tls, http,
            )
            HttpHostStatus.NOT_HTTP -> HostnameResult(
                if (tls.status == TlsSniStatus.INCOMPLETE) {
                    HostnameStatus.INCOMPLETE
                } else {
                    HostnameStatus.NOT_TLS_OR_HTTP
                },
                null, null, null, tls, http,
            )
        }
    }

    // ------------------------------------------------------------------
    // Shared helpers
    // ------------------------------------------------------------------

    private data class Authority(val host: String, val port: Int?)

    /** Parses "host", "host:port", "[ipv6]" or "[ipv6]:port"; null if invalid. */
    private fun parseAuthority(value: String): Authority? {
        val text = value.trim(' ', '\t')
        if (text.isEmpty() || text.any { it.code <= 0x20 || it.code == 0x7F }) return null
        if (text.any { it == '/' || it == '?' || it == '#' || it == '@' }) return null

        if (text.startsWith('[')) {
            val close = text.indexOf(']')
            if (close < 0) return null
            val address = Ipv6Address.parseOrNull(text.substring(1, close)) ?: return null
            val rest = text.substring(close + 1)
            val port = when {
                rest.isEmpty() -> null
                rest.startsWith(':') -> parsePort(rest.substring(1)) ?: return null
                else -> return null
            }
            return Authority(address.toString(), port)
        }

        val colonCount = text.count { it == ':' }
        return when {
            colonCount == 0 -> normalizeHostname(text)?.let { Authority(it, null) }
            colonCount == 1 -> {
                val host = normalizeHostname(text.substringBefore(':')) ?: return null
                val port = parsePort(text.substringAfter(':')) ?: return null
                Authority(host, port)
            }
            else -> Ipv6Address.parseOrNull(text)?.let { Authority(it.toString(), null) }
        }
    }

    private fun parsePort(text: String): Int? {
        if (text.isEmpty() || text.length > 5 || text.any { it !in '0'..'9' }) return null
        val value = text.toInt()
        return if (value in 1..65_535) value else null
    }

    /**
     * Lowercases and validates a host name (or IPv4 literal), stripping one
     * trailing root dot. Returns null for anything that is not a plausible
     * DNS name. Underscores are tolerated for internal names.
     */
    private fun normalizeHostname(raw: String): String? {
        if (raw.isEmpty() || raw.length > 254) return null
        if (raw.any { it.code > 0x7E || it.code < 0x21 }) return null
        var host = asciiLowercase(raw)
        if (host.endsWith('.')) host = host.dropLast(1)
        if (host.isEmpty() || host.length > 253) return null
        if (host.all { it.isDigit() || it == '.' }) {
            return Ipv4Address.parseOrNull(host)?.toString()
        }
        for (label in host.split('.')) {
            if (label.isEmpty() || label.length > 63) return null
            if (label.first() == '-' || label.last() == '-') return null
            if (!label.all {
                    it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_'
                }
            ) {
                return null
            }
        }
        return host
    }

    private fun isHttpVersion(text: String): Boolean =
        text.length == 8 && text.startsWith("HTTP/") &&
            text[5].isDigit() && text[6] == '.' && text[7].isDigit()

    private fun isToken(text: String): Boolean {
        if (text.isEmpty()) return false
        return text.all { c ->
            c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' ||
                c in "!#\$%&'*+-.^_`|~"
        }
    }

    private fun asciiLowercase(text: String): String {
        val chars = text.toCharArray()
        for (i in chars.indices) {
            if (chars[i] in 'A'..'Z') chars[i] = chars[i] + 32
        }
        return String(chars)
    }

    private fun asciiUppercase(text: String): String {
        val chars = text.toCharArray()
        for (i in chars.indices) {
            if (chars[i] in 'a'..'z') chars[i] = chars[i] - 32
        }
        return String(chars)
    }

    private fun isValidRange(data: ByteArray, offset: Int, length: Int): Boolean =
        offset >= 0 && length >= 0 && offset <= data.size && length <= data.size - offset

    private fun indexOfByte(data: ByteArray, value: Byte, from: Int, until: Int): Int {
        var i = from
        while (i < until) {
            if (data[i] == value) return i
            i++
        }
        return -1
    }

    private fun readU16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    private fun readU32(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xFFL) shl 24) or
            ((data[offset + 1].toLong() and 0xFFL) shl 16) or
            ((data[offset + 2].toLong() and 0xFFL) shl 8) or
            (data[offset + 3].toLong() and 0xFFL)

    private fun writeU16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value ushr 8).toByte()
        data[offset + 1] = value.toByte()
    }

    private fun writeU32(data: ByteArray, offset: Int, value: Long) {
        data[offset] = (value ushr 24).toByte()
        data[offset + 1] = (value ushr 16).toByte()
        data[offset + 2] = (value ushr 8).toByte()
        data[offset + 3] = value.toByte()
    }
}
