package com.manul.lock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.app.admin.DevicePolicyManager
import android.os.UserManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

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
    // Human-readable cause, shown in the DNS log on screen so a block is
    // never unexplained (which list / rule / mode caused it).
    val reason: String = "",
)

internal object DnsFilterPolicy {
    const val PREF_MASTER = "dns_filter_master"
    // Full-traffic engine: route 0.0.0.0/0 + ::/0 through the tunnel and
    // proxy TCP/UDP in userspace, checking every connection (per-app mode,
    // DNS-learned domain, TLS SNI / HTTP Host) instead of DNS only.
    const val PREF_FULL_TRAFFIC = "dns_filter_full_traffic"
    const val PREF_STRICT_NETFREE = "dns_filter_strict_netfree"
    const val PREF_BLOCK_HOTSPOT = "dns_filter_block_hotspot"
    const val PREF_ALWAYS_ON = "dns_filter_always_on"
    const val PREF_BLACKLIST = "dns_filter_blacklist"
    const val PREF_WHITELIST = "dns_filter_whitelist"
    const val PREF_KEYWORDS = "dns_filter_keywords"
    const val PREF_LIST_UPDATED = "dns_filter_lists_updated"
    const val PREF_LIST_REFRESH_STATE = "dns_filter_lists_refresh_state"
    const val PREF_LIST_REFRESH_FAILED = "dns_filter_lists_refresh_failed"

    /**
     * Display-only domain counter for a category. Written once when a list
     * is downloaded/saved (see DnsFilterListWorker); the UI only reads this
     * stored number and never scans or counts the list itself.
     */
    fun listCountKey(categoryId: String) = "dns_filter_list_count_$categoryId"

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

    internal fun categoryBlocksDomain(category: Category, domain: String, rules: Set<String>): Boolean =
        matchedCategoryRule(category, domain, rules) != null

    /**
     * Returns the rule that blocks [domain], or null. Downloaded lists hold
     * tens/hundreds of thousands of already-normalized domains; scanning all
     * of them (normalizing each rule) for every single query was the main
     * reason browsing felt like a turtle. Instead probe the domain's own
     * suffixes in the set: O(labels) hash lookups per category.
     */
    internal fun matchedCategoryRule(category: Category, domain: String, rules: Set<String>): String? {
        if (category.id == "ads_trackers" && essentialConnectivityDomains.any { matchesDomain(domain, it) }) {
            return null
        }
        var suffix = domain
        while (true) {
            if (suffix in rules) return suffix
            val dot = suffix.indexOf('.')
            if (dot < 0) break
            suffix = suffix.substring(dot + 1)
            if (suffix.isEmpty()) break
        }
        // Small sets (bundled seeds / legacy preference lists) may contain
        // un-normalized rules such as "*.example.com"; keep the exact scan
        // for those only, where it is cheap.
        if (rules.size < SMALL_RULE_SET_LIMIT) {
            return rules.firstOrNull { matchesDomain(domain, it) }?.let(::normalizeDomain)
        }
        return null
    }

    private const val SMALL_RULE_SET_LIMIT = 1_000

    fun appMode(preferences: android.content.SharedPreferences, packageName: String): DnsAppMode {
        val savedMode = preferences.getString(appModeKey(packageName), DnsAppMode.FILTERED.name)
        return DnsAppMode.entries.firstOrNull { it.name == savedMode } ?: DnsAppMode.FILTERED
    }

    fun appModeKey(packageName: String) = "dns_filter_app_mode_$packageName"
    fun appBlockedDomainsKey(packageName: String) = "dns_filter_app_domains_$packageName"

    fun domainsForCategory(preferences: android.content.SharedPreferences, category: Category): Set<String> =
        preferences.getStringSet(category.listKey, null)?.toSet() ?: category.domains

    /**
     * Immutable copy of every DNS preference the packet path needs. Reading
     * EncryptedSharedPreferences (decrypt + copy of each set) for every query
     * was another per-packet tax; the service refreshes this snapshot in the
     * background on a periodic tick / shortly after a preference change.
     */
    internal data class PolicySnapshot(
        val masterEnabled: Boolean,
        val fullTraffic: Boolean = false,
        val strictNetFree: Boolean,
        val safeSearch: Boolean,
        val blacklist: Set<String>,
        val whitelist: Set<String>,
        val keywords: List<String>,
        val enabledCategoryIds: Set<String>,
        val categoryFallbackDomains: Map<String, Set<String>>,
        val appModes: Map<String, DnsAppMode>,
        val appBlockedDomains: Map<String, Set<String>>,
    ) {
        val hasPerAppRules: Boolean
            get() = appBlockedDomains.values.any { it.isNotEmpty() } ||
                appModes.values.any { it != DnsAppMode.FILTERED }
    }

    internal fun snapshot(preferences: android.content.SharedPreferences): PolicySnapshot {
        val all = preferences.all
        fun bool(key: String) = all[key] as? Boolean ?: false
        fun stringSet(key: String): Set<String> =
            (all[key] as? Set<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
        val appModes = mutableMapOf<String, DnsAppMode>()
        val appBlocked = mutableMapOf<String, Set<String>>()
        for ((key, value) in all) {
            when {
                key.startsWith("dns_filter_app_mode_") -> {
                    val mode = DnsAppMode.entries.firstOrNull { it.name == value }
                    if (mode != null) appModes[key.removePrefix("dns_filter_app_mode_")] = mode
                }
                key.startsWith("dns_filter_app_domains_") -> {
                    val domains = (value as? Set<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
                    if (domains.isNotEmpty()) {
                        appBlocked[key.removePrefix("dns_filter_app_domains_")] = domains
                    }
                }
            }
        }
        return PolicySnapshot(
            masterEnabled = bool(PREF_MASTER),
            fullTraffic = bool(PREF_FULL_TRAFFIC),
            strictNetFree = bool(PREF_STRICT_NETFREE),
            safeSearch = bool("dns_filter_safe_search"),
            blacklist = stringSet(PREF_BLACKLIST),
            whitelist = stringSet(PREF_WHITELIST),
            keywords = stringSet(PREF_KEYWORDS).map { it.trim().lowercase() }.filter { it.isNotEmpty() },
            enabledCategoryIds = categories.filter { bool(it.preferenceKey) }.map { it.id }.toSet(),
            categoryFallbackDomains = categories.associate { category ->
                category.id to ((all[category.listKey] as? Set<*>)
                    ?.filterIsInstance<String>()?.toSet() ?: category.domains)
            },
            appModes = appModes,
            appBlockedDomains = appBlocked,
        )
    }

    fun evaluate(
        preferences: android.content.SharedPreferences,
        packageNames: List<String>,
        domain: String,
        netFreeDetected: Boolean?,
        activeBlocklists: Map<String, Set<String>>? = null,
    ): DnsDecision = evaluate(snapshot(preferences), packageNames, domain, netFreeDetected, activeBlocklists)

    fun evaluate(
        policy: PolicySnapshot,
        packageNames: List<String>,
        domain: String,
        // null = the periodic NetFree check has not reported yet for this
        // network. Unknown must never be treated as "not NetFree": doing so
        // answered NXDOMAIN ("IP address could not be found") for every
        // domain from VPN start / every network change until the HTTP check
        // finished, and forever if that check kept failing.
        netFreeDetected: Boolean?,
        activeBlocklists: Map<String, Set<String>>? = null,
    ): DnsDecision {
        val normalized = normalizeDomain(domain)
        val blockedApp = packageNames.firstOrNull { policy.appModes[it] == DnsAppMode.BLOCKED }
        if (blockedApp != null) {
            return DnsDecision(true, normalized, "חסום", "האפליקציה $blockedApp חסומה לגמרי בהגדרות DNS")
        }

        if (policy.strictNetFree && netFreeDetected == false) {
            return if (isNetFreeEndpoint(normalized)) {
                DnsDecision(false, normalized, "מותר", "מצב Strict: כתובת NetFree מוחרגת")
            } else {
                DnsDecision(true, normalized, "חסום", "מצב Strict פעיל ולא זוהתה רשת NetFree")
            }
        }

        val appModes = packageNames.map { policy.appModes[it] ?: DnsAppMode.FILTERED }
        if (!policy.masterEnabled ||
            (appModes.isNotEmpty() && appModes.all { it == DnsAppMode.EXCLUDED })
        ) {
            return DnsDecision(false, normalized, "נוטר", "הסינון כבוי או האפליקציה מוחרגת מהסינון")
        }

        for (packageName in packageNames) {
            val rule = policy.appBlockedDomains[packageName]
                ?.firstOrNull { matchesDomain(normalized, it) }
            if (rule != null) {
                return DnsDecision(
                    true, normalized, "חסום",
                    "דומיין חסום לאפליקציה $packageName (כלל: ${normalizeDomain(rule)})",
                )
            }
        }

        // Explicit user blocks take precedence over personal allow rules.
        policy.blacklist.firstOrNull { matchesDomain(normalized, it) }?.let { rule ->
            return DnsDecision(true, normalized, "חסום", "רשימה שחורה אישית (כלל: ${normalizeDomain(rule)})")
        }

        policy.whitelist.firstOrNull { matchesDomain(normalized, it) }?.let { rule ->
            return DnsDecision(false, normalized, "מותר", "רשימה לבנה אישית (כלל: ${normalizeDomain(rule)})")
        }

        policy.keywords.firstOrNull { normalized.contains(it) }?.let { keyword ->
            return DnsDecision(true, normalized, "חסום", "מילת מפתח חסומה: $keyword")
        }

        for (category in categories) {
            if (category.id !in policy.enabledCategoryIds) continue
            val rules = activeBlocklists?.get(category.id)
                ?: policy.categoryFallbackDomains[category.id]
                ?: category.domains
            val rule = matchedCategoryRule(category, normalized, rules)
            if (rule != null) {
                return DnsDecision(
                    true, normalized, "חסום",
                    "קטגוריית ${category.titleHe} (${category.titleEn}), כלל: $rule",
                )
            }
        }

        val forcedSearchDomain = if (policy.safeSearch) safeSearchTarget(normalized) else null
        return if (forcedSearchDomain != null) {
            DnsDecision(false, forcedSearchDomain, "מותר", "חיפוש בטוח כפוי אל $forcedSearchDomain")
        } else {
            DnsDecision(false, normalized, "מותר", "לא נמצא כלל חסימה")
        }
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

    fun nxDomain(query: ByteArray, question: DnsQuestion): ByteArray =
        VpnPacketCodec.dnsResponse(query, question.questionEnd, 3)

    private fun safeSearchTarget(domain: String): String? = when (domain) {
        "www.google.com", "google.com" -> "forcesafesearch.google.com"
        "www.youtube.com", "youtube.com", "m.youtube.com" -> "restrict.youtube.com"
        "www.bing.com", "bing.com" -> "strict.bing.com"
        else -> null
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)
}

class ManulVpnService : VpnService() {
    private inner class TunnelSession(
        val descriptor: ParcelFileDescriptor,
        val startId: Int,
        val fullTraffic: Boolean = false,
    ) {
        var trafficEngine: FullTrafficEngine? = null
        val active = AtomicBoolean(true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val permits = Semaphore(MAX_PENDING_QUERIES)
        val sockets = ConcurrentHashMap.newKeySet<DatagramSocket>()
        val writeLock = Any()
        val output = FileOutputStream(descriptor.fileDescriptor)
        val netFreeCheckRunning = AtomicBoolean(false)
        val networkRevision = AtomicLong()
        var networkCallback: ConnectivityManager.NetworkCallback? = null
        var physicalNetworkCallback: ConnectivityManager.NetworkCallback? = null
    }

    private data class Upstream(val network: Network?, val servers: List<InetAddress>)

    private data class CachedDnsResponse(val bytes: ByteArray, val expiresAtMillis: Long)

    private val networkLock = Any()
    private val dnsByNetwork = mutableMapOf<Network, List<InetAddress>>()
    @Volatile private var activeBlocklists: Map<String, Set<String>> = emptyMap()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val blocklistRevision = AtomicLong()
    private var startJob: Job? = null
    private var blocklistPreferences: android.content.SharedPreferences? = null
    private var blocklistPreferencesListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    @Volatile private var session: TunnelSession? = null
    @Volatile private var upstream = Upstream(null, emptyList())
    @Volatile private var lastNetFreeCheckMillis = 0L
    // null = not checked yet on this network (see DnsFilterPolicy.evaluate).
    @Volatile private var cachedNetFreeDetected: Boolean? = null
    @Volatile private var lastOwnerUidWarningMillis = 0L
    @Volatile private var lastCapacityWarningMillis = 0L
    @Volatile private var lastUpstreamWarningMillis = 0L

    // Background-refreshed policy/blocklist state. Nothing heavy (disk list
    // loading, encrypted-preference decryption, NetFree HTTP check) runs on
    // VPN opening or on the packet path; a periodic loop owns all of it.
    @Volatile private var policySnapshot: DnsFilterPolicy.PolicySnapshot? = null
    private val policyDirty = AtomicBoolean(true)
    private val policyRefreshRunning = AtomicBoolean(false)
    @Volatile private var lastPolicyRefreshMillis = 0L
    private val blocklistsDirty = AtomicBoolean(true)
    @Volatile private var lastBlocklistLoadMillis = 0L

    // Upstream answer cache + in-flight coalescing: a page load fires many
    // duplicate/near-duplicate queries; each one used to wait for its own
    // round trip to the resolver.
    private val responseCache = ConcurrentHashMap<String, CachedDnsResponse>()
    private val inFlightQueries = ConcurrentHashMap<String, CompletableDeferred<ByteArray?>>()
    private val uidPackagesCache = ConcurrentHashMap<Int, List<String>>()
    private val dnsLogThrottle = ConcurrentHashMap<String, Long>()
    // IP -> domain learned from DNS answers we forwarded. Lets the
    // full-traffic engine name a connection even before/without SNI
    // (e.g. an app connecting to a CDN address it resolved through us).
    private val ipDomainCache = ConcurrentHashMap<String, Pair<String, Long>>()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            startJob?.cancel()
            startJob = null
            stopFiltering()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification())
            val shouldReconfigure = intent?.action == ACTION_RECONFIGURE
            val alreadyRunning = session?.active?.get() == true
            if (shouldReconfigure || !alreadyRunning) {
                startJob?.cancel()
                startJob = serviceScope.launch {
                    try {
                        // Establish the tunnel immediately. Blocklists, the
                        // policy snapshot and the NetFree check are loaded by
                        // the periodic background loop, not at opening: with
                        // always-on VPN, delaying establish() behind a huge
                        // list load left the device with no DNS at all, and
                        // until the first load the bundled seed lists apply.
                        startFiltering(startId)
                    } catch (cancelled: CancellationException) {
                        // A newer start/reconfigure request owns the service now. Never let an
                        // obsolete job tear down the replacement tunnel.
                        throw cancelled
                    } catch (error: SecurityException) {
                        (application as ManulApplication).recordLog("ERROR", "Android דחה הפעלת VPN מקומי: ${error.message}")
                        stopFiltering()
                        stopSelf(startId)
                    } catch (error: IllegalStateException) {
                        (application as ManulApplication).recordLog("ERROR", "הפעלת VPN מקומי נכשלה: ${error.message}")
                        stopFiltering()
                        stopSelf(startId)
                    } catch (error: Exception) {
                        (application as ManulApplication).recordLog("ERROR", "הפעלת VPN מקומי נכשלה: ${error.message}")
                        stopFiltering()
                        stopSelf(startId)
                    }
                }
            }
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

    override fun onCreate() {
        super.onCreate()
        val preferences = (application as ManulApplication).securePreferences
        blocklistPreferences = preferences
        blocklistPreferencesListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            // Only mark dirty here. The periodic loop (and a throttled
            // background refresh from the packet path) applies changes, so
            // toggling switches never triggers a synchronous list reload.
            if (key == null || key.startsWith("dns_filter_")) {
                policyDirty.set(true)
                if (key == null || key.startsWith("dns_filter_category_") ||
                    key.startsWith("dns_filter_list_")
                ) {
                    blocklistsDirty.set(true)
                }
            }
        }.also(preferences::registerOnSharedPreferenceChangeListener)
    }

    private suspend fun reloadBlocklists(preferences: android.content.SharedPreferences) {
        blocklistsDirty.set(false)
        while (true) {
            val revision = blocklistRevision.incrementAndGet()
            val loaded = withContext(Dispatchers.IO) {
                DnsBlocklistStore.loadEnabled(this@ManulVpnService, preferences)
            }
            // A preference change may land while disk I/O is in flight; the
            // dirty flag (set by the listener) makes the next periodic tick
            // reload again instead of keeping a stale snapshot.
            if (blocklistRevision.get() == revision) {
                activeBlocklists = loaded
                lastBlocklistLoadMillis = System.currentTimeMillis()
                return
            }
        }
    }

    private suspend fun refreshPolicySnapshot(preferences: android.content.SharedPreferences) {
        if (!policyRefreshRunning.compareAndSet(false, true)) return
        try {
            policyDirty.set(false)
            policySnapshot = withContext(Dispatchers.IO) { DnsFilterPolicy.snapshot(preferences) }
        } finally {
            lastPolicyRefreshMillis = System.currentTimeMillis()
            policyRefreshRunning.set(false)
        }
    }

    /**
     * Periodic background maintenance, deliberately not run at opening:
     * first tick after [INITIAL_PERIODIC_DELAY_MILLIS], then every
     * [PERIODIC_INTERVAL_MILLIS] — NetFree check, policy snapshot refresh
     * when preferences changed, and blocklist reload when dirty or stale
     * (picks up the nightly list refresh without a VPN restart).
     */
    private fun startPeriodicMaintenance(current: TunnelSession) {
        current.scope.launch {
            delay(INITIAL_PERIODIC_DELAY_MILLIS)
            while (isActive && current.active.get()) {
                val preferences = (application as ManulApplication).securePreferences
                try {
                    if (policySnapshot == null || policyDirty.get()) {
                        refreshPolicySnapshot(preferences)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    (application as ManulApplication).recordLog(
                        "WARN", "רענון הגדרות DNS ברקע נכשל: ${error.message}",
                    )
                }
                launchNetFreeCheck(current)
                try {
                    if (blocklistsDirty.get() ||
                        System.currentTimeMillis() - lastBlocklistLoadMillis >= BLOCKLIST_RELOAD_INTERVAL_MILLIS
                    ) {
                        reloadBlocklists(preferences)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    (application as ManulApplication).recordLog(
                        "WARN", "טעינת רשימות DNS ברקע נכשלה, הרשימה הקודמת נשארת: ${error.message}",
                    )
                }
                delay(PERIODIC_INTERVAL_MILLIS)
            }
        }
    }

    override fun onDestroy() {
        blocklistPreferencesListener?.let { listener ->
            blocklistPreferences?.unregisterOnSharedPreferenceChangeListener(listener)
        }
        blocklistPreferencesListener = null
        blocklistPreferences = null
        activeBlocklists = emptyMap()
        policySnapshot = null
        responseCache.clear()
        inFlightQueries.clear()
        uidPackagesCache.clear()
        dnsLogThrottle.clear()
        ipDomainCache.clear()
        startJob?.cancel()
        startJob = null
        serviceScope.cancel()
        stopFiltering()
        super.onDestroy()
    }

    override fun onRevoke() {
        stopFiltering()
        super.onRevoke()
    }

    private fun startFiltering(startId: Int) {
        stopFiltering(removeNotification = false)
        val preferences = (application as ManulApplication).securePreferences
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            (application as ManulApplication).recordLog("WARN", "שיוך DNS לאפליקציות דורש Android 10 ומעלה; VPN מקומי נשאר זמין.")
        }
        val selectedUnderlyingNetworks = refreshUnderlyingNetworks()
        val snapshot = policySnapshot
        val fullTraffic = snapshot?.fullTraffic
            ?: preferences.getBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)
        val strictNetFree = snapshot?.strictNetFree
            ?: preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
        fun makeBuilder(withIpv6: Boolean): Builder {
            val builder = Builder()
                .setSession(if (fullTraffic) "Manul Full Traffic" else "Manul DNS")
                .setMtu(1500)
                .addAddress(TUN_ADDRESS, 32)
                .addDnsServer(DNS_ADDRESS)
            if (fullTraffic) {
                // Every packet enters the tunnel: TCP/UDP are proxied in
                // userspace by FullTrafficEngine and checked per connection
                // (app mode + domain), not only at DNS time. IPv6 included
                // so apps cannot walk around the filter on a v6 network.
                builder.addRoute("0.0.0.0", 0)
                if (withIpv6) {
                    builder.addAddress(TUN_ADDRESS_V6, 128)
                    builder.addDnsServer(DNS_ADDRESS_V6)
                    builder.addRoute("::", 0)
                }
            } else {
                builder.addRoute(DNS_ADDRESS, 32)
            }
            if (!strictNetFree) {
                // Prefer the background snapshot; only the very first start
                // (before the first periodic tick) scans encrypted preferences.
                val excludedPackages = snapshot?.appModes
                    ?.filterValues { it == DnsAppMode.EXCLUDED }?.keys
                    ?: preferences.all.keys
                        .filter { it.startsWith("dns_filter_app_mode_") }
                        .filter { preferences.getString(it, DnsAppMode.FILTERED.name) == DnsAppMode.EXCLUDED.name }
                        .map { it.removePrefix("dns_filter_app_mode_") }
                excludedPackages.forEach { packageName ->
                    try {
                        builder.addDisallowedApplication(packageName)
                    } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
                        (application as ManulApplication).recordLog("WARN", "דילוג על אפליקציה שאינה מותקנת: $packageName")
                    }
                }
            }
            return builder
        }
        // Some devices/networks reject an IPv6 tunnel; fall back to
        // IPv4-only full traffic instead of losing the VPN entirely.
        val descriptor = try {
            makeBuilder(withIpv6 = true).establish()
        } catch (error: Exception) {
            null
        } ?: if (fullTraffic) {
            (application as ManulApplication).recordLog(
                "WARN", "מנהרת IPv6 נדחתה; מנוע תנועה מלא ממשיך ב-IPv4 בלבד.",
            )
            makeBuilder(withIpv6 = false).establish()
        } else {
            null
        } ?: error("Android refused to establish the Local VPN.")

        val newSession = TunnelSession(descriptor, startId, fullTraffic)
        if (fullTraffic) {
            newSession.trafficEngine = FullTrafficEngine(
                scope = newSession.scope,
                writePacket = { packet -> writeRawPacket(newSession, packet) },
                protectSocket = { socket -> protect(socket) },
                protectDatagram = { socket -> protect(socket) },
                underlyingNetwork = { upstream.network },
                ownerPackages = { protocol, src, srcPort, dst, dstPort ->
                    connectionPackages(protocol, src, srcPort, dst, dstPort)
                },
                decide = { packages, domain -> decideTraffic(preferences, packages, domain) },
                appMode = { packages -> trafficAppMode(preferences, packages) },
                domainForIp = { ip -> domainForIp(ip) },
                handleDns = { payload, packages -> handleTunnelDns(newSession, payload, packages, preferences) },
                log = { pkg, domain, action ->
                    newSession.scope.launch { logDns(newSession, pkg, domain, action) }
                },
                isActive = { newSession.active.get() },
            )
        }
        synchronized(networkLock) { session = newSession }
        if (!setUnderlyingNetworks(selectedUnderlyingNetworks.takeIf { it.isNotEmpty() })) {
            (application as ManulApplication).recordLog("WARN", "Android did not accept the selected VPN underlay.")
        }
        Thread({ readPackets(newSession, preferences) }, "ManulDnsTunnel").apply {
            isDaemon = true
            start()
        }
        registerNetworkMonitor(newSession)
        refreshNetworkStatus(newSession, null)
        startPeriodicMaintenance(newSession)
    }

    private fun readPackets(current: TunnelSession, preferences: android.content.SharedPreferences) {
        val input = FileInputStream(current.descriptor.fileDescriptor)
        val buffer = ByteArray(65535)
        while (current.active.get()) {
            try {
                val length = input.read(buffer)
                if (length < 0) break
                if (length == 0) continue
                if (current.fullTraffic) {
                    // Copy: the read buffer is reused for the next packet
                    // while the engine processes this one asynchronously.
                    current.trafficEngine?.handlePacket(buffer.copyOf(length))
                    continue
                }
                val query = VpnPacketCodec.parseIpv4(buffer, length) ?: continue
                val question = DnsFilterPolicy.parseQuestion(query.dns, query.dns.size) ?: continue
                if (!current.permits.tryAcquire()) {
                    val now = System.currentTimeMillis()
                    if (now - lastCapacityWarningMillis >= NETFREE_CHECK_INTERVAL_MILLIS) {
                        lastCapacityWarningMillis = now
                        (application as ManulApplication).recordLog("WARN", "DNS forwarding capacity reached.")
                    }
                    writeResponse(current, query, VpnPacketCodec.dnsResponse(query.dns, question.questionEnd, 2))
                    current.scope.launch {
                        logDns(current, "—", question.domain, "שגיאת DNS — עומס שאילתות רגעי, לא חסימת מדיניות")
                    }
                    continue
                }
                current.scope.launch {
                    try {
                        processIpv4Packet(current, query, question, preferences)
                    } catch (error: RuntimeException) {
                        if (current.active.get()) {
                            (application as ManulApplication).recordLog("ERROR", "עיבוד חבילת DNS נכשל: ${error.message}")
                            writeResponse(current, query, VpnPacketCodec.dnsResponse(query.dns, question.questionEnd, 2))
                        }
                    } finally {
                        current.permits.release()
                    }
                }
            } catch (error: java.io.IOException) {
                if (current.active.get()) {
                    (application as ManulApplication).recordLog("ERROR", "קריאת חבילת DNS נכשלה: ${error.message}")
                }
                break
            } catch (error: RuntimeException) {
                (application as ManulApplication).recordLog("ERROR", "עיבוד חבילת DNS נכשל: ${error.message}")
            }
        }
        if (current.active.get()) {
            (application as ManulApplication).recordLog("ERROR", "DNS tunnel reader stopped unexpectedly.")
            stopSelf(current.startId)
        }
    }

    private suspend fun processIpv4Packet(
        current: TunnelSession,
        query: VpnDnsPacket,
        question: DnsQuestion,
        preferences: android.content.SharedPreferences,
    ) {
        val policy = policySnapshot
        // Per-app attribution is two IPC calls per query. Skip it entirely
        // when no per-app rule is configured (the common case); the log
        // then simply does not name an app.
        val packageNames = if (policy == null || policy.hasPerAppRules) {
            connectionPackages(
                InetAddress.getByAddress(query.source), query.sourcePort,
                InetAddress.getByAddress(query.destination), query.destinationPort,
            )
        } else {
            emptyList()
        }
        // Apply switch changes within seconds, in the background, without
        // ever blocking this packet on preference decryption.
        if ((policy == null || policyDirty.get()) &&
            System.currentTimeMillis() - lastPolicyRefreshMillis >= POLICY_REFRESH_THROTTLE_MILLIS
        ) {
            current.scope.launch {
                try {
                    refreshPolicySnapshot(preferences)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    (application as ManulApplication).recordLog(
                        "WARN", "רענון הגדרות DNS ברקע נכשל: ${error.message}",
                    )
                }
            }
        }
        val netFreeDetected = cachedNetFreeDetected
        val decision = if (policy != null) {
            DnsFilterPolicy.evaluate(policy, packageNames, question.domain, netFreeDetected, activeBlocklists)
        } else {
            DnsFilterPolicy.evaluate(preferences, packageNames, question.domain, netFreeDetected, activeBlocklists)
        }
        var logAction = "${decision.action} — ${decision.reason}"
        val dnsResponse = if (decision.blocked) {
            DnsFilterPolicy.nxDomain(query.dns, question)
        } else if (decision.forwardedDomain != question.domain) {
            VpnPacketCodec.safeSearchResponse(query.dns, question.questionEnd, question.qtype, decision.forwardedDomain) ?: run {
                (application as ManulApplication).recordLog("ERROR", "Unknown SafeSearch target: ${decision.forwardedDomain}")
                logAction = "שגיאת DNS — יעד חיפוש בטוח לא מוכר: ${decision.forwardedDomain}"
                VpnPacketCodec.dnsResponse(query.dns, question.questionEnd, 2)
            }
        } else {
            forwardDnsCached(current, query.dns, question, preferences, netFreeDetected) ?: run {
                // Distinct from a policy block, in the log and on screen.
                logAction = "שגיאת DNS — שרת ה-DNS לא הגיב בזמן (לא חסימת מדיניות)"
                VpnPacketCodec.dnsResponse(query.dns, question.questionEnd, 2)
            }
        }
        writeResponse(current, query, dnsResponse)
        // Logging is off the packet path (it used to hold a forwarding
        // permit during a Room insert) and repeats are throttled.
        val logPackage = packageNames.takeIf { it.isNotEmpty() }?.joinToString(",") ?: "—"
        current.scope.launch { logDns(current, logPackage, question.domain, logAction) }
    }

    /**
     * Cache + coalescing in front of [forwardDns]. Policy is evaluated
     * before this is called, so a cached answer can never bypass a block;
     * the cache is cleared whenever the underlying network changes.
     */
    private suspend fun forwardDnsCached(
        current: TunnelSession,
        query: ByteArray,
        question: DnsQuestion,
        preferences: android.content.SharedPreferences,
        netFreeDetected: Boolean?,
    ): ByteArray? {
        val qclass = VpnPacketCodec.readU16(query, question.questionEnd - 2)
        val strict = policySnapshot?.strictNetFree
            ?: preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
        val key = "${question.domain}|${question.qtype}|$qclass|strict=$strict|netfree=$netFreeDetected"
        responseCache[key]?.let { cached ->
            if (cached.expiresAtMillis > System.currentTimeMillis()) {
                return withTransactionId(cached.bytes, query)
            }
            responseCache.remove(key, cached)
        }
        val mine = CompletableDeferred<ByteArray?>()
        val existing = inFlightQueries.putIfAbsent(key, mine)
        if (existing != null) {
            val shared = withTimeoutOrNull(DNS_TIMEOUT_MILLIS + 1_000L) { existing.await() }
            return shared?.let { withTransactionId(it, query) }
        }
        try {
            val response = forwardDns(current, query, question, preferences, netFreeDetected)
            if (response != null) {
                cacheResponse(key, response, question)
                learnDnsAnswers(response, question)
            }
            mine.complete(response)
            return response
        } catch (error: Exception) {
            mine.complete(null)
            throw error
        } finally {
            inFlightQueries.remove(key, mine)
        }
    }

    private fun withTransactionId(response: ByteArray, query: ByteArray): ByteArray {
        val copy = response.copyOf()
        copy[0] = query[0]
        copy[1] = query[1]
        return copy
    }

    private fun cacheResponse(key: String, response: ByteArray, question: DnsQuestion) {
        val ttlSeconds = cacheTtlSeconds(response, question.questionEnd) ?: return
        if (responseCache.size >= MAX_CACHED_RESPONSES) responseCache.clear()
        responseCache[key] = CachedDnsResponse(
            response,
            System.currentTimeMillis() + ttlSeconds * 1_000L,
        )
    }

    /** Min answer TTL (capped), 30s for NXDOMAIN/NODATA, null = do not cache. */
    private fun cacheTtlSeconds(response: ByteArray, questionEnd: Int): Long? {
        if (response.size < questionEnd) return null
        val rcode = VpnPacketCodec.readU16(response, 2) and 0x000f
        val answerCount = VpnPacketCodec.readU16(response, 6)
        if (rcode == 3) return NEGATIVE_CACHE_SECONDS
        if (rcode != 0) return null
        if (answerCount == 0) return NEGATIVE_CACHE_SECONDS
        var index = questionEnd
        var minTtl = Long.MAX_VALUE
        repeat(answerCount) {
            index = skipDnsName(response, index) ?: return null
            if (index + 10 > response.size) return null
            val ttl = ((response[index + 4].toLong() and 0xff) shl 24) or
                ((response[index + 5].toLong() and 0xff) shl 16) or
                ((response[index + 6].toLong() and 0xff) shl 8) or
                (response[index + 7].toLong() and 0xff)
            val rdLength = VpnPacketCodec.readU16(response, index + 8)
            if (ttl < minTtl) minTtl = ttl
            index += 10 + rdLength
            if (index > response.size) return null
        }
        if (minTtl == Long.MAX_VALUE || minTtl <= 0L) return null
        return minTtl.coerceIn(MIN_CACHE_SECONDS, MAX_CACHE_SECONDS)
    }

    private fun skipDnsName(packet: ByteArray, start: Int): Int? {
        var index = start
        while (index < packet.size) {
            val length = packet[index].toInt() and 0xff
            if (length == 0) return index + 1
            if ((length and 0xc0) == 0xc0) return if (index + 2 <= packet.size) index + 2 else null
            if ((length and 0xc0) != 0) return null
            index += 1 + length
        }
        return null
    }

    private fun connectionPackages(
        source: InetAddress,
        sourcePort: Int,
        destination: InetAddress,
        destinationPort: Int,
    ): List<String> = connectionPackages(IP_UDP, source, sourcePort, destination, destinationPort)

    private fun connectionPackages(
        protocol: Int,
        source: InetAddress,
        sourcePort: Int,
        destination: InetAddress,
        destinationPort: Int,
    ): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return try {
            val uid = connectivity.getConnectionOwnerUid(
                protocol,
                InetSocketAddress(source, sourcePort),
                InetSocketAddress(destination, destinationPort),
            )
            if (uid < 0) {
                reportUnknownOwnerUid("לא ניתן לזהות את האפליקציה ששלחה בקשת DNS.")
                return emptyList()
            }
            uidPackagesCache[uid] ?: packageManager.getPackagesForUid(uid)?.toList().orEmpty().also {
                if (it.isEmpty()) {
                    reportUnknownOwnerUid("לא נמצאה אפליקציה עבור UID של בקשת DNS.")
                } else {
                    uidPackagesCache[uid] = it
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

    // NetFree state is refreshed only by the periodic background loop;
    // queries never trigger a check.

    private fun registerNetworkMonitor(current: TunnelSession) {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refreshNetworkStatus(current, network)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                refreshNetworkStatus(current, network, updatedNetwork = network, properties = linkProperties)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                refreshNetworkStatus(current, network)
            }

            override fun onLost(network: Network) {
                refreshNetworkStatus(current, null, network)
            }
        }
        try {
            connectivity.registerDefaultNetworkCallback(callback)
            current.networkCallback = callback
        } catch (error: RuntimeException) {
            (application as ManulApplication).recordLog("ERROR", "ניטור רשת NetFree נכשל: ${error.message}")
        }
        val physicalCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refreshPhysicalNetwork(current, network)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                refreshPhysicalNetwork(current, network, properties = linkProperties)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                refreshPhysicalNetwork(current, network, capabilities = networkCapabilities)
            }

            override fun onLost(network: Network) {
                refreshNetworkStatus(current, null, network)
            }
        }
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            connectivity.registerNetworkCallback(request, physicalCallback)
            current.physicalNetworkCallback = physicalCallback
        } catch (error: RuntimeException) {
            (application as ManulApplication).recordLog("ERROR", "Could not monitor physical networks: ${error.message}")
        }
    }

    private fun refreshPhysicalNetwork(
        current: TunnelSession,
        network: Network,
        properties: LinkProperties? = null,
        capabilities: NetworkCapabilities? = null,
    ) {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val selected = upstream.network
        val candidate = capabilities ?: connectivity.getNetworkCapabilities(network)
        val previous = selected?.let { connectivity.getNetworkCapabilities(it) }
        val preferWifi = candidate?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
            candidate.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            previous?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val preferred = network.takeIf { selected == null || selected == it || connectivity.activeNetwork == it || preferWifi }
        refreshNetworkStatus(current, preferred, updatedNetwork = network, properties = properties)
    }

    private fun refreshNetworkStatus(
        current: TunnelSession,
        activeNetwork: Network?,
        lost: Network? = null,
        updatedNetwork: Network? = null,
        properties: LinkProperties? = null,
    ) {
        synchronized(networkLock) {
            if (session !== current || !current.active.get()) return
            val previous = upstream
            val underlyingNetworks = refreshUnderlyingNetworks(activeNetwork, lost, updatedNetwork, properties)
            if (previous != upstream) {
                current.networkRevision.incrementAndGet()
                // Unknown until the next periodic check — not "not NetFree",
                // which used to NXDOMAIN everything after each network change.
                cachedNetFreeDetected = null
                lastNetFreeCheckMillis = 0
                responseCache.clear()
                synchronized(current.sockets) { current.sockets.forEach { it.close() } }
                updateHotspotRestriction(false)
                if (previous.network != upstream.network &&
                    !setUnderlyingNetworks(underlyingNetworks.takeIf { it.isNotEmpty() })
                ) {
                    (application as ManulApplication).recordLog("WARN", "Android did not accept the updated VPN underlay.")
                }
            }
        }
    }

    private fun launchNetFreeCheck(current: TunnelSession) {
        if (!current.active.get() || !current.netFreeCheckRunning.compareAndSet(false, true)) return
        current.scope.launch {
            val revision = current.networkRevision.get()
            try {
                val isNetFree = try {
                    NetFreeCertificateManager.checkNetworkStatus().connected == true
                } catch (error: SecurityException) {
                    (application as ManulApplication).recordLog("WARN", "בדיקת רשת NetFree נדחתה: ${error.message}")
                    false
                } catch (error: IllegalStateException) {
                    (application as ManulApplication).recordLog("WARN", "בדיקת רשת NetFree נכשלה: ${error.message}")
                    false
                }
                synchronized(networkLock) {
                    if (session === current && current.active.get() && revision == current.networkRevision.get()) {
                        cachedNetFreeDetected = isNetFree
                        lastNetFreeCheckMillis = System.currentTimeMillis()
                        updateHotspotRestriction(isNetFree)
                    }
                }
            } finally {
                // If the network changed mid-check the result was discarded;
                // the next periodic tick re-checks. No immediate retry burst.
                current.netFreeCheckRunning.set(false)
            }
        }
    }

    private fun refreshUnderlyingNetworks(
        activeNetwork: Network? = null,
        lost: Network? = null,
        updatedNetwork: Network? = null,
        properties: LinkProperties? = null,
    ): Array<Network> {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (lost != null) dnsByNetwork.remove(lost)
        if (updatedNetwork != null && properties != null) dnsByNetwork[updatedNetwork] = properties.dnsServers.toList()
        val defaultNetwork = activeNetwork ?: connectivity.activeNetwork
        // Validated networks first: picking an arbitrary first candidate
        // could select a network without working DNS while a good one exists.
        val candidates = connectivity.allNetworks.filter { network ->
            val capabilities = connectivity.getNetworkCapabilities(network) ?: return@filter false
            network != lost && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.sortedByDescending { network ->
            connectivity.getNetworkCapabilities(network)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }
        fun serversFor(network: Network): List<InetAddress> =
            dnsByNetwork[network]
                ?: connectivity.getLinkProperties(network)?.dnsServers?.toList().orEmpty()
        val dnsNetwork = defaultNetwork?.takeIf { it in candidates }
            ?: upstream.network?.takeIf { it in candidates }
            ?: candidates.firstOrNull { serversFor(it).isNotEmpty() }
            ?: candidates.firstOrNull()
        var servers = dnsNetwork?.let(::serversFor).orEmpty()
        if (servers.isEmpty() && dnsNetwork != null && dnsNetwork == upstream.network) {
            // LinkProperties can be briefly empty during a transition; keep
            // the last known servers instead of having nowhere to forward.
            servers = upstream.servers
        }
        upstream = Upstream(dnsNetwork, servers)
        return listOfNotNull(dnsNetwork).toTypedArray()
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
            SettingPolicyEnforcementManager.setHotspotRestriction(this, enabled = true, netFree = netFree)
        } catch (error: SecurityException) {
            (application as ManulApplication).recordLog("ERROR", "עדכון חסימת נקודה חמה נכשל: ${error.message}")
        } catch (error: IllegalStateException) {
            (application as ManulApplication).recordLog("ERROR", "עדכון חסימת נקודה חמה נכשל: ${error.message}")
        }
    }

    private fun forwardDns(
        current: TunnelSession,
        query: ByteArray,
        question: DnsQuestion,
        preferences: android.content.SharedPreferences,
        netFreeDetected: Boolean?,
    ): ByteArray? {
        val strict = policySnapshot?.strictNetFree
            ?: preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
        var selected = upstream
        // Strict, confirmed NetFree, or not-yet-checked: forward only to the
        // physical network's DNS, so an unknown state can neither block
        // everything nor bypass NetFree filtering via a public resolver.
        // Confirmed non-NetFree without strict mode uses fast public DNS.
        fun resolversFor(upstreamState: Upstream): List<InetAddress> =
            if (strict || netFreeDetected != false) {
                VpnPacketCodec.selectDnsResolvers(true, true, upstreamState.servers)
            } else {
                VpnPacketCodec.selectDnsResolvers(false, false, upstreamState.servers)
            }
        var resolvers = resolversFor(selected)
        if (resolvers.isEmpty() && (strict || netFreeDetected != false)) {
            // Physical DNS list may be momentarily empty after a network
            // transition; refresh once before giving up on this query.
            synchronized(networkLock) {
                if (session === current && current.active.get()) refreshUnderlyingNetworks()
            }
            selected = upstream
            resolvers = resolversFor(selected)
        }
        if (resolvers.isEmpty()) {
            if (strict) {
                reportUpstreamProblem("מצב Strict: אין שרת DNS פיזי זמין להעברה בטוחה")
                return null
            }
            // Fail open to public DNS rather than killing all browsing
            // because the physical server list is temporarily unknown.
            reportUpstreamProblem("אין שרת DNS פיזי ידוע; עובר זמנית ל-DNS ציבורי")
            resolvers = VpnPacketCodec.publicDnsResolvers()
        }
        val deadline = System.nanoTime() + DNS_TIMEOUT_MILLIS * 1_000_000L
        for ((index, resolver) in resolvers.withIndex()) {
            val remainingMillis = (deadline - System.nanoTime()) / 1_000_000L
            if (!current.active.get() || remainingMillis <= 0) break
            try {
                DatagramSocket().use { socket ->
                    synchronized(current.sockets) {
                        if (!current.active.get() || selected != upstream) return null
                        current.sockets.add(socket)
                    }
                    try {
                        if (!protect(socket)) throw java.io.IOException("Could not protect the upstream DNS socket.")
                        selected.network?.bindSocket(socket)
                        socket.connect(InetSocketAddress(resolver, DNS_PORT))
                        val budget = (deadline - System.nanoTime()) / 1_000_000L
                        if (budget <= 0) throw java.net.SocketTimeoutException("DNS deadline exceeded.")
                        // Short per-resolver cap: a dead first resolver must
                        // not hold the query (and the page) hostage; fail
                        // over to the next one quickly.
                        socket.soTimeout = minOf(
                            budget / (resolvers.size - index),
                            PER_RESOLVER_TIMEOUT_MILLIS,
                        ).toInt().coerceAtLeast(1)
                        socket.send(DatagramPacket(query, query.size))
                        val buffer = ByteArray(65535)
                        val response = DatagramPacket(buffer, buffer.size)
                        socket.receive(response)
                        val bytes = response.data.copyOfRange(response.offset, response.offset + response.length)
                        val returnedQuestion = DnsFilterPolicy.parseQuestion(bytes, bytes.size, allowResponse = true)
                        if (bytes.size !in 12..65507 || VpnPacketCodec.readU16(bytes, 0) != VpnPacketCodec.readU16(query, 0) ||
                            VpnPacketCodec.readU16(bytes, 2) and 0x8000 == 0 ||
                            returnedQuestion == null || returnedQuestion.domain != question.domain ||
                            returnedQuestion.qtype != question.qtype ||
                            VpnPacketCodec.readU16(bytes, returnedQuestion.questionEnd - 2) !=
                            VpnPacketCodec.readU16(query, question.questionEnd - 2)
                        ) throw java.io.IOException("Invalid upstream DNS response.")
                        return bytes
                    } finally {
                        synchronized(current.sockets) { current.sockets.remove(socket) }
                    }
                }
            } catch (error: java.io.IOException) {
                if (current.active.get()) {
                    reportUpstreamProblem("שרת DNS ${resolver.hostAddress} לא הגיב: ${error.message}")
                }
            }
        }
        return null
    }

    private fun reportUpstreamProblem(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastUpstreamWarningMillis >= PERIODIC_INTERVAL_MILLIS) {
            lastUpstreamWarningMillis = now
            (application as ManulApplication).recordLog("WARN", message)
        }
    }

    private suspend fun logDns(current: TunnelSession, packageName: String, domain: String, action: String) {
        if (!current.active.get()) return
        // Apps retry blocked/failed names aggressively; logging every retry
        // flooded Room and made the on-screen log unreadable. Keep the first
        // occurrence of each domain+outcome per throttle window.
        val throttleKey = "$domain|$action"
        val now = System.currentTimeMillis()
        val lastLogged = dnsLogThrottle[throttleKey]
        if (lastLogged != null && now - lastLogged < DNS_LOG_THROTTLE_MILLIS) return
        if (dnsLogThrottle.size >= MAX_CACHED_RESPONSES) dnsLogThrottle.clear()
        dnsLogThrottle[throttleKey] = now
        val app = application as ManulApplication
        try {
            app.database.dnsTrafficLogDao().insert(
                DnsTrafficLogEntity(
                    timestampMillis = System.currentTimeMillis(),
                    packageName = packageName,
                    domain = domain,
                    action = action,
                ),
            )
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            android.util.Log.e("ManulDnsTunnel", "Could not save DNS traffic log", error)
        }
    }


    // ---- Full-traffic engine glue ----

    private fun writeRawPacket(current: TunnelSession, packet: ByteArray) {
        synchronized(current.writeLock) {
            if (!current.active.get()) return
            try {
                current.output.write(packet)
            } catch (error: java.io.IOException) {
                if (current.active.get()) {
                    (application as ManulApplication).recordLog("ERROR", "כתיבת חבילת תנועה נכשלה: ${error.message}")
                }
            }
        }
    }

    private fun trafficAppMode(
        preferences: android.content.SharedPreferences,
        packages: List<String>,
    ): DnsAppMode {
        val policy = policySnapshot
        val modes = packages.map { pkg ->
            policy?.appModes?.get(pkg) ?: DnsFilterPolicy.appMode(preferences, pkg)
        }
        return when {
            modes.any { it == DnsAppMode.BLOCKED } -> DnsAppMode.BLOCKED
            modes.isNotEmpty() && modes.all { it == DnsAppMode.EXCLUDED } -> DnsAppMode.EXCLUDED
            else -> DnsAppMode.FILTERED
        }
    }

    /**
     * Policy for one full-traffic connection. [domain] is the SNI/HTTP
     * host or the DNS-learned name for the destination IP; null means the
     * name is not known yet, in which case only app-level and strict-mode
     * rules can block (the engine re-checks once SNI is seen).
     */
    private fun decideTraffic(
        preferences: android.content.SharedPreferences,
        packages: List<String>,
        domain: String?,
    ): DnsDecision {
        val policy = policySnapshot
        val netFreeDetected = cachedNetFreeDetected
        val strictEarly = policy?.strictNetFree
            ?: preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
        if (!strictEarly && trafficAppMode(preferences, packages) == DnsAppMode.EXCLUDED) {
            return DnsDecision(false, domain ?: "", "מותר", "האפליקציה פתוחה ללא סינון")
        }
        if (domain != null) {
            return if (policy != null) {
                DnsFilterPolicy.evaluate(policy, packages, domain, netFreeDetected, activeBlocklists)
            } else {
                DnsFilterPolicy.evaluate(preferences, packages, domain, netFreeDetected, activeBlocklists)
            }
        }
        if (trafficAppMode(preferences, packages) == DnsAppMode.BLOCKED) {
            return DnsDecision(true, "", "חסום", "האפליקציה חסומה לגמרי בהגדרות DNS")
        }
        val strict = policy?.strictNetFree
            ?: preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
        if (strict && netFreeDetected == false) {
            return DnsDecision(true, "", "חסום", "מצב Strict פעיל ולא זוהתה רשת NetFree")
        }
        return DnsDecision(false, "", "מותר", "דומיין החיבור עדיין לא ידוע")
    }

    private fun domainForIp(ip: InetAddress): String? {
        val key = ip.hostAddress ?: return null
        val entry = ipDomainCache[key] ?: return null
        if (entry.second <= System.currentTimeMillis()) {
            ipDomainCache.remove(key, entry)
            return null
        }
        return entry.first
    }

    private fun learnDnsAnswers(response: ByteArray, question: DnsQuestion) {
        try {
            val answerCount = VpnPacketCodec.readU16(response, 6)
            if (answerCount == 0) return
            var index = question.questionEnd
            repeat(answerCount) {
                index = skipDnsName(response, index) ?: return
                if (index + 10 > response.size) return
                val type = VpnPacketCodec.readU16(response, index)
                val ttl = ((response[index + 4].toLong() and 0xff) shl 24) or
                    ((response[index + 5].toLong() and 0xff) shl 16) or
                    ((response[index + 6].toLong() and 0xff) shl 8) or
                    (response[index + 7].toLong() and 0xff)
                val rdLength = VpnPacketCodec.readU16(response, index + 8)
                val rdata = index + 10
                if (rdata + rdLength > response.size) return
                if ((type == 1 && rdLength == 4) || (type == 28 && rdLength == 16)) {
                    val ip = InetAddress.getByAddress(response.copyOfRange(rdata, rdata + rdLength))
                    if (ipDomainCache.size >= MAX_CACHED_RESPONSES * 2) ipDomainCache.clear()
                    ipDomainCache[ip.hostAddress ?: return@repeat] =
                        question.domain to System.currentTimeMillis() +
                        ttl.coerceIn(MIN_CACHE_SECONDS, MAX_CACHE_SECONDS) * 1_000L
                }
                index = rdata + rdLength
            }
        } catch (error: Exception) {
            // Learning is best-effort; never break DNS forwarding for it.
        }
    }

    /**
     * DNS inside the full-traffic tunnel, to any resolver address: forced
     * through the same policy/cache as DNS-only mode, so direct-to-8.8.8.8
     * queries cannot walk around the filter.
     */
    private suspend fun handleTunnelDns(
        current: TunnelSession,
        payload: ByteArray,
        packages: List<String>,
        preferences: android.content.SharedPreferences,
    ): ByteArray? {
        val question = DnsFilterPolicy.parseQuestion(payload, payload.size) ?: return null
        val policy = policySnapshot
        val decision = if (policy != null) {
            DnsFilterPolicy.evaluate(policy, packages, question.domain, cachedNetFreeDetected, activeBlocklists)
        } else {
            DnsFilterPolicy.evaluate(preferences, packages, question.domain, cachedNetFreeDetected, activeBlocklists)
        }
        val response = when {
            decision.blocked -> DnsFilterPolicy.nxDomain(payload, question)
            decision.forwardedDomain != question.domain ->
                VpnPacketCodec.safeSearchResponse(payload, question.questionEnd, question.qtype, decision.forwardedDomain)
                    ?: VpnPacketCodec.dnsResponse(payload, question.questionEnd, 2)
            else -> forwardDnsCached(current, payload, question, preferences, cachedNetFreeDetected)
                ?: VpnPacketCodec.dnsResponse(payload, question.questionEnd, 2)
        }
        val logPackage = packages.takeIf { it.isNotEmpty() }?.joinToString(",") ?: "—"
        current.scope.launch {
            logDns(current, logPackage, question.domain, "${decision.action} — ${decision.reason}")
        }
        return response
    }

    private fun writeResponse(current: TunnelSession, query: VpnDnsPacket, dns: ByteArray) {
        val packet = VpnPacketCodec.ipv4Response(query, dns)
        if (packet == null) {
            (application as ManulApplication).recordLog("ERROR", "DNS response exceeds the IPv4 packet limit.")
            return
        }
        synchronized(current.writeLock) {
            if (!current.active.get()) return
            try {
                current.output.write(packet)
            } catch (error: java.io.IOException) {
                if (current.active.get()) {
                    (application as ManulApplication).recordLog("ERROR", "כתיבת תשובת DNS נכשלה: ${error.message}")
                }
            }
        }
    }

    private fun stopFiltering(removeNotification: Boolean = true) {
        val current = synchronized(networkLock) {
            val old = session
            session = null
            old?.active?.set(false)
            cachedNetFreeDetected = null
            lastNetFreeCheckMillis = 0
            responseCache.clear()
            upstream = Upstream(null, emptyList())
            dnsByNetwork.clear()
            old
        }
        if (current != null) {
            listOfNotNull(current.networkCallback, current.physicalNetworkCallback).forEach {
                try {
                    (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it)
                } catch (error: IllegalArgumentException) {
                    (application as ManulApplication).recordLog("WARN", "Could not unregister VPN network callback: ${error.message}")
                }
            }
            current.trafficEngine?.close()
            current.trafficEngine = null
            current.scope.cancel()
            synchronized(current.sockets) { current.sockets.forEach { it.close() } }
            synchronized(current.writeLock) {
                try {
                    current.descriptor.close()
                } catch (error: java.io.IOException) {
                    (application as ManulApplication).recordLog("WARN", "Could not close VPN tunnel: ${error.message}")
                }
            }
        }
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

    companion object {
        const val ACTION_START = "com.manul.lock.action.START_DNS_VPN"
        const val ACTION_RECONFIGURE = "com.manul.lock.action.RECONFIGURE_DNS_VPN"
        const val ACTION_STOP = "com.manul.lock.action.STOP_DNS_VPN"
        private const val CHANNEL_ID = "manul_dns_filter"
        private const val NOTIFICATION_ID = 1110
        private const val TUN_ADDRESS = "10.111.222.2"
        private const val DNS_ADDRESS = "10.111.222.1"
        private const val TUN_ADDRESS_V6 = "fd00:111:222::2"
        private const val DNS_ADDRESS_V6 = "fd00:111:222::1"
        private const val DNS_PORT = 53
        private const val IP_UDP = 17
        // Was 32: a single page load bursts past that, and every excess
        // query got an instant SERVFAIL + retry storm. Cache/coalescing
        // keep the real upstream load far below this ceiling.
        private const val MAX_PENDING_QUERIES = 128
        private const val DNS_TIMEOUT_MILLIS = 1_600L
        private const val PER_RESOLVER_TIMEOUT_MILLIS = 700L
        private const val NETFREE_CHECK_INTERVAL_MILLIS = 60_000L
        private const val INITIAL_PERIODIC_DELAY_MILLIS = 15_000L
        private const val PERIODIC_INTERVAL_MILLIS = 60_000L
        private const val BLOCKLIST_RELOAD_INTERVAL_MILLIS = 30 * 60_000L
        private const val POLICY_REFRESH_THROTTLE_MILLIS = 3_000L
        private const val MAX_CACHED_RESPONSES = 2_048
        private const val MIN_CACHE_SECONDS = 5L
        private const val MAX_CACHE_SECONDS = 300L
        private const val NEGATIVE_CACHE_SECONDS = 30L
        private const val DNS_LOG_THROTTLE_MILLIS = 30_000L

    }
}
