package com.manul.lock

import android.net.Network
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Strict full-traffic local VPN engine (opt-in only).
 *
 * Default mode is split-tunnel DNS-only and this engine does not run at
 * all. With the strict preference on, the tunnel routes 0.0.0.0/0 and
 * ::/0 only for browsers, known risk apps and user-blocked/per-app-rule
 * apps (all apps when Strict NetFree is also on; see ManulVpnService),
 * so only those apps' packets enter here. TCP and UDP are proxied in
 * userspace through protected sockets bound to the physical network,
 * and every connection is checked before it is opened:
 *
 *  - per-app mode: BLOCKED (no internet at all), EXCLUDED (open; normally
 *    kept out of the tunnel entirely by addDisallowedApplication) and
 *    FILTERED (checked by domain);
 *  - the destination domain, learned from DNS answers this service
 *    forwarded and/or read from the TLS SNI / HTTP Host of the first bytes
 *    of the stream, evaluated with the same policy as DNS filtering
 *    (categories, blacklist/whitelist, keywords, per-app domains, strict
 *    NetFree). This is what catches content inside apps such as
 *    AliExpress, whose images come from the app's own CDN domains.
 *
 * Honest limits: encrypted payloads are never opened — blocking is by
 * connection domain, not by inspecting content. Only in this strict
 * mode ([strictBypassBlocking]) are QUIC (UDP/443), DNS-over-TLS (853),
 * DNS-over-TCP and known DoH endpoints refused for filtered apps, so
 * they fall back to paths where the domain is visible; default
 * split-tunnel mode blocks none of them. DNS is forced through the
 * filter on any resolver address. ICMP and fragmented packets are
 * dropped. This is a userspace proxy: it costs more CPU/battery than
 * DNS-only mode, which is why it is a separate opt-in switch, focused
 * on browsers/risk apps. No wake lock, no polling loops (socket
 * timeouts and ACK-signalled window waits instead), and no per-packet
 * or per-connection allowed-traffic logging — blocks/errors only.
 */
internal class FullTrafficEngine(
    private val scope: CoroutineScope,
    private val strictBypassBlocking: Boolean,
    private val writePacket: (ByteArray) -> Unit,
    private val protectSocket: (Socket) -> Boolean,
    private val protectDatagram: (DatagramSocket) -> Boolean,
    private val underlyingNetwork: () -> Network?,
    private val ownerPackages: (Int, InetAddress, Int, InetAddress, Int) -> List<String>,
    private val decide: (List<String>, String?) -> DnsDecision,
    private val appMode: (List<String>) -> DnsAppMode,
    private val domainForIp: (InetAddress) -> String?,
    private val handleDns: suspend (ByteArray, List<String>) -> ByteArray?,
    private val log: (String, String, String) -> Unit,
    private val isActive: () -> Boolean,
    // Selected system Private DNS host exemption from the strict
    // port-853 block (see ManulVpnService): without it, Android's
    // activation connectivity check and the system resolver cannot
    // reach the chosen host through the tunnel at all.
    private val allowDnsOverTls: (String?) -> Boolean = { false },
) {
    // IpAddress has value equals/hashCode; keying on it avoids building
    // two address strings for every packet on the hot path.
    private data class FlowKey(
        val protocol: Int,
        val source: TrafficPacketCodec.IpAddress,
        val sourcePort: Int,
        val destination: TrafficPacketCodec.IpAddress,
        val destinationPort: Int,
    )

    private val tcpFlows = ConcurrentHashMap<FlowKey, TcpFlow>()
    private val udpFlows = ConcurrentHashMap<FlowKey, UdpFlow>()
    private val closed = AtomicBoolean(false)
    private val random = SecureRandom()

    // Short-lived LRU+TTL decision cache: a page/app burst opens many
    // connections to the same domain; policy is re-read at most every
    // 30s per domain, and the cache evicts least-recently-used entries
    // instead of clearing wholesale when full.
    private val decisionCache = LruTtlCache<String, DnsDecision>(MAX_DECISION_CACHE)

    fun handlePacket(packet: ByteArray) {
        if (closed.get() || !isActive()) return
        val parsed = TrafficPacketCodec.parsePacket(packet, verifyChecksums = false) ?: return
        if (parsed.ip.isFragmented) return // no fragment reassembly; see limits
        when {
            parsed.tcp != null -> handleTcp(parsed)
            parsed.udp != null -> handleUdp(parsed)
            else -> Unit // ICMP and other protocols are dropped in full mode
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        tcpFlows.values.forEach { it.close(sendRst = false) }
        udpFlows.values.forEach { it.close() }
        tcpFlows.clear()
        udpFlows.clear()
        decisionCache.clear()
    }

    // ------------------------------------------------------------------ TCP

    private inner class TcpFlow(
        val key: FlowKey,
        val clientAddress: TrafficPacketCodec.IpAddress,
        val serverAddress: TrafficPacketCodec.IpAddress,
        val clientPort: Int,
        val serverPort: Int,
        val clientIsn: Long,
    ) {
        val mutex = Mutex()
        val serverIsn: Long = (random.nextInt().toLong() and 0xFFFF_FFFFL)
        var expectedClientSeq: Long = TrafficPacketCodec.tcpSequencePlus(clientIsn, 1)
        @Volatile var serverSeqNext: Long = TrafficPacketCodec.tcpSequencePlus(serverIsn, 1)
        @Volatile var ackedByClient: Long = serverSeqNext
        @Volatile var clientWindow: Long = 65535
        // Client's window-scale shift from its SYN (applied only because
        // our SYN-ACK offers scaling too). Without scaling the client
        // window is capped at 64KB, which throttled every download.
        var clientWindowScale: Int = 0
        // Per-flow packet queue: segments are processed strictly in
        // arrival order by one actor. Launching a coroutine per segment
        // on Dispatchers.IO reordered them, causing out-of-order
        // buffering, duplicate ACKs, retransmits and stalls.
        val inbox = Channel<TrafficPacketCodec.ParsedPacket>(Channel.UNLIMITED)
        // Signalled by onClientAck when the send window opens; replaces
        // the old delay(20) window polling in the upstream pump.
        @Volatile var windowSignal: CompletableDeferred<Unit>? = null
        var packages: List<String> = emptyList()
        var mode: DnsAppMode = DnsAppMode.FILTERED
        var domain: String? = null
        var decided: Boolean = false
        var upstream: Socket? = null
        var connecting: Boolean = false
        var clientFinSeen: Boolean = false
        var serverFinSent: Boolean = false
        val pendingClientData = ByteArrayOutputStream()
        val outOfOrder = sortedMapOf<Long, ByteArray>()
        // Sent-but-unacknowledged server segments, for retransmission.
        val unacked = ArrayDeque<Pair<Long, ByteArray>>()
        var duplicateAcks: Int = 0
        var segmentsSinceAck: Int = 0
        val lastActivityMillis = AtomicLong(System.currentTimeMillis())
        var connectTimer: Job? = null
        val flowClosed = AtomicBoolean(false)

        fun touch() = lastActivityMillis.set(System.currentTimeMillis())

        fun sendToClient(
            flags: TrafficPacketCodec.TcpFlags, seq: Long, ack: Long,
            payload: ByteArray = ByteArray(0),
            tcpOptions: List<TrafficPacketCodec.TcpOption> = emptyList(),
        ) {
            if (flowClosed.get()) return
            val packet = TrafficPacketCodec.buildTcpPacket(
                source = serverAddress,
                destination = clientAddress,
                sourcePort = serverPort,
                destinationPort = clientPort,
                sequenceNumber = seq,
                acknowledgementNumber = ack,
                flags = flags,
                windowSize = 65535,
                payload = payload,
                tcpOptions = tcpOptions,
            )
            writePacket(packet)
        }

        fun close(sendRst: Boolean) {
            if (!flowClosed.compareAndSet(false, true)) return
            connectTimer?.cancel()
            inbox.close()
            windowSignal?.complete(Unit)
            if (sendRst) {
                runCatching {
                    writePacket(
                        TrafficPacketCodec.buildTcpRst(
                            source = serverAddress,
                            destination = clientAddress,
                            sourcePort = serverPort,
                            destinationPort = clientPort,
                            sequenceNumber = serverSeqNext,
                            acknowledgementNumber = expectedClientSeq,
                        ),
                    )
                }
            }
            runCatching { upstream?.close() }
            tcpFlows.remove(key, this)
        }
    }

    private fun handleTcp(parsed: TrafficPacketCodec.ParsedPacket) {
        val tcp = parsed.tcp ?: return
        val key = FlowKey(
            TrafficPacketCodec.PROTOCOL_TCP,
            parsed.ip.source, tcp.sourcePort,
            parsed.ip.destination, tcp.destinationPort,
        )
        val existing = tcpFlows[key]
        if (existing == null) {
            if (!tcp.flags.syn || tcp.flags.ack) {
                // No state for this connection (e.g. engine restarted):
                // RST so the app retries cleanly instead of hanging.
                TrafficPacketCodec.buildTcpRstFor(parsed)?.let(writePacket)
                return
            }
            if (tcpFlows.size >= MAX_TCP_FLOWS) {
                TrafficPacketCodec.buildTcpRstFor(parsed)?.let(writePacket)
                return
            }
            val flow = TcpFlow(
                key, parsed.ip.source, parsed.ip.destination,
                tcp.sourcePort, tcp.destinationPort, tcp.sequenceNumber,
            )
            flow.clientWindowScale = (tcp.windowScale ?: 0).coerceIn(0, 14)
            flow.clientWindow = scaledWindow(flow, tcp.windowSize)
            val raced = tcpFlows.putIfAbsent(key, flow)
            if (raced != null) {
                raced.inbox.trySend(parsed)
                return
            }
            scope.launch(Dispatchers.IO) {
                initTcpFlow(flow, parsed)
                for (segment in flow.inbox) processTcpSegment(flow, segment)
            }
            return
        }
        existing.inbox.trySend(parsed)
    }

    private suspend fun initTcpFlow(flow: TcpFlow, syn: TrafficPacketCodec.ParsedPacket) {
        flow.mutex.withLock {
            flow.packages = ownerPackages(
                TrafficPacketCodec.PROTOCOL_TCP,
                flow.clientAddress.toInetAddress(), flow.clientPort,
                flow.serverAddress.toInetAddress(), flow.serverPort,
            )
            flow.mode = appMode(flow.packages)
            flow.domain = domainForIp(flow.serverAddress.toInetAddress())
            val decision = cachedDecide(flow.packages, flow.domain)
            if (strictBypassBlocking && flow.serverPort == DNS_PORT &&
                flow.mode == DnsAppMode.FILTERED
            ) {
                // Strict only: DNS-over-TCP to an arbitrary resolver would
                // bypass the forced DNS path; apps fall back to UDP DNS
                // through us.
                log(flow.packages.joinToString(",").ifEmpty { "—" }, flow.domain ?: "DNS/TCP",
                    "חסום — מצב Strict: DNS דרך TCP חסום (עברו ל-DNS רגיל דרך הסינון)")
                flow.close(sendRst = true)
                return
            }
            if (decision.blocked) {
                logBlocked(flow.packages, flow.domain, decision)
                flow.close(sendRst = true)
                return
            }
            if (strictBypassBlocking && flow.serverPort == DNS_OVER_TLS_PORT &&
                flow.mode == DnsAppMode.FILTERED && !allowDnsOverTls(flow.domain)
            ) {
                log(flow.packages.joinToString(",").ifEmpty { "—" }, flow.domain ?: "DoT",
                    "חסום — מצב Strict: DNS מוצפן (DoT/853) חסום")
                flow.close(sendRst = true)
                return
            }
            // Accept locally first; the upstream connection opens once the
            // first bytes reveal SNI/Host (or a short timer fires for
            // server-speaks-first protocols).
            flow.sendToClient(
                TrafficPacketCodec.TcpFlags.SYN_ACK,
                seq = flow.serverIsn,
                ack = flow.expectedClientSeq,
                tcpOptions = listOf(
                    TrafficPacketCodec.TcpOption.mss(MAX_SEGMENT_BYTES),
                    TrafficPacketCodec.TcpOption.windowScale(SERVER_WINDOW_SCALE),
                ),
            )
            flow.connectTimer = scope.launch {
                delay(SNI_WAIT_MILLIS)
                flow.mutex.withLock { maybeConnect(flow, force = true) }
            }
            val payload = syn.payloadBytes()
            if (payload.isNotEmpty()) acceptClientData(flow, syn.tcp!!.sequenceNumber + 1, payload)
        }
    }

    private suspend fun processTcpSegment(flow: TcpFlow, parsed: TrafficPacketCodec.ParsedPacket) {
        val tcp = parsed.tcp ?: return
        flow.touch()
        if (tcp.flags.rst) {
            flow.close(sendRst = false)
            return
        }
        flow.mutex.withLock {
            if (flow.flowClosed.get()) return
            if (tcp.flags.syn && !tcp.flags.ack) {
                // SYN retransmission: resend SYN-ACK.
                if (tcp.sequenceNumber == flow.clientIsn) {
                    flow.sendToClient(
                        TrafficPacketCodec.TcpFlags.SYN_ACK,
                        seq = flow.serverIsn,
                        ack = flow.expectedClientSeq,
                        tcpOptions = listOf(
                            TrafficPacketCodec.TcpOption.mss(MAX_SEGMENT_BYTES),
                            TrafficPacketCodec.TcpOption.windowScale(SERVER_WINDOW_SCALE),
                        ),
                    )
                }
                return
            }
            flow.clientWindow = scaledWindow(flow, tcp.windowSize)
            // A window update may arrive without the ACK advancing.
            flow.windowSignal?.complete(Unit)
            if (tcp.flags.ack) onClientAck(flow, tcp.acknowledgementNumber)
            val payload = parsed.payloadBytes()
            if (payload.isNotEmpty()) {
                acceptClientData(flow, tcp.sequenceNumber, payload)
            }
            if (tcp.flags.fin) {
                val finSeq = TrafficPacketCodec.tcpSequencePlus(tcp.sequenceNumber, payload.size.toLong())
                if (finSeq == flow.expectedClientSeq && !flow.clientFinSeen) {
                    flow.clientFinSeen = true
                    flow.expectedClientSeq = TrafficPacketCodec.tcpSequencePlus(flow.expectedClientSeq, 1)
                    sendAck(flow)
                    val socket = flow.upstream
                    if (socket != null) {
                        runCatching { socket.shutdownOutput() }
                    } else {
                        maybeConnect(flow, force = true)
                    }
                    if (flow.serverFinSent) flow.close(sendRst = false)
                }
            }
        }
    }

    /** In-order client bytes; buffers out-of-order segments briefly. */
    private suspend fun acceptClientData(flow: TcpFlow, seq: Long, payload: ByteArray) {
        var data = payload
        var dataSeq = seq
        // Trim bytes we already consumed (retransmission overlap).
        val already = seqDistance(dataSeq, flow.expectedClientSeq)
        if (already > 0) {
            if (already >= data.size) {
                sendAck(flow)
                return
            }
            data = data.copyOfRange(already.toInt(), data.size)
            dataSeq = flow.expectedClientSeq
        }
        if (dataSeq != flow.expectedClientSeq) {
            if (flow.outOfOrder.size < 32) flow.outOfOrder[dataSeq] = data
            sendAck(flow)
            return
        }
        var chunk: ByteArray? = data
        var deliveredBytes = 0
        while (chunk != null) {
            flow.expectedClientSeq =
                TrafficPacketCodec.tcpSequencePlus(flow.expectedClientSeq, chunk.size.toLong())
            deliveredBytes += chunk.size
            deliverClientBytes(flow, chunk)
            chunk = flow.outOfOrder.remove(flow.expectedClientSeq)
        }
        // Delayed ACK: one ACK per two segments instead of one per
        // segment halves ACK packets on uploads; a lone small request
        // is ACKed piggybacked on the upstream response (pump sends
        // ack=expectedClientSeq), and FIN/out-of-order still ACK at once.
        flow.segmentsSinceAck++
        if (flow.segmentsSinceAck >= 2 || deliveredBytes >= 2 * MAX_SEGMENT_BYTES) {
            flow.segmentsSinceAck = 0
            sendAck(flow)
        }
    }

    private suspend fun deliverClientBytes(flow: TcpFlow, chunk: ByteArray) {
        val socket = flow.upstream
        if (socket != null) {
            // Already on Dispatchers.IO (flow actor); socket streams are
            // unbuffered, so no per-chunk dispatch or flush is needed.
            runCatching { socket.getOutputStream().write(chunk) }
                .onFailure { flow.close(sendRst = true) }
            return
        }
        flow.pendingClientData.write(chunk)
        if (flow.pendingClientData.size() > MAX_PENDING_BYTES) {
            flow.close(sendRst = true)
            return
        }
        maybeConnect(flow, force = false)
    }

    /**
     * Decide by SNI/Host once visible, then open the upstream connection
     * and replay buffered bytes. [force] connects without a hostname
     * (timer / FIN / enough bytes buffered).
     */
    private suspend fun maybeConnect(flow: TcpFlow, force: Boolean) {
        if (flow.flowClosed.get() || flow.upstream != null || flow.connecting) return
        if (!flow.decided) {
            val buffered = flow.pendingClientData.toByteArray()
            val result = if (buffered.isEmpty()) null
            else TrafficPacketCodec.extractHostname(buffered)
            when {
                result?.hostname != null -> {
                    flow.domain = result.hostname
                    val decision = cachedDecide(flow.packages, flow.domain)
                    if (decision.blocked) {
                        logBlocked(flow.packages, flow.domain, decision)
                        flow.close(sendRst = true)
                        return
                    }
                    flow.decided = true
                    // Allowed connections are not logged (no per-packet /
                    // per-connection logging); blocks only.
                }
                result != null && result.needsMoreData && !force &&
                    buffered.size < MAX_SNI_BYTES -> return // wait for more bytes
                else -> {
                    // No hostname visible (no SNI / ECH / not TLS-HTTP), or
                    // forced: DNS-learned domain (if any) was already
                    // checked at SYN. Connect now — waiting for the timer
                    // added 350ms to every such connection.
                    flow.decided = true
                }
            }
        }
        flow.connecting = true
        flow.connectTimer?.cancel()
        scope.launch(Dispatchers.IO) {
            try {
                val socket = Socket()
                if (!protectSocket(socket)) {
                    socket.close()
                    flow.close(sendRst = true)
                    return@launch
                }
                runCatching { underlyingNetwork()?.bindSocket(socket) }
                socket.tcpNoDelay = true
                runCatching { socket.receiveBufferSize = SOCKET_BUFFER_BYTES }
                runCatching { socket.sendBufferSize = SOCKET_BUFFER_BYTES }
                // Idle expiry via blocking-read timeout in the pump; no
                // per-flow housekeeping polling loop.
                socket.soTimeout = TCP_IDLE_TIMEOUT_MILLIS.toInt()
                // Already on Dispatchers.IO; a withContext here was a
                // redundant dispatch on every connection.
                socket.connect(
                    InetSocketAddress(flow.serverAddress.toInetAddress(), flow.serverPort),
                    CONNECT_TIMEOUT_MILLIS,
                )
                // Replay buffered bytes before publishing the socket, so
                // later client bytes cannot overtake the ClientHello.
                while (true) {
                    val replay: ByteArray
                    flow.mutex.withLock {
                        if (flow.flowClosed.get()) {
                            runCatching { socket.close() }
                            return@launch
                        }
                        replay = flow.pendingClientData.toByteArray()
                        flow.pendingClientData.reset()
                        if (replay.isEmpty()) flow.upstream = socket
                    }
                    if (replay.isEmpty()) break
                    socket.getOutputStream().write(replay)
                    socket.getOutputStream().flush()
                }
                if (flow.clientFinSeen) runCatching { socket.shutdownOutput() }
                scope.launch(Dispatchers.IO) { pumpUpstreamToClient(flow, socket) }
            } catch (error: Exception) {
                flow.close(sendRst = true)
            } finally {
                flow.connecting = false
            }
        }
    }

    private suspend fun pumpUpstreamToClient(flow: TcpFlow, socket: Socket) {
        val buffer = ByteArray(65536)
        try {
            val input = socket.getInputStream()
            while (isActive() && !flow.flowClosed.get()) {
                val read = try {
                    input.read(buffer)
                } catch (timeout: java.net.SocketTimeoutException) {
                    // Blocking-read timeout (no polling): expire the flow
                    // only when the client has also been idle that long.
                    if (System.currentTimeMillis() - flow.lastActivityMillis.get() >
                        TCP_IDLE_TIMEOUT_MILLIS
                    ) {
                        break
                    }
                    continue
                }
                if (read < 0) break
                if (read == 0) continue
                flow.touch()
                var offset = 0
                while (offset < read) {
                    // Segments that fit the client window go out under
                    // one mutex hold (below), not one lock per segment;
                    // the window wait itself stays outside the lock so
                    // client ACKs can always be processed.
                    // Respect the client's advertised window, waiting on
                    // an ACK signal instead of polling with delay().
                    while (!flow.flowClosed.get() &&
                        seqDistance(flow.ackedByClient, flow.serverSeqNext) >= flow.clientWindow
                    ) {
                        val signal = CompletableDeferred<Unit>()
                        flow.windowSignal = signal
                        // Re-check after publishing the signal so an ACK
                        // that raced us cannot be missed.
                        if (flow.flowClosed.get() ||
                            seqDistance(flow.ackedByClient, flow.serverSeqNext) < flow.clientWindow
                        ) {
                            break
                        }
                        signal.await()
                    }
                    if (flow.flowClosed.get()) return
                    val allowance = flow.clientWindow -
                        seqDistance(flow.ackedByClient, flow.serverSeqNext)
                    if (allowance <= 0) continue
                    val burst = minOf(read - offset, allowance.toInt())
                    flow.mutex.withLock {
                        var sent = 0
                        while (sent < burst) {
                            val chunkSize = minOf(MAX_SEGMENT_BYTES, burst - sent)
                            val chunk = buffer.copyOfRange(offset + sent, offset + sent + chunkSize)
                            val seq = flow.serverSeqNext
                            flow.serverSeqNext =
                                TrafficPacketCodec.tcpSequencePlus(seq, chunk.size.toLong())
                            if (flow.unacked.size < 1024) flow.unacked.addLast(seq to chunk)
                            flow.sendToClient(
                                TrafficPacketCodec.TcpFlags.PSH_ACK,
                                seq = seq,
                                ack = flow.expectedClientSeq,
                                payload = chunk,
                            )
                            sent += chunkSize
                        }
                    }
                    offset += burst
                }
            }
        } catch (error: Exception) {
            // Upstream reset/closed: fall through to FIN/RST below.
        }
        flow.mutex.withLock {
            if (!flow.flowClosed.get() && !flow.serverFinSent) {
                flow.serverFinSent = true
                val seq = flow.serverSeqNext
                flow.serverSeqNext = TrafficPacketCodec.tcpSequencePlus(seq, 1)
                flow.sendToClient(
                    TrafficPacketCodec.TcpFlags.FIN_ACK,
                    seq = seq,
                    ack = flow.expectedClientSeq,
                )
            }
        }
        scope.launch {
            delay(FIN_CLOSE_DELAY_MILLIS)
            flow.close(sendRst = false)
        }
    }

    private fun scaledWindow(flow: TcpFlow, rawWindow: Int): Long =
        (rawWindow.toLong() shl flow.clientWindowScale).coerceAtLeast(8192L)

    private fun onClientAck(flow: TcpFlow, ack: Long) {
        if (seqDistance(flow.ackedByClient, ack) > 0 &&
            seqDistance(ack, flow.serverSeqNext) >= 0
        ) {
            flow.ackedByClient = ack
            flow.windowSignal?.complete(Unit)
            flow.duplicateAcks = 0
            while (flow.unacked.isNotEmpty()) {
                val (seq, data) = flow.unacked.first()
                val end = TrafficPacketCodec.tcpSequencePlus(seq, data.size.toLong())
                if (seqDistance(end, ack) >= 0) flow.unacked.removeFirst() else break
            }
        } else if (ack == flow.ackedByClient && flow.unacked.isNotEmpty()) {
            flow.duplicateAcks++
            if (flow.duplicateAcks >= 3) {
                flow.duplicateAcks = 0
                val (seq, data) = flow.unacked.first()
                flow.sendToClient(
                    TrafficPacketCodec.TcpFlags.PSH_ACK,
                    seq = seq,
                    ack = flow.expectedClientSeq,
                    payload = data,
                )
            }
        }
    }

    // No per-flow housekeeping polling: idle expiry is the upstream
    // socket's blocking-read timeout in the pump, and retransmission is
    // driven by duplicate ACKs (fast retransmit in onClientAck).

    private fun sendAck(flow: TcpFlow) {
        flow.sendToClient(
            TrafficPacketCodec.TcpFlags.ACK,
            seq = flow.serverSeqNext,
            ack = flow.expectedClientSeq,
        )
    }

    /** Signed distance from [from] to [to] in TCP sequence space. */
    private fun seqDistance(from: Long, to: Long): Long {
        val diff = (to - from) and 0xFFFF_FFFFL
        return if (diff >= 0x8000_0000L) diff - 0x1_0000_0000L else diff
    }

    // ------------------------------------------------------------------ UDP

    private inner class UdpFlow(
        val key: FlowKey,
        val clientAddress: TrafficPacketCodec.IpAddress,
        val serverAddress: TrafficPacketCodec.IpAddress,
        val clientPort: Int,
        val serverPort: Int,
        var packages: List<String>,
        var mode: DnsAppMode,
    ) {
        val mutex = Mutex()
        // In-order datagram queue, same reason as TcpFlow.inbox.
        val inbox = Channel<ByteArray>(Channel.UNLIMITED)
        var socket: DatagramSocket? = null
        val lastActivityMillis = AtomicLong(System.currentTimeMillis())
        val flowClosed = AtomicBoolean(false)

        fun close() {
            if (!flowClosed.compareAndSet(false, true)) return
            inbox.close()
            runCatching { socket?.close() }
            udpFlows.remove(key, this)
        }
    }

    private fun handleUdp(parsed: TrafficPacketCodec.ParsedPacket) {
        val udp = parsed.udp ?: return
        val key = FlowKey(
            TrafficPacketCodec.PROTOCOL_UDP,
            parsed.ip.source, udp.sourcePort,
            parsed.ip.destination, udp.destinationPort,
        )
        val payload = parsed.payloadBytes()
        if (udp.destinationPort == DNS_PORT) {
            // Stateless: storing a flow per DNS query would fill the flow
            // table with dead entries and start dropping queries.
            scope.launch {
                val packages = ownerPackages(
                    TrafficPacketCodec.PROTOCOL_UDP,
                    parsed.ip.source.toInetAddress(), udp.sourcePort,
                    parsed.ip.destination.toInetAddress(), udp.destinationPort,
                )
                val dnsDomain = DnsFilterPolicy.parseQuestion(payload, payload.size)?.domain
                if (appMode(packages) == DnsAppMode.BLOCKED &&
                    (dnsDomain == null || !DnsFilterPolicy.isPermanentAllowed(dnsDomain, packages))
                ) {
                    logBlocked(packages, dnsDomain, decide(packages, dnsDomain))
                    return@launch
                }
                val response = handleDns(payload, packages) ?: return@launch
                writePacket(
                    TrafficPacketCodec.buildUdpPacket(
                        source = parsed.ip.destination,
                        destination = parsed.ip.source,
                        sourcePort = udp.destinationPort,
                        destinationPort = udp.sourcePort,
                        payload = response,
                    ),
                )
            }
            return
        }
        val existing = udpFlows[key]
        if (existing != null) {
            existing.inbox.trySend(payload)
            return
        }
        if (udpFlows.size >= MAX_UDP_FLOWS) return
        // Insert synchronously so following datagrams queue in order
        // behind this one instead of racing the owner lookup.
        val flow = UdpFlow(
            key, parsed.ip.source, parsed.ip.destination,
            udp.sourcePort, udp.destinationPort, emptyList(), DnsAppMode.FILTERED,
        )
        val raced = udpFlows.putIfAbsent(key, flow)
        if (raced != null) {
            raced.inbox.trySend(payload)
            return
        }
        scope.launch(Dispatchers.IO) {
            flow.packages = ownerPackages(
                TrafficPacketCodec.PROTOCOL_UDP,
                parsed.ip.source.toInetAddress(), udp.sourcePort,
                parsed.ip.destination.toInetAddress(), udp.destinationPort,
            )
            flow.mode = appMode(flow.packages)
            val domain = domainForIp(parsed.ip.destination.toInetAddress())
            val mode = flow.mode
            when {
                mode == DnsAppMode.BLOCKED &&
                    (domain == null || !DnsFilterPolicy.isPermanentAllowed(domain, flow.packages)) -> {
                    logBlocked(flow.packages, domain, decide(flow.packages, domain))
                    TrafficPacketCodec.buildIcmpPortUnreachable(parsed)?.let(writePacket)
                    flow.close()
                    return@launch
                }
                strictBypassBlocking && udp.destinationPort == DNS_OVER_TLS_PORT &&
                    mode == DnsAppMode.FILTERED && !allowDnsOverTls(domain) -> {
                    log(
                        flow.packages.joinToString(",").ifEmpty { "—" }, domain ?: "DoT",
                        "חסום — מצב Strict: DNS מוצפן (DoT/853) חסום",
                    )
                    TrafficPacketCodec.buildIcmpPortUnreachable(parsed)?.let(writePacket)
                    flow.close()
                    return@launch
                }
                else -> {
                    // Domain decision first: a known blocked domain is
                    // refused on any port, QUIC included.
                    val decision = cachedDecide(flow.packages, domain)
                    when {
                        decision.blocked -> {
                            logBlocked(flow.packages, domain, decision)
                            TrafficPacketCodec.buildIcmpPortUnreachable(parsed)?.let(writePacket)
                            flow.close()
                            return@launch
                        }
                        strictBypassBlocking && udp.destinationPort == QUIC_PORT &&
                            mode == DnsAppMode.FILTERED &&
                            (domain == null || !DnsFilterPolicy.isPermanentAllowed(domain, flow.packages)) -> {
                            // Strict only: refuse QUIC so the app falls
                            // back to TCP, where the SNI domain check
                            // applies. ICMP port-unreachable makes the
                            // fallback immediate; silently dropping made
                            // apps wait out their QUIC timeout (seconds)
                            // on every connection — a main cause of the
                            // "VPN is a turtle" feel in shopping apps.
                            log(
                                flow.packages.joinToString(",").ifEmpty { "—" }, domain ?: "QUIC",
                                "חסום — מצב Strict: QUIC חסום לאפליקציה מסוננת כדי לאכוף בדיקת דומיין (מעבר ל-TCP)",
                            )
                            TrafficPacketCodec.buildIcmpPortUnreachable(parsed)?.let(writePacket)
                            flow.close()
                            return@launch
                        }
                    }
                }
            }
            processUdpDatagram(flow, payload)
            for (datagram in flow.inbox) processUdpDatagram(flow, datagram)
        }
    }

    private suspend fun processUdpDatagram(flow: UdpFlow, payload: ByteArray) {
        flow.lastActivityMillis.set(System.currentTimeMillis())
        if (flow.serverPort == DNS_PORT) {
            // Any resolver address: forced through DNS policy + cache.
            val response = handleDns(payload, flow.packages) ?: return
            writePacket(
                TrafficPacketCodec.buildUdpPacket(
                    source = flow.serverAddress,
                    destination = flow.clientAddress,
                    sourcePort = flow.serverPort,
                    destinationPort = flow.clientPort,
                    payload = response,
                ),
            )
            return
        }
        flow.mutex.withLock {
            if (flow.flowClosed.get()) return
            var socket = flow.socket
            if (socket == null) {
                socket = DatagramSocket()
                if (!protectDatagram(socket)) {
                    socket.close()
                    flow.close()
                    return
                }
                runCatching { underlyingNetwork()?.bindSocket(socket) }
                socket.soTimeout = UDP_SOCKET_TIMEOUT_MILLIS
                runCatching { socket.receiveBufferSize = SOCKET_BUFFER_BYTES }
                runCatching { socket.sendBufferSize = SOCKET_BUFFER_BYTES }
                runCatching {
                    socket.connect(
                        InetSocketAddress(flow.serverAddress.toInetAddress(), flow.serverPort),
                    )
                }.onFailure {
                    flow.close()
                    return
                }
                flow.socket = socket
                scope.launch(Dispatchers.IO) { pumpUdpResponses(flow, socket) }
            }
            runCatching { socket.send(DatagramPacket(payload, payload.size)) }
                .onFailure { flow.close() }
        }
    }

    private suspend fun pumpUdpResponses(flow: UdpFlow, socket: DatagramSocket) {
        val buffer = ByteArray(65535)
        val packet = DatagramPacket(buffer, buffer.size)
        while (isActive() && !flow.flowClosed.get()) {
            try {
                packet.setLength(buffer.size)
                socket.receive(packet)
                flow.lastActivityMillis.set(System.currentTimeMillis())
                val payload = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                writePacket(
                    TrafficPacketCodec.buildUdpPacket(
                        source = flow.serverAddress,
                        destination = flow.clientAddress,
                        sourcePort = flow.serverPort,
                        destinationPort = flow.clientPort,
                        payload = payload,
                    ),
                )
            } catch (error: java.net.SocketTimeoutException) {
                if (System.currentTimeMillis() - flow.lastActivityMillis.get() > UDP_IDLE_TIMEOUT_MILLIS) {
                    flow.close()
                    return
                }
            } catch (error: Exception) {
                flow.close()
                return
            }
        }
    }

    // -------------------------------------------------------------- helpers

    private fun cachedDecide(packages: List<String>, domain: String?): DnsDecision {
        if (domain == null) return decide(packages, null)
        val key = packages.joinToString(",") + "|" + domain
        decisionCache.get(key)?.let { return it }
        val decision = decide(packages, domain)
        decisionCache.put(key, decision, DECISION_CACHE_MILLIS)
        return decision
    }

    private fun logBlocked(packages: List<String>, domain: String?, decision: DnsDecision) {
        log(
            packages.joinToString(",").ifEmpty { "—" },
            domain ?: "—",
            "חסום (מנוע מלא Strict) — ${decision.reason}",
        )
    }

    private fun TrafficPacketCodec.IpAddress.toInetAddress(): InetAddress =
        InetAddress.getByAddress(bytes)

    private companion object {
        const val DNS_PORT = 53
        const val DNS_OVER_TLS_PORT = 853
        const val QUIC_PORT = 443
        const val MAX_TCP_FLOWS = 512
        const val MAX_UDP_FLOWS = 512
        const val MAX_SEGMENT_BYTES = 1440
        const val SERVER_WINDOW_SCALE = 4
        const val MAX_PENDING_BYTES = 64 * 1024
        const val MAX_SNI_BYTES = 16 * 1024
        const val SNI_WAIT_MILLIS = 350L
        const val CONNECT_TIMEOUT_MILLIS = 5_000
        const val FIN_CLOSE_DELAY_MILLIS = 5_000L
        const val TCP_IDLE_TIMEOUT_MILLIS = 180_000L
        const val UDP_IDLE_TIMEOUT_MILLIS = 60_000L
        // Blocking-receive timeout = idle expiry; no polling loop.
        const val UDP_SOCKET_TIMEOUT_MILLIS = 60_000
        const val DECISION_CACHE_MILLIS = 30_000L
        const val MAX_DECISION_CACHE = 2_048
        const val SOCKET_BUFFER_BYTES = 256 * 1024
    }
}
