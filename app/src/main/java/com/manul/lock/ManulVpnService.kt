package com.manul.lock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.app.admin.DevicePolicyManager
import android.os.UserManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean

internal enum class DnsAppMode {
    FILTERED,
    EXCLUDED,
    BLOCKED,
}

internal data class DnsQuestion(
    val domain: String,
    val questionEnd: Int,
    val qtype: Int,
)

internal data class DnsDecision(
    val blocked: Boolean,
    val forwardedDomain: String,
    val action: String,
)

internal object DnsFilterPolicy {
    const val PREF_MASTER = "dns_filter_master"
    const val PREF_STRICT_NETFREE = "dns_filter_strict_netfree"
    const val PREF_BLOCK_HOTSPOT = "dns_filter_block_hotspot"
    const val PREF_ALWAYS_ON = "dns_filter_always_on"
    const val PREF_BLACKLIST = "dns_filter_blacklist"
    const val PREF_WHITELIST = "dns_filter_whitelist"
    const val PREF_KEYWORDS = "dns_filter_keywords"
    const val PREF_LIST_UPDATED = "dns_filter_lists_updated"

    data class Category(val id: String, val titleHe: String, val titleEn: String, val domains: Set<String>) {
        val preferenceKey: String get() = "dns_filter_category_$id"
        val listKey: String get() = "dns_filter_list_$id"
    }

    val categories = listOf(
        Category("nsfw", "תוכן למבוגרים", "NSFW", setOf("pornhub.com", "xvideos.com", "xnxx.com", "onlyfans.com")),
        Category("gambling", "הימורים", "Gambling", setOf("bet365.com", "888casino.com", "pokerstars.com")),
        Category("social_video", "רשתות חברתיות ווידאו", "Social / video", setOf("tiktok.com", "instagram.com", "snapchat.com", "youtube.com")),
        Category(
            "anti_bypass",
            "עקיפת סינון",
            "Anti-bypass",
            setOf(
                "dns.google", "cloudflare-dns.com", "mozilla.cloudflare-dns.com",
                "quad9.net", "dns.quad9.net", "dns.nextdns.io", "dns.adguard-dns.com",
                "doh.opendns.com", "doh.cleanbrowsing.org", "dns0.eu",
            ),
        ),
        Category("phishing_malware", "דיוג ותוכנות זדוניות", "Phishing / malware", setOf("testurlhaus.abuse.ch", "testsafebrowsing.appspot.com")),
        Category("ads_trackers", "פרסומות ומעקב", "Ads / trackers", setOf("doubleclick.net", "googlesyndication.com", "adservice.google.com")),
        Category("whatsapp_media", "מדיית WhatsApp", "WhatsApp media", setOf("mmg.whatsapp.net")),
    )

    private val essentialConnectivityDomains = setOf(
        "connectivitycheck.gstatic.com",
        "clients3.google.com",
        "googleapis.com",
        "lh3.googleusercontent.com",
    )

    internal fun categoryBlocksDomain(category: Category, domain: String, rules: Set<String>): Boolean {
        if (category.id == "ads_trackers" && essentialConnectivityDomains.any { matchesDomain(domain, it) }) {
            return false
        }
        return rules.any { matchesDomain(domain, it) }
    }

    fun appMode(preferences: android.content.SharedPreferences, packageName: String): DnsAppMode {
        val savedMode = preferences.getString(appModeKey(packageName), DnsAppMode.FILTERED.name)
        return DnsAppMode.entries.firstOrNull { it.name == savedMode } ?: DnsAppMode.FILTERED
    }

    fun appModeKey(packageName: String) = "dns_filter_app_mode_$packageName"
    fun appBlockedDomainsKey(packageName: String) = "dns_filter_app_domains_$packageName"

    fun domainsForCategory(preferences: android.content.SharedPreferences, category: Category): Set<String> =
        preferences.getStringSet(category.listKey, null)?.toSet() ?: category.domains

    fun evaluate(
        preferences: android.content.SharedPreferences,
        packageNames: List<String>,
        domain: String,
        netFreeDetected: Boolean,
    ): DnsDecision {
        val normalized = normalizeDomain(domain)
        if (essentialConnectivityDomains.any { matchesDomain(normalized, it) }) {
            return DnsDecision(false, normalized, "מותר")
        }
        val appModes = packageNames.map { appMode(preferences, it) }
        if (appModes.any { it == DnsAppMode.BLOCKED }) return DnsDecision(true, normalized, "חסום")

        if (preferences.getBoolean(PREF_STRICT_NETFREE, false) && !netFreeDetected) {
            return if (isNetFreeEndpoint(normalized)) {
                DnsDecision(false, normalized, "מותר")
            } else {
                DnsDecision(true, normalized, "חסום")
            }
        }

        if (!preferences.getBoolean(PREF_MASTER, false) ||
            (appModes.isNotEmpty() && appModes.all { it == DnsAppMode.EXCLUDED })
        ) {
            return DnsDecision(false, normalized, "נוטר")
        }

        if (packageNames.any { packageName ->
                preferences.getStringSet(appBlockedDomainsKey(packageName), emptySet()).orEmpty()
                    .any { matchesDomain(normalized, it) }
            }
        ) {
            return DnsDecision(true, normalized, "חסום")
        }

        val whitelist = preferences.getStringSet(PREF_WHITELIST, emptySet()).orEmpty()
        if (whitelist.any { matchesDomain(normalized, it) }) return DnsDecision(false, normalized, "מותר")

        val blacklist = preferences.getStringSet(PREF_BLACKLIST, emptySet()).orEmpty()
        if (blacklist.any { matchesDomain(normalized, it) }) return DnsDecision(true, normalized, "חסום")

        val keywords = preferences.getStringSet(PREF_KEYWORDS, emptySet()).orEmpty()
        if (keywords.any { it.isNotBlank() && normalized.contains(it.trim(), ignoreCase = true) }) {
            return DnsDecision(true, normalized, "חסום")
        }

        val enabledCategories = categories.filter { preferences.getBoolean(it.preferenceKey, false) }
        if (enabledCategories.any { category ->
                categoryBlocksDomain(category, normalized, domainsForCategory(preferences, category))
            }
        ) {
            return DnsDecision(true, normalized, "חסום")
        }

        val forcedSearchDomain = if (preferences.getBoolean("dns_filter_safe_search", false)) {
            safeSearchTarget(normalized)
        } else {
            null
        }
        return DnsDecision(false, forcedSearchDomain ?: normalized, "מותר")
    }

    fun normalizeDomain(value: String): String =
        value.trim().trimEnd('.').lowercase().removePrefix("*.").take(253)

    fun matchesDomain(domain: String, rule: String): Boolean {
        val normalizedRule = normalizeDomain(rule)
        return normalizedRule.isNotEmpty() &&
            (domain == normalizedRule || domain.endsWith(".$normalizedRule"))
    }

    fun isNetFreeEndpoint(domain: String): Boolean =
        matchesDomain(domain, "netfree.link") || matchesDomain(domain, "api.internal.netfree.link")

    fun parseQuestion(packet: ByteArray, length: Int, allowResponse: Boolean = false): DnsQuestion? {
        if (length < 17) return null
        val flags = readU16(packet, 2)
        if (!allowResponse && ((flags and 0x8000) != 0 || (flags and 0x7800) != 0)) return null
        val questionCount = readU16(packet, 4)
        if (questionCount != 1) return null
        var index = 12
        val labels = mutableListOf<String>()
        while (index < length) {
            val labelLength = packet[index++].toInt() and 0xff
            if (labelLength == 0) break
            if ((labelLength and 0xc0) != 0 || labelLength > 63 || index + labelLength > length) return null
            labels += packet.copyOfRange(index, index + labelLength).toString(Charsets.US_ASCII)
            index += labelLength
        }
        if (labels.isEmpty() || index + 4 > length) return null
        val qtype = readU16(packet, index)
        return DnsQuestion(labels.joinToString(".").lowercase(), index + 4, qtype)
    }

    fun responseName(query: ByteArray, length: Int, question: DnsQuestion, target: String): ByteArray? {
        val encoded = encodeName(target) ?: return null
        val nameStart = 12
        val nameEnd = question.questionEnd - 4
        if (nameEnd < nameStart || nameEnd > length) return null
        return query.copyOfRange(0, length).let { bytes ->
            val result = ByteArray(bytes.size + encoded.size - (nameEnd - nameStart))
            bytes.copyInto(result, 0, 0, nameStart)
            encoded.copyInto(result, nameStart)
            bytes.copyInto(result, nameStart + encoded.size, nameEnd, bytes.size)
            result
        }
    }

    fun restoreQuestionName(response: ByteArray, originalDomain: String): ByteArray? {
        val question = parseQuestion(response, response.size, allowResponse = true) ?: return null
        val encoded = encodeName(originalDomain) ?: return null
        val nameEnd = question.questionEnd - 4
        val result = ByteArray(response.size + encoded.size - (nameEnd - 12))
        response.copyInto(result, 0, 0, 12)
        encoded.copyInto(result, 12)
        response.copyInto(result, 12 + encoded.size, nameEnd, response.size)
        return result
    }

    fun nxDomain(query: ByteArray, question: DnsQuestion): ByteArray {
        val response = query.copyOf(question.questionEnd)
        val flags = readU16(response, 2)
        writeU16(response, 2, (flags and 0x7900) or 0x8083)
        writeU16(response, 6, 0)
        writeU16(response, 8, 0)
        writeU16(response, 10, 0)
        return response
    }

    private fun encodeName(domain: String): ByteArray? {
        val output = java.io.ByteArrayOutputStream()
        for (label in normalizeDomain(domain).split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            if (bytes.isEmpty() || bytes.size > 63) return null
            output.write(bytes.size)
            output.write(bytes)
        }
        output.write(0)
        return output.toByteArray()
    }

    private fun safeSearchTarget(domain: String): String? = when (domain) {
        "www.google.com", "google.com" -> "forcesafesearch.google.com"
        "www.youtube.com", "youtube.com", "m.youtube.com" -> "restrict.youtube.com"
        "www.bing.com", "bing.com" -> "strict.bing.com"
        else -> null
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)

    private fun writeU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 8).toByte()
        bytes[offset + 1] = value.toByte()
    }
}

class ManulVpnService : VpnService() {
    private var tunnel: ParcelFileDescriptor? = null
    private var packetThread: Thread? = null
    private val stopping = AtomicBoolean(false)
    private val netFreeCheckRunning = AtomicBoolean(false)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var upstreamDnsServers: List<InetAddress> = emptyList()
    @Volatile private var lastNetFreeCheckMillis = 0L
    @Volatile private var cachedNetFreeDetected = false
    @Volatile private var lastOwnerUidWarningMillis = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopFiltering()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification())
            startFiltering()
        } catch (error: SecurityException) {
            (application as ManulApplication).recordLog("ERROR", "Android דחה הפעלת VPN מקומי: ${error.message}")
            stopFiltering()
            stopSelf(startId)
        } catch (error: IllegalStateException) {
            (application as ManulApplication).recordLog("ERROR", "הפעלת VPN מקומי נכשלה: ${error.message}")
            stopFiltering()
            stopSelf(startId)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopFiltering()
        super.onDestroy()
    }

    private fun startFiltering() {
        stopFiltering(removeNotification = false)
        val preferences = (application as ManulApplication).securePreferences
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            (application as ManulApplication).recordLog("WARN", "שיוך DNS לאפליקציות דורש Android 10 ומעלה; VPN מקומי נשאר זמין.")
        }
        val selectedUnderlyingNetworks = refreshUnderlyingNetworks()
        val builder = Builder()
            .setSession("Manul DNS")
            .setMtu(1500)
            .addAddress(TUN_ADDRESS, 32)
            .addDnsServer(DNS_ADDRESS)
            .addRoute(DNS_ADDRESS, 32)

        if (!preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)) {
            preferences.all.keys
                .filter { it.startsWith("dns_filter_app_mode_") }
                .filter { preferences.getString(it, DnsAppMode.FILTERED.name) == DnsAppMode.EXCLUDED.name }
                .map { it.removePrefix("dns_filter_app_mode_") }
                .forEach { packageName ->
                    try {
                        builder.addDisallowedApplication(packageName)
                    } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
                        (application as ManulApplication).recordLog("WARN", "דילוג על אפליקציה שאינה מותקנת: $packageName")
                    }
                }
        }

        tunnel = builder.establish() ?: error("Android refused to establish the Local VPN.")
        if (!setUnderlyingNetworks(selectedUnderlyingNetworks.takeIf { it.isNotEmpty() })) {
            (application as ManulApplication).recordLog("WARN", "Android did not accept the selected VPN underlay.")
        }
        stopping.set(false)
        packetThread = Thread({ readPackets(preferences) }, "ManulDnsTunnel").apply {
            isDaemon = true
            start()
        }
        registerNetworkMonitor()
    }

    private fun readPackets(preferences: android.content.SharedPreferences) {
        val descriptor = tunnel ?: return
        val input = FileInputStream(descriptor.fileDescriptor)
        val output = FileOutputStream(descriptor.fileDescriptor)
        val buffer = ByteArray(32767)
        while (!stopping.get()) {
            try {
                val length = input.read(buffer)
                if (length <= 0) continue
                processIpv4Packet(buffer, length, output, preferences)
            } catch (error: java.io.IOException) {
                if (!stopping.get()) {
                    (application as ManulApplication).recordLog("ERROR", "קריאת חבילת DNS נכשלה: ${error.message}")
                }
                break
            } catch (error: RuntimeException) {
                (application as ManulApplication).recordLog("ERROR", "עיבוד חבילת DNS נכשל: ${error.message}")
            }
        }
    }

    private fun processIpv4Packet(
        packet: ByteArray,
        length: Int,
        output: FileOutputStream,
        preferences: android.content.SharedPreferences,
    ) {
        if (length < 28 ||
            ((packet[0].toInt() ushr 4) and 0x0f) != 4 ||
            (packet[9].toInt() and 0xff) != IP_UDP
        ) return
        val ipHeaderLength = (packet[0].toInt() and 0x0f) * 4
        if (ipHeaderLength < 20 || length < ipHeaderLength + 8) return
        val ipTotalLength = u16(packet, 2)
        if (ipTotalLength < ipHeaderLength + 8 || ipTotalLength > length) return
        if ((u16(packet, 6) and 0x3fff) != 0) return
        val sourcePort = u16(packet, ipHeaderLength)
        val destinationPort = u16(packet, ipHeaderLength + 2)
        if (destinationPort != DNS_PORT) return
        val udpLength = u16(packet, ipHeaderLength + 4)
        val dnsLength = udpLength - 8
        val dnsOffset = ipHeaderLength + 8
        if (dnsLength < 12 || dnsOffset + dnsLength > ipTotalLength) return
        val question = DnsFilterPolicy.parseQuestion(packet.copyOfRange(dnsOffset, dnsOffset + dnsLength), dnsLength) ?: return
        val sourceAddress = InetAddress.getByAddress(packet.copyOfRange(12, 16))
        val destinationAddress = InetAddress.getByAddress(packet.copyOfRange(16, 20))
        val packageNames = connectionPackages(sourceAddress, sourcePort, destinationAddress, destinationPort)
        val netFreeDetected = isNetFreeDetected()
        val decision = DnsFilterPolicy.evaluate(preferences, packageNames, question.domain, netFreeDetected)
        val dnsQuery = packet.copyOfRange(dnsOffset, dnsOffset + dnsLength)
        val dnsResponse = if (decision.blocked) {
            DnsFilterPolicy.nxDomain(dnsQuery, question)
        } else {
            val rewritten = if (decision.forwardedDomain != question.domain) {
                DnsFilterPolicy.responseName(dnsQuery, dnsLength, question, decision.forwardedDomain)
            } else {
                null
            }
            forwardDns(rewritten ?: dnsQuery, question.domain)
        }
        writeIpv4UdpResponse(
            output,
            sourceAddress,
            sourcePort,
            destinationAddress,
            destinationPort,
            dnsResponse ?: serverFailure(dnsQuery, question),
        )
        logDns(packageNames.takeIf { it.isNotEmpty() }?.joinToString(",") ?: "uid:unknown", question.domain, if (decision.blocked) "חסום" else decision.action)
    }

    private fun connectionPackages(
        source: InetAddress,
        sourcePort: Int,
        destination: InetAddress,
        destinationPort: Int,
    ): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return try {
            val uid = connectivity.getConnectionOwnerUid(
                IP_UDP,
                InetSocketAddress(source, sourcePort),
                InetSocketAddress(destination, destinationPort),
            )
            if (uid < 0) {
                reportUnknownOwnerUid("לא ניתן לזהות את האפליקציה ששלחה בקשת DNS.")
                return emptyList()
            }
            packageManager.getPackagesForUid(uid)?.toList().orEmpty().also {
                if (it.isEmpty()) {
                    reportUnknownOwnerUid("לא נמצאה אפליקציה עבור UID של בקשת DNS.")
                }
            }
        } catch (error: IllegalArgumentException) {
            reportUnknownOwnerUid("לא ניתן לשייך בקשת DNS לאפליקציה: ${error.message}")
            emptyList()
        } catch (error: SecurityException) {
            (application as ManulApplication).recordLog("ERROR", "אין הרשאה לזהות אפליקציית DNS: ${error.message}")
            emptyList()
        }
    }

    private fun reportUnknownOwnerUid(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastOwnerUidWarningMillis >= NETFREE_CHECK_INTERVAL_MILLIS) {
            lastOwnerUidWarningMillis = now
            (application as ManulApplication).recordLog("WARN", message)
        }
    }

    private fun isNetFreeDetected(): Boolean {
        val preferences = (application as ManulApplication).securePreferences
        val strict = preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
        val hotspotGuard = preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)
        if (!strict && !hotspotGuard) return false
        val now = System.currentTimeMillis()
        if (now - lastNetFreeCheckMillis >= NETFREE_CHECK_INTERVAL_MILLIS) {
            refreshNetworkStatus(null)
        }
        return cachedNetFreeDetected
    }

    private fun registerNetworkMonitor() {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                refreshNetworkStatus(network)
            }

            override fun onLost(network: android.net.Network) {
                cachedNetFreeDetected = false
                lastNetFreeCheckMillis = System.currentTimeMillis()
                updateHotspotRestriction(false)
                refreshNetworkStatus(null)
            }
        }
        try {
            connectivity.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (error: RuntimeException) {
            (application as ManulApplication).recordLog("ERROR", "ניטור רשת NetFree נכשל: ${error.message}")
        }
    }

    private fun refreshNetworkStatus(activeNetwork: android.net.Network?) {
        if (!netFreeCheckRunning.compareAndSet(false, true)) return
        Thread({
            try {
                val underlyingNetworks = refreshUnderlyingNetworks(activeNetwork)
                if (tunnel != null && !setUnderlyingNetworks(underlyingNetworks.takeIf { it.isNotEmpty() })) {
                    (application as ManulApplication).recordLog("WARN", "Android did not accept the updated VPN underlay.")
                }
                val isNetFree = try {
                    NetFreeCertificateManager.checkNetworkStatus().connected == true
                } catch (error: java.io.IOException) {
                    (application as ManulApplication).recordLog("WARN", "בדיקת רשת NetFree נכשלה: ${error.message}")
                    false
                } catch (error: SecurityException) {
                    (application as ManulApplication).recordLog("WARN", "בדיקת רשת NetFree נדחתה: ${error.message}")
                    false
                } catch (error: IllegalStateException) {
                    (application as ManulApplication).recordLog("WARN", "בדיקת רשת NetFree נכשלה: ${error.message}")
                    false
                }
                cachedNetFreeDetected = isNetFree
                updateHotspotRestriction(isNetFree)
            } catch (error: SecurityException) {
                (application as ManulApplication).recordLog("ERROR", "ניטור רשת NetFree נדחה: ${error.message}")
                cachedNetFreeDetected = false
                updateHotspotRestriction(false)
            } catch (error: IllegalArgumentException) {
                (application as ManulApplication).recordLog("ERROR", "ניטור רשת NetFree נכשל: ${error.message}")
                cachedNetFreeDetected = false
                updateHotspotRestriction(false)
            } catch (error: IllegalStateException) {
                (application as ManulApplication).recordLog("ERROR", "ניטור רשת NetFree נכשל: ${error.message}")
                cachedNetFreeDetected = false
                updateHotspotRestriction(false)
            } finally {
                lastNetFreeCheckMillis = System.currentTimeMillis()
                netFreeCheckRunning.set(false)
            }
        }, "ManulNetFreeCheck").apply { isDaemon = true; start() }
    }

    private fun refreshUnderlyingNetworks(activeNetwork: android.net.Network? = null): Array<android.net.Network> {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val preferredNetwork = activeNetwork ?: connectivity.activeNetwork
        val candidates = connectivity.allNetworks.filter { network ->
            val capabilities = connectivity.getNetworkCapabilities(network) ?: return@filter false
            !capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) &&
                capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.sortedByDescending { it == preferredNetwork }
        val dnsNetwork = preferredNetwork?.takeIf { it in candidates } ?: candidates.firstOrNull()
        upstreamDnsServers = dnsNetwork
            ?.let { connectivity.getLinkProperties(it)?.dnsServers.orEmpty() }
            .orEmpty()
            .filter { it.address.size == 4 }
            .distinctBy { it.hostAddress }
            .ifEmpty {
                listOf(
                    InetAddress.getByName("8.8.8.8"),
                    InetAddress.getByName("1.1.1.1"),
                )
            }
        return candidates.take(1).toTypedArray()
    }

    private fun updateHotspotRestriction(netFree: Boolean) {
        val preferences = (application as ManulApplication).securePreferences
        if (!preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)) return
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(packageName)) {
            (application as ManulApplication).recordLog("ERROR", "חסימת נקודה חמה מחוץ ל-NetFree דורשת Device Owner.")
            return
        }
        try {
            if (netFree) {
                dpm.clearUserRestriction(manulAdminComponent(this), UserManager.DISALLOW_CONFIG_TETHERING)
            } else {
                dpm.addUserRestriction(manulAdminComponent(this), UserManager.DISALLOW_CONFIG_TETHERING)
            }
        } catch (error: SecurityException) {
            (application as ManulApplication).recordLog("ERROR", "עדכון חסימת נקודה חמה נכשל: ${error.message}")
        } catch (error: IllegalStateException) {
            (application as ManulApplication).recordLog("ERROR", "עדכון חסימת נקודה חמה נכשל: ${error.message}")
        }
    }

    private fun forwardDns(query: ByteArray, originalDomain: String): ByteArray? {
        val resolvers = (upstreamDnsServers + listOf(
            InetAddress.getByName("8.8.8.8"),
            InetAddress.getByName("1.1.1.1"),
        )).distinctBy { it.hostAddress }
        for (resolver in resolvers) {
            try {
                DatagramSocket().use { socket ->
                    if (!protect(socket)) throw java.io.IOException("Could not protect the upstream DNS socket.")
                    socket.soTimeout = DNS_TIMEOUT_MILLIS
                    socket.send(DatagramPacket(query, query.size, resolver, DNS_PORT))
                    val buffer = ByteArray(4096)
                    val response = DatagramPacket(buffer, buffer.size)
                    socket.receive(response)
                    val bytes = response.data.copyOf(response.length)
                    return if (DnsFilterPolicy.parseQuestion(query, query.size)?.domain == originalDomain) {
                        bytes
                    } else {
                        DnsFilterPolicy.restoreQuestionName(bytes, originalDomain) ?: bytes
                    }
                }
            } catch (error: java.io.IOException) {
                (application as ManulApplication).recordLog("WARN", "שרת DNS ${resolver.hostAddress} לא הגיב: ${error.message}")
            }
        }
        return null
    }

    private fun logDns(packageName: String, domain: String, action: String) {
        val app = application as ManulApplication
        CoroutineScope(Dispatchers.IO).launch {
            app.database.dnsTrafficLogDao().insert(
                DnsTrafficLogEntity(
                    timestampMillis = System.currentTimeMillis(),
                    packageName = packageName,
                    domain = domain,
                    action = action,
                ),
            )
        }
    }

    private fun writeIpv4UdpResponse(
        output: FileOutputStream,
        source: InetAddress,
        sourcePort: Int,
        destination: InetAddress,
        destinationPort: Int,
        dns: ByteArray,
    ) {
        val packet = ByteArray(IP_HEADER_LENGTH + UDP_HEADER_LENGTH + dns.size)
        packet[0] = 0x45
        putU16(packet, 2, packet.size)
        packet[8] = 64
        packet[9] = IP_UDP.toByte()
        source.address.copyInto(packet, 12)
        destination.address.copyInto(packet, 16)
        putU16(packet, 10, checksum(packet, 0, IP_HEADER_LENGTH))
        putU16(packet, IP_HEADER_LENGTH, destinationPort)
        putU16(packet, IP_HEADER_LENGTH + 2, sourcePort)
        putU16(packet, IP_HEADER_LENGTH + 4, UDP_HEADER_LENGTH + dns.size)
        dns.copyInto(packet, IP_HEADER_LENGTH + UDP_HEADER_LENGTH)
        output.write(packet)
    }

    private fun serverFailure(query: ByteArray, question: DnsQuestion): ByteArray {
        val response = DnsFilterPolicy.nxDomain(query, question)
        val flags = ((response[2].toInt() and 0xff) shl 8) or (response[3].toInt() and 0xff)
        val newFlags = (flags and 0xfff0) or 2
        response[2] = (newFlags ushr 8).toByte()
        response[3] = newFlags.toByte()
        return response
    }

    private fun stopFiltering(removeNotification: Boolean = true) {
        stopping.set(true)
        try {
            (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).let { connectivity ->
                networkCallback?.let {
                    try {
                        connectivity.unregisterNetworkCallback(it)
                    } catch (_: IllegalArgumentException) {
                    }
                }
            }
        } catch (_: RuntimeException) {
        }
        networkCallback = null
        try {
            tunnel?.close()
        } catch (_: java.io.IOException) {
        }
        tunnel = null
        packetThread = null
        if (removeNotification) stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun notification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Manul Local VPN", NotificationManager.IMPORTANCE_LOW),
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("Manul Local VPN")
            .setContentText("Local VPN is active")
            .setOngoing(true)
            .build()
    }

    private fun u16(bytes: ByteArray, index: Int): Int =
        ((bytes[index].toInt() and 0xff) shl 8) or (bytes[index + 1].toInt() and 0xff)

    private fun putU16(bytes: ByteArray, index: Int, value: Int) {
        bytes[index] = (value ushr 8).toByte()
        bytes[index + 1] = value.toByte()
    }

    private fun checksum(bytes: ByteArray, start: Int, length: Int): Int {
        var sum = 0L
        var index = start
        while (index < start + length) {
            sum += ((bytes[index].toInt() and 0xff) shl 8).toLong()
            if (index + 1 < start + length) sum += (bytes[index + 1].toInt() and 0xff).toLong()
            index += 2
        }
        while ((sum ushr 16) != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }

    companion object {
        const val ACTION_START = "com.manul.lock.action.START_DNS_VPN"
        const val ACTION_STOP = "com.manul.lock.action.STOP_DNS_VPN"
        private const val CHANNEL_ID = "manul_dns_filter"
        private const val NOTIFICATION_ID = 1110
        private const val TUN_ADDRESS = "10.111.222.2"
        private const val DNS_ADDRESS = "10.111.222.1"
        private const val DNS_PORT = 53
        private const val IP_UDP = 17
        private const val IP_HEADER_LENGTH = 20
        private const val UDP_HEADER_LENGTH = 8
        private const val DNS_TIMEOUT_MILLIS = 2500
        private const val NETFREE_CHECK_INTERVAL_MILLIS = 60_000L
    }
}
