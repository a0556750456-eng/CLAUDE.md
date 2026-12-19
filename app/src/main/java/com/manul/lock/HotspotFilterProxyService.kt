package com.manul.lock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.Semaphore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Hotspot filtering fallback.
 *
 * Android never routes tethered (hotspot/USB/Bluetooth) client traffic
 * through a VpnService tunnel — not for a regular app and not for a
 * Device Owner either; there is no API for it, and an unprivileged app
 * also cannot bind UDP/TCP port 53 to answer the clients' DNS itself.
 * The only rootless way to filter hotspot clients is an explicit proxy:
 * this service runs a filtering HTTP proxy on the phone, and a connected
 * device that is configured to use it (Wi-Fi proxy settings: this
 * phone's hotspot address + [PORT]) gets exactly the regular Manul
 * blocks — enabled categories, personal blacklist/whitelist, keywords
 * and Strict NetFree — evaluated by the same [DnsFilterPolicy].
 *
 * Honest limits: only traffic that goes through the proxy is filtered.
 * Apps on the client that ignore the system proxy, direct-IP
 * connections and QUIC/UDP bypass it, exactly like every rootless
 * hotspot-sharing proxy. Turning the toggle off stops the service and
 * restores the previous state completely (nothing on the phone itself
 * is changed; the client just stops using the proxy).
 */
internal enum class HotspotProxyRunState { OFF, STARTING, RUNNING, FAILED }

internal data class HotspotProxyStatus(
    val state: HotspotProxyRunState = HotspotProxyRunState.OFF,
    val detail: String = "",
)

internal class HotspotFilterProxyService : Service() {

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val clientPermits = Semaphore(MAX_CLIENTS)
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "manul-hotspot-proxy").apply { isDaemon = true }
    }
    // Policy reloads run on one thread in request order; a generation
    // counter additionally stops a slow older reload from overwriting a
    // newer snapshot when evaluate() reloads inline.
    private val reloadExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "manul-hotspot-policy").apply { isDaemon = true }
    }
    private val reloadGeneration = AtomicLong()
    private val reloadScheduler: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "manul-hotspot-debounce").apply { isDaemon = true }
        }
    @Volatile private var pendingReload: ScheduledFuture<*>? = null
    private val indexDirty = AtomicBoolean(true)
    // Every accepted client and upstream socket, so turning the toggle
    // off closes live connections too, not only the listening socket.
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()

    @Volatile
    private var policy: DnsFilterPolicy.PolicySnapshot? = null

    @Volatile
    private var blocklistIndex: DnsFilterPolicy.BlocklistIndex? = null

    @Volatile
    private var netFreeDetected: Boolean? = null

    @Volatile
    private var netFreeCheckedAtMillis: Long = 0L

    private var preferencesListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val preferences = (application as ManulApplication).securePreferences
        if (!preferences.getBoolean(DnsFilterPolicy.PREF_FILTER_HOTSPOT, false)) {
            publishStatus(HotspotProxyRunState.OFF)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification())
        } catch (error: Exception) {
            (application as ManulApplication).recordLog(
                "ERROR", "הפעלת פרוקסי סינון נקודה חמה נכשלה: ${error.message}",
            )
            publishStatus(HotspotProxyRunState.FAILED, error.message ?: "")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (running.compareAndSet(false, true)) {
            publishStatus(HotspotProxyRunState.STARTING)
            registerPreferencesListener(preferences)
            scheduleReload(preferences)
            executor.execute { acceptLoop(preferences) }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running.set(false)
        isRunning = false
        if (status.value.state != HotspotProxyRunState.FAILED) {
            publishStatus(HotspotProxyRunState.OFF)
        }
        // Close every live client/upstream connection, not just the
        // listener: established CONNECT tunnels must not keep flowing
        // unfiltered after the toggle is turned off.
        activeSockets.forEach { socket -> runCatching { socket.close() } }
        activeSockets.clear()
        preferencesListener?.let { listener ->
            runCatching {
                (application as ManulApplication).securePreferences
                    .unregisterOnSharedPreferenceChangeListener(listener)
            }
        }
        preferencesListener = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        pendingReload?.cancel(false)
        reloadScheduler.shutdownNow()
        reloadExecutor.shutdownNow()
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun registerPreferencesListener(preferences: SharedPreferences) {
        if (preferencesListener != null) return
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            // Only filtering inputs reload the policy, in order, on the
            // single reload thread; unrelated preference writes (logs,
            // UI state) must not queue full blocklist rebuilds.
            if (running.get() && (key == null || key.startsWith("dns_filter_"))) {
                // Only category/list changes need a blocklist index
                // rebuild; per-app/personal/keyword changes are policy
                // snapshot only. Debounced below either way.
                val rebuildIndex = key == null ||
                    key.startsWith("dns_filter_category_") ||
                    key.startsWith("dns_filter_list_")
                scheduleReload(preferences, rebuildIndex = rebuildIndex, debounce = true)
            }
        }
        preferencesListener = listener
        preferences.registerOnSharedPreferenceChangeListener(listener)
    }

    private fun scheduleReload(
        preferences: SharedPreferences,
        rebuildIndex: Boolean = true,
        debounce: Boolean = false,
    ) {
        if (rebuildIndex) indexDirty.set(true)
        val generation = reloadGeneration.incrementAndGet()
        // Coalesce bursts (the nightly worker writes many keys in one
        // commit) into one reload instead of one full index build each.
        pendingReload?.cancel(false)
        pendingReload = runCatching {
            reloadScheduler.schedule(
                {
                    runCatching {
                        reloadExecutor.execute { reloadPolicy(preferences, generation) }
                    }
                },
                if (debounce) RELOAD_DEBOUNCE_MILLIS else 0L,
                TimeUnit.MILLISECONDS,
            )
        }.getOrNull()
    }

    /** Same snapshot + downloaded-list index the VPN itself evaluates. */
    private fun reloadPolicy(
        preferences: SharedPreferences,
        generation: Long = reloadGeneration.incrementAndGet(),
    ) {
        // Superseded before it even started: skip the disk work whole.
        if (reloadGeneration.get() != generation) return
        try {
            // masterEnabled is forced on for the copy: the hotspot toggle
            // is its own opt-in, so the regular categories/blacklist/
            // keywords apply to hotspot clients even when the phone's
            // own DNS filtering master switch is off.
            val newPolicy = DnsFilterPolicy.snapshot(preferences)
                .copy(masterEnabled = true)
            val newIndex = if (indexDirty.get() || blocklistIndex == null) {
                val builder = DnsFilterPolicy.BlocklistIndex.Builder()
                DnsBlocklistStore.streamEnabled(this, preferences) { categoryId, domain ->
                    builder.add(categoryId, domain)
                }
                builder.build()
            } else {
                blocklistIndex
            }
            // A newer reload was requested while this one loaded: its
            // result wins, this stale snapshot is discarded whole.
            if (reloadGeneration.get() == generation) {
                policy = newPolicy
                blocklistIndex = newIndex
                if (reloadGeneration.get() == generation) indexDirty.set(false)
            }
        } catch (error: Exception) {
            (application as ManulApplication).recordLog(
                "ERROR", "טעינת מדיניות סינון נקודה חמה נכשלה: ${error.message}",
            )
        } catch (error: OutOfMemoryError) {
            // Keep the previous index; seed lists in the snapshot still apply.
            (application as ManulApplication).recordLog(
                "ERROR", "טעינת רשימות סינון נקודה חמה נכשלה מחוסר זיכרון.",
            )
        }
    }

    private fun acceptLoop(preferences: SharedPreferences) {
        val server = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(PORT))
            }
        } catch (error: Exception) {
            (application as ManulApplication).recordLog(
                "ERROR", "פרוקסי סינון נקודה חמה לא יכול להאזין בפורט $PORT: ${error.message}",
            )
            running.set(false)
            isRunning = false
            publishStatus(HotspotProxyRunState.FAILED, error.message ?: "bind failed")
            stopSelf()
            return
        }
        serverSocket = server
        isRunning = true
        publishStatus(HotspotProxyRunState.RUNNING)
        while (running.get()) {
            val client = try {
                server.accept()
            } catch (error: Exception) {
                if (running.get()) {
                    (application as ManulApplication).recordLog(
                        "ERROR", "פרוקסי סינון נקודה חמה נעצר: ${error.message}",
                    )
                    // Accept died while the toggle is on: report FAILED
                    // (never keep claiming RUNNING), drop live
                    // connections and stop instead of idling unfiltered.
                    running.set(false)
                    isRunning = false
                    publishStatus(HotspotProxyRunState.FAILED, error.message ?: "accept failed")
                    activeSockets.forEach { socket -> runCatching { socket.close() } }
                    activeSockets.clear()
                    stopSelf()
                }
                break
            }
            if (!isAllowedClient(client.inetAddress)) {
                // Never an open relay: only hotspot/LAN private clients.
                runCatching { client.close() }
                continue
            }
            if (!clientPermits.tryAcquire()) {
                runCatching { client.close() }
                continue
            }
            activeSockets += client
            executor.execute {
                try {
                    handleClient(client, preferences)
                } catch (error: Exception) {
                    // One broken client connection must not affect others.
                } finally {
                    clientPermits.release()
                    activeSockets -= client
                    runCatching { client.close() }
                }
            }
        }
    }

    /**
     * Private-address clients only, and when a tethering downstream
     * interface is present, only clients on its subnet — so turning
     * this on while joined to some other Wi-Fi does not expose a proxy
     * to that whole network.
     */
    private fun isAllowedClient(address: InetAddress?): Boolean {
        if (address == null || !address.isSiteLocalAddress) return false
        val downstream = cachedTetheringAddresses()
        if (downstream.isEmpty()) return true
        val clientBytes = address.address
        return downstream.any { local ->
            val localBytes = local.address
            localBytes.size == clientBytes.size &&
                localBytes.indices.take(3).all { localBytes[it] == clientBytes[it] }
        }
    }

    private fun handleClient(client: Socket, preferences: SharedPreferences) {
        client.soTimeout = CLIENT_TIMEOUT_MILLIS
        val input = BufferedInputStream(client.getInputStream())
        val output = BufferedOutputStream(client.getOutputStream())
        val headerBlock = readHeaderBlock(input) ?: return
        val lines = headerBlock.split("\r\n")
        val requestParts = lines.firstOrNull()?.split(" ") ?: return
        if (requestParts.size < 2) return
        val method = requestParts[0].uppercase()
        val target = requestParts[1]

        val hostPort: Pair<String, Int>
        val forwardedRequest: ByteArray?
        if (method == "CONNECT") {
            hostPort = parseHostPort(target, 443) ?: return
            forwardedRequest = null
        } else {
            // Plain HTTP through a proxy arrives in absolute form:
            // GET http://host[:port]/path HTTP/1.1
            val uri = runCatching { java.net.URI(target) }.getOrNull() ?: return
            val host = uri.host ?: return
            val port = if (uri.port > 0) uri.port else 80
            hostPort = host to port
            val path = buildString {
                append(uri.rawPath?.ifEmpty { "/" } ?: "/")
                uri.rawQuery?.let { append('?').append(it) }
            }
            val rewritten = buildString {
                append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                lines.drop(1).forEach { line ->
                    if (line.isNotEmpty() &&
                        !line.startsWith("Proxy-Connection:", ignoreCase = true) &&
                        !line.startsWith("Proxy-Authorization:", ignoreCase = true)
                    ) {
                        append(line).append("\r\n")
                    }
                }
                append("\r\n")
            }
            forwardedRequest = rewritten.toByteArray(Charsets.ISO_8859_1)
        }

        val (host, port) = hostPort
        val decision = evaluate(host, preferences)
        if (decision.blocked) {
            writeBlocked(output, host, decision.reason)
            return
        }

        val upstream = Socket()
        activeSockets += upstream
        try {
            upstream.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MILLIS)
            upstream.soTimeout = CLIENT_TIMEOUT_MILLIS
            val upstreamInput = BufferedInputStream(upstream.getInputStream())
            val upstreamOutput = BufferedOutputStream(upstream.getOutputStream())
            if (forwardedRequest == null) {
                output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                output.flush()
            } else {
                upstreamOutput.write(forwardedRequest)
                upstreamOutput.flush()
            }
            // Any bytes the client already pipelined after the headers.
            val pipelined = ByteArray(input.available())
            if (pipelined.isNotEmpty()) {
                val read = input.read(pipelined)
                if (read > 0) {
                    upstreamOutput.write(pipelined, 0, read)
                    upstreamOutput.flush()
                }
            }
            val pump = Thread {
                relay(upstreamInput, output)
                runCatching { client.shutdownOutput() }
            }
            pump.isDaemon = true
            pump.start()
            relay(input, upstreamOutput)
            runCatching { upstream.shutdownOutput() }
            pump.join(RELAY_JOIN_MILLIS)
        } finally {
            activeSockets -= upstream
            runCatching { upstream.close() }
        }
    }

    private fun evaluate(host: String, preferences: SharedPreferences): DnsDecision {
        val snapshot = policy ?: run {
            reloadPolicy(preferences)
            policy
        } ?: return DnsDecision(false, host, "מותר", "מדיניות סינון נקודה חמה עוד נטענת")
        // Strict NetFree needs a fresh-enough verdict; unknown (null)
        // must not block everything, exactly as in the VPN path.
        val netFree = if (snapshot.strictNetFree) refreshNetFreeIfStale() else null
        return DnsFilterPolicy.evaluate(
            snapshot,
            emptyList(),
            host,
            netFree,
            blocklistIndex,
        )
    }

    private fun refreshNetFreeIfStale(): Boolean? {
        val now = System.currentTimeMillis()
        if (now - netFreeCheckedAtMillis < NETFREE_CACHE_MILLIS) return netFreeDetected
        netFreeCheckedAtMillis = now
        netFreeDetected = runCatching {
            NetFreeCertificateManager.checkNetworkStatus().connected
        }.getOrNull()
        return netFreeDetected
    }

    private fun writeBlocked(output: OutputStream, host: String, reason: String) {
        val body = """
            <!doctype html><html lang="he" dir="rtl"><head><meta charset="utf-8">
            <title>נחסם על ידי מנעול</title></head><body>
            <h1>האתר נחסם על ידי מנעול</h1>
            <p>$host</p><p>$reason</p>
            </body></html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 403 Forbidden\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.ISO_8859_1))
        output.write(body)
        output.flush()
    }

    private fun readHeaderBlock(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        var matched = 0
        val terminator = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (buffer.size() < MAX_HEADER_BYTES) {
            val next = input.read()
            if (next < 0) return null
            buffer.write(next)
            matched = if (next.toByte() == terminator[matched]) matched + 1 else {
                if (next.toByte() == terminator[0]) 1 else 0
            }
            if (matched == terminator.size) {
                return buffer.toString(Charsets.ISO_8859_1.name())
            }
        }
        return null
    }

    private fun parseHostPort(target: String, defaultPort: Int): Pair<String, Int>? {
        val trimmed = target.trim()
        if (trimmed.isEmpty()) return null
        // IPv6 literal: [::1]:443
        if (trimmed.startsWith("[")) {
            val close = trimmed.indexOf(']')
            if (close < 0) return null
            val host = trimmed.substring(1, close)
            val port = trimmed.substring(close + 1).removePrefix(":").toIntOrNull() ?: defaultPort
            return host to port
        }
        val colon = trimmed.lastIndexOf(':')
        return if (colon > 0) {
            val port = trimmed.substring(colon + 1).toIntOrNull() ?: return null
            trimmed.substring(0, colon) to port
        } else {
            trimmed to defaultPort
        }
    }

    private fun relay(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(RELAY_BUFFER_BYTES)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                // Flush at burst end, not per chunk: flushing every
                // 16KB defeats buffering and wakes the radio per chunk.
                if (input.available() == 0) output.flush()
            }
        } catch (error: Exception) {
            // Peer closed/reset; the other direction ends on its own.
        }
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "סינון נקודה חמה",
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("מנעול — סינון נקודה חמה פעיל")
            .setContentText("מכשירים מחוברים שהוגדרו לפרוקסי מסוננים בחסימות הרגילות")
            .setOngoing(true)
            .build()
    }

    private fun publishStatus(state: HotspotProxyRunState, detail: String = "") {
        mutableStatus.value = HotspotProxyStatus(state, detail)
    }

    companion object {
        const val PORT = 18080
        private const val NOTIFICATION_ID = 1111
        private const val CHANNEL_ID = "manul_hotspot_filter"
        private const val MAX_CLIENTS = 64
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val RELAY_BUFFER_BYTES = 16 * 1024
        private const val CLIENT_TIMEOUT_MILLIS = 120_000
        private const val CONNECT_TIMEOUT_MILLIS = 10_000
        private const val RELAY_JOIN_MILLIS = 5_000L
        private const val NETFREE_CACHE_MILLIS = 60_000L
        private const val RELOAD_DEBOUNCE_MILLIS = 400L
        private const val TETHERING_CACHE_MILLIS = 30_000L

        @Volatile
        var isRunning: Boolean = false
            private set

        private val mutableStatus = MutableStateFlow(HotspotProxyStatus())

        /** Real proxy state (bind/accept included), not just the toggle. */
        val status: StateFlow<HotspotProxyStatus> = mutableStatus.asStateFlow()

        /** Start/stop to match the saved toggle. Safe to call repeatedly. */
        fun sync(context: Context) {
            val preferences = (context.applicationContext as? ManulApplication)
                ?.securePreferences ?: return
            val enabled = preferences.getBoolean(DnsFilterPolicy.PREF_FILTER_HOTSPOT, false)
            val intent = Intent(context, HotspotFilterProxyService::class.java)
            if (enabled) {
                mutableStatus.value = HotspotProxyStatus(HotspotProxyRunState.STARTING)
                runCatching { ContextCompat.startForegroundService(context, intent) }
                    .onFailure { error ->
                        mutableStatus.value = HotspotProxyStatus(
                            HotspotProxyRunState.FAILED, error.message ?: "",
                        )
                    }
            } else {
                runCatching { context.stopService(intent) }
                if (!isRunning) {
                    mutableStatus.value = HotspotProxyStatus(HotspotProxyRunState.OFF)
                }
            }
        }

        /**
         * Addresses a hotspot client should put in its Wi-Fi proxy
         * settings: the tethering downstream interface address when a
         * hotspot is up, otherwise this phone's private IPv4 addresses.
         */
        fun proxyAddresses(): List<String> {
            val downstream = tetheringAddresses().mapNotNull { it.hostAddress }
            if (downstream.isNotEmpty()) return downstream.distinct()
            return allPrivateIpv4Addresses().mapNotNull { it.hostAddress }.distinct()
        }

        @Volatile private var cachedTethering: List<Inet4Address> = emptyList()
        @Volatile private var cachedTetheringAtMillis: Long = 0L

        /** Accept-path cache: enumerating interfaces per connection is waste. */
        private fun cachedTetheringAddresses(): List<Inet4Address> {
            val now = System.currentTimeMillis()
            if (now - cachedTetheringAtMillis < TETHERING_CACHE_MILLIS) {
                return cachedTethering
            }
            cachedTethering = tetheringAddresses()
            cachedTetheringAtMillis = now
            return cachedTethering
        }

        private fun tetheringAddresses(): List<Inet4Address> =
            interfaceAddresses { name ->
                val lower = name.lowercase()
                listOf("ap", "softap", "swlan", "rndis", "usb", "bt-pan", "ncm")
                    .any { lower.startsWith(it) }
            }

        private fun allPrivateIpv4Addresses(): List<Inet4Address> =
            interfaceAddresses { true }

        private fun interfaceAddresses(nameMatches: (String) -> Boolean): List<Inet4Address> {
            val result = mutableListOf<Inet4Address>()
            val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }
                .getOrNull() ?: return result
            while (interfaces.hasMoreElements()) {
                val networkInterface = interfaces.nextElement()
                if (!runCatching { networkInterface.isUp }.getOrDefault(false)) continue
                if (runCatching { networkInterface.isLoopback }.getOrDefault(true)) continue
                if (!nameMatches(networkInterface.name ?: "")) continue
                val addresses = networkInterface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address && address.isSiteLocalAddress) {
                        result += address
                    }
                }
            }
            return result
        }
    }
}
