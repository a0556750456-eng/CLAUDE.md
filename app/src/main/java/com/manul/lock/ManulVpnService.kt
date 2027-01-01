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
import android.net.Uri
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

internal typealias ContentCategory = DnsFilterPolicy.Category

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

/**
 * Bounded access-order LRU cache with a per-entry TTL.
 *
 * Replaces the old ConcurrentHashMaps that were cleared wholesale when
 * full (every cached answer lost at once, then a re-query storm) and, for
 * UID/package and log-throttle entries, grew without bound or expiry.
 * All operations are short synchronized map touches; no background
 * expiry thread/polling — expired entries are dropped lazily on access
 * and the eldest entry is evicted on insert past [maxEntries].
 */
internal class LruTtlCache<K, V>(private val maxEntries: Int) {
    private class Entry<V>(val value: V, val expiresAtMillis: Long)

    private val entries = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(key: K): V? {
        val entry = entries[key] ?: return null
        if (entry.expiresAtMillis <= System.currentTimeMillis()) {
            entries.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V, ttlMillis: Long) {
        if (ttlMillis <= 0L) {
            entries.remove(key)
            return
        }
        entries[key] = Entry(value, System.currentTimeMillis() + ttlMillis)
    }

    @Synchronized
    fun remove(key: K) {
        entries.remove(key)
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size
}

internal object DnsFilterPolicy {
    const val PREF_MASTER = "dns_filter_master"
    // Strict full-traffic engine (opt-in, default off). Default mode is
    // split-tunnel: only the DNS server address is routed into the tunnel
    // and every other packet bypasses it untouched. With this on, the
    // tunnel routes 0.0.0.0/0 + ::/0 but ONLY for browsers, known
    // high-risk/content apps and apps the user explicitly blocked or gave
    // per-app domain rules (addAllowedApplication); all other apps bypass
    // the tunnel entirely, DNS included, so the userspace proxy cost is
    // paid only where DNS-only filtering is not enough. Exception: with
    // Strict NetFree also on, every app enters the tunnel (the strict
    // guarantee wins over the focus) and EXCLUDED apps are not bypassed.
    // QUIC / DoH / DNS-over-TLS (853) bypass blocking applies only in
    // this strict mode (or Strict NetFree), never in default split mode.
    const val PREF_FULL_TRAFFIC = "dns_filter_full_traffic"
    const val PREF_STRICT_NETFREE = "dns_filter_strict_netfree"
    const val PREF_BLOCK_HOTSPOT = "dns_filter_block_hotspot"
    // Filter hotspot clients with the regular blocks. Android never
    // routes tethered traffic through the VPN (Device Owner included),
    // so this runs the filtering proxy in HotspotFilterProxyService and
    // connected devices opt in through their Wi-Fi proxy settings.
    const val PREF_FILTER_HOTSPOT = "dns_filter_filter_hotspot"
    const val PREF_ALWAYS_ON = "dns_filter_always_on"
    const val PREF_BLACKLIST = "dns_filter_blacklist"
    const val PREF_WHITELIST = "dns_filter_whitelist"
    const val PREF_KEYWORDS = "dns_filter_keywords"
    const val PREF_LIST_UPDATED = "dns_filter_lists_updated"
    const val PREF_LIST_REFRESH_STATE = "dns_filter_lists_refresh_state"
    const val PREF_LIST_REFRESH_FAILED = "dns_filter_lists_refresh_failed"
    // User-selected DNS transport. Absent = keep the existing default:
    // Private DNS if Manul already enabled it, otherwise regular DNS.
    // Selecting a mode never changes the default for existing users.
    const val PREF_TRANSPORT_MODE = "dns_filter_transport_mode"

    enum class DnsTransportMode { REGULAR, PRIVATE_DOT, DOH_443 }

    fun transportMode(preferences: android.content.SharedPreferences): DnsTransportMode =
        transportModeFrom(
            preferences.getString(PREF_TRANSPORT_MODE, null),
            preferences.getBoolean(PrivateDnsManager.PREF_ENABLED, false),
        )

    fun transportModeFrom(stored: String?, privateDnsEnabled: Boolean): DnsTransportMode =
        // DOH_443 was removed as a user choice (it broke updates);
        // anyone who had it selected returns to regular DNS (53).
        when (stored) {
            DnsTransportMode.PRIVATE_DOT.name -> DnsTransportMode.PRIVATE_DOT
            DnsTransportMode.REGULAR.name -> DnsTransportMode.REGULAR
            else -> if (privateDnsEnabled) DnsTransportMode.PRIVATE_DOT
            else DnsTransportMode.REGULAR
        }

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
        // Ad blocking: reversible toggle (default off), HaGeZi pro.mini
        // list on refresh (DnsFilterListWorker), display-only counter.
        // The seed below blocks the best-known ad/tracker networks even
        // before the first list download; it is unioned into every
        // refreshed list, and essential-connectivity domains stay exempt
        // in BlocklistIndex.lookup.
        Category(
            "ads_trackers",
            "פרסומות ומעקב",
            "Ads / trackers",
            setOf(
                "doubleclick.net", "googlesyndication.com", "adservice.google.com",
                "googleadservices.com", "2mdn.net", "adnxs.com", "adsrvr.org",
                "amazon-adsystem.com", "criteo.com", "outbrain.com", "taboola.com",
                "scorecardresearch.com", "quantserve.com", "moatads.com",
                "adsafeprotected.com", "smartadserver.com", "rubiconproject.com",
                "pubmatic.com", "openx.net", "casalemedia.com", "adform.net",
                "bidswitch.net", "demdex.net", "bluekai.com", "eyeota.net",
                "connect.facebook.net", "analytics.twitter.com", "ads.twitter.com",
                "ads.linkedin.com", "bat.bing.com", "ads.yahoo.com",
            ),
        ),
        Category("whatsapp_media", "מדיית WhatsApp", "WhatsApp media", setOf("mmg.whatsapp.net")),
    )

    /**
     * Known browser packages for the strict full-traffic focus. The
     * service also resolves installed browsers dynamically (ACTION_VIEW /
     * BROWSABLE), so this list is a fallback for browsers that package
     * visibility hides from the intent query, not the only source.
     */
    val knownBrowserPackages = setOf(
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary",
        "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fennec_fdroid",
        "com.brave.browser", "com.brave.browser_beta",
        "com.opera.browser", "com.opera.mini.native", "com.opera.touch",
        "com.microsoft.emmx", "com.sec.android.app.sbrowser",
        "com.duckduckgo.mobile.android", "com.vivaldi.browser",
        "org.torproject.torbrowser", "com.kiwibrowser.browser",
        "com.yandex.browser", "com.ecosia.android", "org.cromite.cromite",
        "org.bromite.bromite", "com.mi.globalbrowser", "com.huawei.browser",
    )

    /**
     * Known high-risk / content-bearing apps for the strict focus: social,
     * video and shopping apps whose in-app CDN content DNS-only filtering
     * cannot see. Apps the user marks BLOCKED or gives per-app domain
     * rules are added to the focus dynamically, whatever they are.
     */
    val knownRiskPackages = setOf(
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
        "com.instagram.android", "com.google.android.youtube",
        "com.snapchat.android", "com.facebook.katana", "com.facebook.lite",
        "com.twitter.android", "com.x.android", "com.reddit.frontpage",
        "com.alibaba.aliexpresshd", "com.amazon.mShop.android.shopping",
        "com.ebay.mobile", "com.shein.android", "com.pinterest",
        // Messaging/voice apps are deliberately not in the default focus:
        // proxying their UDP calls would risk breaking them. The user can
        // still pull any of them in by blocking it or giving it rules.
    )

    /**
     * Well-known DNS-over-HTTPS endpoints. Blocked by name (DNS query or
     * TLS SNI / HTTP Host) only in strict mode — strict full-traffic or
     * Strict NetFree — so default split-tunnel browsing is never broken
     * by bypass blocking the user did not opt into. The user-enabled
     * anti_bypass category list still applies in any mode, as before.
     */
    val dohEndpointDomains = setOf(
        "dns.google", "dns.google.com", "cloudflare-dns.com",
        "mozilla.cloudflare-dns.com", "one.one.one.one", "quad9.net",
        "dns.quad9.net", "dns.nextdns.io", "dns.adguard-dns.com",
        "doh.opendns.com", "doh.cleanbrowsing.org", "dns0.eu",
        "dns.alidns.com", "doh.pub",
    )

    /**
     * Permanent allowlist for EVERY app: only the Google Play
     * install/update chain and address search (below). GitHub and
     * Supabase used to sit here as whole suffixes, so any app --
     * including a fully blocked one, and in Strict -- could reach
     * every github.com/githubusercontent.com subdomain (gist, pages,
     * user content) and every customer's *.supabase.co project.
     * Manul's own update/management hosts are exact hosts exempted
     * only for Manul's own package (see [isManulInfrastructureAllowed]);
     * other apps get no exemption for them at all.
     */
    val permanentAllowlistDomains = setOf(
        // Google Play install/update chain, narrowly scoped (never all
        // of googleapis.com): the store API, the download CDN, sign-in
        // tokens, store icons, and Android's connectivity validation.
        // Blocking any of these leaves Play installs stuck on
        // "pending" forever, and a blocked connectivity check makes
        // Android mark the network as having no internet at all.
        "play.googleapis.com",
        "android.clients.google.com",
        "play.google.com",
        "gvt1.com",
        "gvt2.com",
        "dl.google.com",

        "play-lh.googleusercontent.com",
        "connectivitycheck.gstatic.com",
        "clients3.google.com",
        // Account sign-in is handled separately below so a fully
        // blocked app / Strict still blocks it.
        // Address search for location zones (one search line for every
        // street). Blocking it would leave the search empty whenever
        // filtering is on, exactly when zones are being set up.
        "nominatim.openstreetmap.org",
    )

    // Account sign-in only, for every app: narrow login endpoints
    // stay open while filtering, then everything else is filtered
    // again. Checked AFTER fully-blocked app and Strict, so it never
    // breaks a real block; checked before categories/blacklist/
    // keywords so sign-in itself always works.
    val accountSignInDomains = setOf(
        "accounts.google.com",
        "oauth2.googleapis.com",
        "appleid.apple.com",
        "login.microsoftonline.com",
        "login.live.com",
    )

    fun isAccountSignIn(domain: String): Boolean =
        matchedRule(normalizeDomain(domain), accountSignInDomains) != null

    /**
     * Packages that carry Play installs end to end. Their DNS bypasses
     * the split tunnel and they are never pulled into the focused
     * full-traffic tunnel, so no category, keyword, per-app rule or
     * fully-blocked mode can stall an install or an update. In Strict
     * NetFree every app still enters the tunnel, and the permanent
     * domain allowlist above is what lets the Play chain through.
     */
    val playInstallChainPackages = setOf(
        "com.android.vending",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.android.providers.downloads",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
    )

    fun isPermanentAllowed(domain: String): Boolean =
        matchedRule(normalizeDomain(domain), permanentAllowlistDomains) != null

    /** Manul's own packages; only they may use the infrastructure hosts. */
    val manulPackages = setOf("com.manul.lock", "com.manul.home")

    /**
     * Exact update/management hosts (GitHub API + release download
     * chain, raw blocklists, the configured Supabase project),
     * exempt from every rule -- blocked app, Strict, categories --
     * but only when the requesting app is Manul itself. An unknown
     * owner (empty [packageNames]) gets no exemption, so callers must
     * attribute the owner for these exact hosts even when no per-app
     * rule is configured ([needsOwnerAttribution]): skipping
     * attribution in the common no-per-app-rules case made this
     * exemption unreachable, Strict blocked Manul's own update DNS,
     * and the update then depended on the DoH fallback alone (#193).
     */
    fun isManulInfrastructureAllowed(
        domain: String,
        packageNames: List<String>,
    ): Boolean =
        packageNames.any { it in manulPackages } &&
            PermanentHttps.isPermanentHost(normalizeDomain(domain))

    /**
     * Owner attribution (two IPC calls) is worth it when a per-app
     * rule can change the decision, or when the domain is one of
     * Manul's exact infrastructure hosts and only Manul itself may
     * use the exemption. Every other query/flow skips it.
     */
    fun needsOwnerAttribution(hasPerAppRules: Boolean, domain: String): Boolean =
        hasPerAppRules || PermanentHttps.isPermanentHost(normalizeDomain(domain))

    /** Package-aware permanent check used by evaluate/full-traffic. */
    fun isPermanentAllowed(domain: String, packageNames: List<String>): Boolean =
        isPermanentAllowed(domain) ||
            isManulInfrastructureAllowed(domain, packageNames)

    /** Login/API/CDN domains an app needs to work at all (e.g. AliExpress). */
    internal fun isEssentialConnectivityDomain(domain: String): Boolean =
        essentialConnectivityDomains.any { matchesDomain(normalizeDomain(domain), it) }

    // AliExpress core: exempt from every category (not only ads),
    // because another enabled category listing these broke the app
    // partly ("חלק נפתח חלק לא"). Personal blacklist/keywords and a
    // fully blocked app still win; Strict still wins.
    private val aliExpressCoreDomains = setOf(
        "aliexpress.com", "alicdn.com", "alibaba.com", "aliyuncs.com",
        "alipay.com", "taobao.com", "tmall.com", "umeng.com",
        "aliexpress-media.com", "aliimg.com", "alibaba-inc.com",
        "alibabacloud.com", "cainiao.com", "amap.com",
    )

    // Exempt from the ads/trackers category ONLY (every other category
    // still blocks them): connectivity checks, Google sign-in, and the
    // login/API/CDN domains shopping apps need to sign in at all. HaGeZi
    // pro.mini lists several of these as trackers, which broke AliExpress
    // account login ("שגיאת התחברות לחשבון") while filtering was on.
    private val essentialConnectivityDomains = setOf(
        "connectivitycheck.gstatic.com",
        "clients3.google.com",
        "googleapis.com",
        "lh3.googleusercontent.com",
        "accounts.google.com",
        "android.clients.google.com",
        "aliexpress.com",
        "alicdn.com",
        "alibaba.com",
        "aliyuncs.com",
        "alipay.com",
        "taobao.com",
        "tmall.com",
        "umeng.com",
        "graph.facebook.com",
    ) + aliExpressCoreDomains

    private fun categoryExempt(category: Category, domain: String): Boolean =
        aliExpressCoreDomains.any { matchesDomain(domain, it) } ||
            (category.id == "ads_trackers" &&
                essentialConnectivityDomains.any { matchesDomain(domain, it) })

    /**
     * Merged hash index over every enabled category list, built once in
     * the background when lists/policy change — never on the packet path.
     *
     * One map from normalized rule domain to a bitmask of the categories
     * that contain it. Lookup probes the queried domain's own suffixes:
     * O(labels) hash lookups total, independent of list size (hundreds of
     * thousands of rules) and of how many categories are enabled. A
     * reversed-label trie was rejected: in Kotlin objects it costs far
     * more memory than this hash map for the same lookup speed.
     * Rules are normalized once at build time (legacy "*.example.com"
     * entries included), so lookup never scans or re-normalizes rules.
     */
    internal class BlocklistIndex private constructor(
        /** Categories this index was built from (bit per [categories] index). */
        val coveredCategoryMask: Int,
        private val categoryMaskByRule: Map<String, Int>,
    ) {
        constructor(rulesByCategoryId: Map<String, Set<String>>) : this(
            coveredMaskOf(rulesByCategoryId),
            mergedRulesOf(rulesByCategoryId),
        )

        val ruleCount: Int get() = categoryMaskByRule.size

        /** Streaming builder: one merged map, no per-category set copies. */
        internal class Builder {
            private var covered = 0
            private val merged = HashMap<String, Int>()
            private val bitByCategoryId = HashMap<String, Int>()

            fun add(categoryId: String, rule: String) {
                val bit = bitByCategoryId.getOrPut(categoryId) {
                    val index = categories.indexOfFirst { it.id == categoryId }
                    if (index < 0) 0 else 1 shl index
                }
                if (bit == 0) return
                covered = covered or bit
                val normalized = normalizeDomain(rule)
                if (normalized.isNotEmpty()) {
                    merged[normalized] = (merged[normalized] ?: 0) or bit
                }
            }

            fun build(): BlocklistIndex = BlocklistIndex(covered, merged)
        }

        private companion object {
            fun coveredMaskOf(rulesByCategoryId: Map<String, Set<String>>): Int {
                var covered = 0
                for (categoryId in rulesByCategoryId.keys) {
                    val index = categories.indexOfFirst { it.id == categoryId }
                    if (index >= 0) covered = covered or (1 shl index)
                }
                return covered
            }

            fun mergedRulesOf(rulesByCategoryId: Map<String, Set<String>>): Map<String, Int> {
                val merged = HashMap<String, Int>()
                for ((categoryId, rules) in rulesByCategoryId) {
                    val index = categories.indexOfFirst { it.id == categoryId }
                    if (index < 0) continue
                    val bit = 1 shl index
                    for (rule in rules) {
                        val normalized = normalizeDomain(rule)
                        if (normalized.isNotEmpty()) {
                            merged[normalized] = (merged[normalized] ?: 0) or bit
                        }
                    }
                }
                return merged
            }
        }


        /**
         * First category (in [categories] order, as before) whose rules
         * block [domain] among [enabledCategoryMask], with the rule that
         * matched; null when nothing blocks. The ads/trackers exemption
         * for essential connectivity domains is preserved per category.
         */
        fun lookup(domain: String, enabledCategoryMask: Int): Pair<Category, String>? {
            val wanted = enabledCategoryMask and coveredCategoryMask
            if (wanted == 0) return null
            var bestCategoryIndex = Int.MAX_VALUE
            var bestRule: String? = null
            var suffix = domain
            while (true) {
                val mask = categoryMaskByRule[suffix]
                if (mask != null) {
                    var candidates = mask and wanted
                    while (candidates != 0) {
                        val bit = candidates and -candidates
                        val categoryIndex = Integer.numberOfTrailingZeros(bit)
                        candidates = candidates xor bit
                        if (categoryIndex >= bestCategoryIndex) continue
                        val category = categories[categoryIndex]
                        if (categoryExempt(category, domain)) {
                            continue
                        }
                        bestCategoryIndex = categoryIndex
                        bestRule = suffix
                        if (bestCategoryIndex == 0) {
                            return categories[0] to suffix
                        }
                    }
                }
                val dot = suffix.indexOf('.')
                if (dot < 0) break
                suffix = suffix.substring(dot + 1)
                if (suffix.isEmpty()) break
            }
            val rule = bestRule ?: return null
            return categories[bestCategoryIndex] to rule
        }
    }

    internal fun categoryMask(categoryIds: Set<String>): Int {
        var mask = 0
        categories.forEachIndexed { index, category ->
            if (category.id in categoryIds) mask = mask or (1 shl index)
        }
        return mask
    }

    /**
     * Suffix-probe match against a normalized rule set (personal
     * blacklist/whitelist, per-app domains, DoH endpoints): O(labels)
     * hash lookups instead of scanning every rule with matchesDomain.
     * Callers must pass rules already normalized with [normalizeDomain].
     */
    internal fun matchedRule(domain: String, normalizedRules: Set<String>): String? {
        var suffix = domain
        while (true) {
            if (suffix in normalizedRules) return suffix
            val dot = suffix.indexOf('.')
            if (dot < 0) break
            suffix = suffix.substring(dot + 1)
            if (suffix.isEmpty()) break
        }
        return null
    }

    internal fun normalizedRuleSet(rules: Set<String>): Set<String> =
        rules.asSequence().map(::normalizeDomain).filter(String::isNotEmpty).toHashSet()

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
     * background when a preference-change event arrives (no polling).
     * Personal/per-app rules are stored pre-normalized for hash suffix
     * probes, and the fallback category lists as a ready [BlocklistIndex]
     * used until the downloaded lists finish loading in the background.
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
        val fallbackBlocklistIndex: BlocklistIndex,
        val appModes: Map<String, DnsAppMode>,
        val appBlockedDomains: Map<String, Set<String>>,
        // Selected system Private DNS host. Exempt from every VPN
        // rule while enabled or while an activation attempt is in
        // flight: Android's connectivity check for the host runs in
        // this app's process through this tunnel, and the anti-bypass
        // category / strict DoH list / Strict NetFree / port-853
        // block otherwise refuse exactly this hostname, so activation
        // could never succeed with filtering on. Exact host only —
        // subdomains and other DoT/DoH endpoints stay blocked.
        val privateDnsHost: String? = null,
        val privateDnsEnabled: Boolean = false,
        val privateDnsActivatingUntilMillis: Long = 0L,
        val transportMode: DnsTransportMode = DnsTransportMode.REGULAR,
    ) {
        fun privateDnsExemptionActive(): Boolean =
            privateDnsHost != null &&
                (privateDnsEnabled ||
                    privateDnsActivatingUntilMillis > System.currentTimeMillis())

        fun isPrivateDnsExempt(domain: String): Boolean =
            privateDnsExemptionActive() && domain == privateDnsHost
        // Computed once per snapshot, not scanned per query/flow.
        val hasPerAppRules: Boolean =
            appBlockedDomains.values.any { it.isNotEmpty() } ||
                appModes.values.any { it != DnsAppMode.FILTERED }

        val enabledCategoryMask: Int = categoryMask(enabledCategoryIds)

        /** Strict bypass blocking (QUIC/DoH/853) applies only here. */
        val strictBypassBlocking: Boolean
            get() = fullTraffic || strictNetFree
    }

    internal fun snapshot(
        preferences: android.content.SharedPreferences,
        packageNames: List<String> = emptyList(),
    ): PolicySnapshot {
        // getAll() is the fast path on a real preferences store. Some
        // stores/proxies do not implement it; fall back to reading every
        // known key (plus per-app keys for the packages being evaluated)
        // through the individual getters instead of crashing the query.
        val all: Map<String, *> = try {
            preferences.all
        } catch (e: Exception) {
            val fallback = mutableMapOf<String, Any?>()
            listOf(
                PREF_MASTER, PREF_FULL_TRAFFIC, PREF_STRICT_NETFREE,
                "dns_filter_safe_search", PrivateDnsManager.PREF_ENABLED,
            ).forEach { key -> fallback[key] = preferences.getBoolean(key, false) }
            fallback[PrivateDnsManager.PREF_HOST] =
                preferences.getString(PrivateDnsManager.PREF_HOST, null)
            fallback[PREF_TRANSPORT_MODE] =
                preferences.getString(PREF_TRANSPORT_MODE, null)
            // A store/proxy that does not implement getAll() may not
            // implement getLong() either; treat that as "no activation
            // in flight" instead of crashing the query.
            fallback[PrivateDnsManager.PREF_ACTIVATING_UNTIL] = try {
                preferences.getLong(PrivateDnsManager.PREF_ACTIVATING_UNTIL, 0L)
            } catch (e: Exception) {
                0L
            }
            listOf(PREF_BLACKLIST, PREF_WHITELIST, PREF_KEYWORDS).forEach { key ->
                fallback[key] = preferences.getStringSet(key, null)
            }
            categories.forEach { category ->
                fallback[category.preferenceKey] =
                    preferences.getBoolean(category.preferenceKey, false)
                fallback[category.listKey] =
                    preferences.getStringSet(category.listKey, null)
            }
            packageNames.forEach { packageName ->
                fallback[appModeKey(packageName)] =
                    preferences.getString(appModeKey(packageName), null)
                fallback[appBlockedDomainsKey(packageName)] =
                    preferences.getStringSet(appBlockedDomainsKey(packageName), null)
            }
            fallback
        }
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
                    val domains = normalizedRuleSet(
                        (value as? Set<*>)?.filterIsInstance<String>()?.toSet().orEmpty(),
                    )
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
            blacklist = normalizedRuleSet(stringSet(PREF_BLACKLIST)),
            whitelist = normalizedRuleSet(stringSet(PREF_WHITELIST)),
            keywords = stringSet(PREF_KEYWORDS).map { it.trim().lowercase() }.filter { it.isNotEmpty() },
            enabledCategoryIds = categories.filter { bool(it.preferenceKey) }.map { it.id }.toSet(),
            // Only enabled categories enter the fallback index; the
            // downloaded-list index replaces it per category once loaded
            // (see evaluate: uncovered categories fall back to this).
            fallbackBlocklistIndex = BlocklistIndex(
                categories.filter { bool(it.preferenceKey) }.associate { category ->
                    category.id to ((all[category.listKey] as? Set<*>)
                        ?.filterIsInstance<String>()?.toSet() ?: category.domains)
                },
            ),
            appModes = appModes,
            appBlockedDomains = appBlocked,
            privateDnsHost = (all[PrivateDnsManager.PREF_HOST] as? String)
                ?.let { PrivateDnsManager.normalizeHost(it) },
            privateDnsEnabled = bool(PrivateDnsManager.PREF_ENABLED),
            privateDnsActivatingUntilMillis =
                (all[PrivateDnsManager.PREF_ACTIVATING_UNTIL] as? Number)
                    ?.toLong() ?: 0L,
            transportMode = transportModeFrom(
                all[PREF_TRANSPORT_MODE] as? String,
                bool(PrivateDnsManager.PREF_ENABLED),
            ),
        )
    }

    fun evaluate(
        preferences: android.content.SharedPreferences,
        packageNames: List<String>,
        domain: String,
        netFreeDetected: Boolean?,
        activeBlocklistIndex: BlocklistIndex? = null,
    ): DnsDecision = evaluate(snapshot(preferences, packageNames), packageNames, domain, netFreeDetected, activeBlocklistIndex)

    fun evaluate(
        policy: PolicySnapshot,
        packageNames: List<String>,
        domain: String,
        // null = the event-driven NetFree check has not reported yet for this
        // network. Unknown must never be treated as "not NetFree": doing so
        // answered NXDOMAIN ("IP address could not be found") for every
        // domain from VPN start / every network change until the HTTP check
        // finished, and forever if that check kept failing.
        netFreeDetected: Boolean?,
        activeBlocklistIndex: BlocklistIndex? = null,
    ): DnsDecision {
        val normalized = normalizeDomain(domain)
        if (isPermanentAllowed(normalized, packageNames)) {
            return DnsDecision(false, normalized, "מותר", "רשימה לבנה קבועה: שרשרת עדכוני Google Play, ומארחי העדכון/ניהול המדויקים של מנעול עצמה בלבד")
        }
        if (policy.isPrivateDnsExempt(normalized)) {
            return DnsDecision(
                false, normalized, "מותר",
                "מארח ה-DNS הפרטי הנבחר מוחרג מהסינון כדי שההפעלה והמערכת יוכלו להגיע אליו",
            )
        }
        val blockedApp = packageNames.firstOrNull { policy.appModes[it] == DnsAppMode.BLOCKED }
        if (blockedApp != null) {
            return DnsDecision(true, normalized, "חסום", "האפליקציה $blockedApp חסומה לגמרי בהגדרות DNS")
        }

        if (policy.strictNetFree && netFreeDetected != true) {
            return if (isNetFreeEndpoint(normalized)) {
                DnsDecision(false, normalized, "מותר", "מצב Strict: כתובת NetFree מוחרגת")
            } else {
                DnsDecision(true, normalized, "חסום", "מצב Strict פעיל ולא זוהתה רשת NetFree")
            }
        }

        if (isAccountSignIn(normalized)) {
            return DnsDecision(false, normalized, "מותר", "חיבור חשבון בלבד")
        }

        val appModes = packageNames.map { policy.appModes[it] ?: DnsAppMode.FILTERED }
        if (!policy.masterEnabled ||
            appModes.any { it == DnsAppMode.EXCLUDED }
        ) {
            return DnsDecision(false, normalized, "נוטר", "הסינון כבוי או האפליקציה מוחרגת מהסינון")
        }

        for (packageName in packageNames) {
            val rules = policy.appBlockedDomains[packageName] ?: continue
            val rule = matchedRule(normalized, rules)
            if (rule != null) {
                return DnsDecision(
                    true, normalized, "חסום",
                    "דומיין חסום לאפליקציה $packageName (כלל: $rule)",
                )
            }
        }

        // Explicit user blocks take precedence over personal allow rules.
        matchedRule(normalized, policy.blacklist)?.let { rule ->
            return DnsDecision(true, normalized, "חסום", "רשימה שחורה אישית (כלל: $rule)")
        }

        matchedRule(normalized, policy.whitelist)?.let { rule ->
            return DnsDecision(false, normalized, "מותר", "רשימה לבנה אישית (כלל: $rule)")
        }

        // DoH endpoints are blocked by name only in strict mode (strict
        // full-traffic / Strict NetFree); in default split-tunnel mode
        // they resolve normally unless the user enabled anti_bypass.
        if (policy.strictBypassBlocking) {
            matchedRule(normalized, dohEndpointDomains)?.let { rule ->
                return DnsDecision(
                    true, normalized, "חסום",
                    "מצב Strict: DNS מוצפן (DoH) חסום (כלל: $rule)",
                )
            }
        }

        policy.keywords.firstOrNull { normalized.contains(it) }?.let { keyword ->
            return DnsDecision(true, normalized, "חסום", "מילת מפתח חסומה: $keyword")
        }

        // One merged hash-index lookup for all enabled categories.
        // Categories the downloaded-list index does not cover yet (still
        // loading, or enabled after the last load) fall back to the
        // snapshot's fallback index, exactly as the old per-category
        // fallback did — but without scanning any list per query.
        val activeMatch = activeBlocklistIndex?.lookup(normalized, policy.enabledCategoryMask)
        val uncoveredMask = policy.enabledCategoryMask and
            (activeBlocklistIndex?.coveredCategoryMask?.inv() ?: -1)
        val fallbackMatch = if (uncoveredMask == 0) null
            else policy.fallbackBlocklistIndex.lookup(normalized, uncoveredMask)
        val categoryMatch = listOfNotNull(activeMatch, fallbackMatch)
            .minByOrNull { (category, _) -> categories.indexOf(category) }
        if (categoryMatch != null) {
            val (category, rule) = categoryMatch
            return DnsDecision(
                true, normalized, "חסום",
                "קטגוריית ${category.titleHe} (${category.titleEn}), כלל: $rule",
            )
        }

        val forcedSearchDomain = if (policy.safeSearch) safeSearchTarget(normalized) else null
        return if (forcedSearchDomain != null) {
            DnsDecision(false, forcedSearchDomain, "מותר", "חיפוש בטוח כפוי אל $forcedSearchDomain")
        } else {
            DnsDecision(false, normalized, "מותר", "לא נמצא כלל חסימה")
        }
    }

    fun normalizeDomain(value: String): String {
        // Fast path: most packet-path domains are already normalized;
        // avoid four allocating string passes per query.
        if (value.length <= 253 && value.isNotEmpty() &&
            !value.first().isWhitespace() && !value.last().isWhitespace() &&
            !value.endsWith('.') && !value.startsWith("*.") &&
            value.none { it.isUpperCase() }
        ) {
            return value
        }
        return value.trim().trimEnd('.').lowercase().removePrefix("*.").take(253)
    }

    fun matchesDomain(domain: String, rule: String): Boolean {
        val normalizedRule = normalizeDomain(rule)
        return normalizedRule.isNotEmpty() &&
            (domain == normalizedRule || domain.endsWith(".$normalizedRule"))
    }

    fun isNetFreeEndpoint(domain: String): Boolean =
        matchesDomain(domain, "netfree.link") || matchesDomain(domain, "api.internal.netfree.link")

    /** NetFree's own endpoints stay reachable even in Strict mode. */
    fun isNetFreeAllowed(domain: String): Boolean = isNetFreeEndpoint(normalizeDomain(domain))

    fun isNetFreeAllowed(domain: String, netFreeDetected: Boolean?): Boolean =
        netFreeDetected == true || isNetFreeAllowed(domain)

    /**
     * True when any of [categories] blocks [domain] by suffix match,
     * unless [domain] is explicitly allowed by [allowedDomains].
     * This is the only (String, Set<ContentCategory>, ...) signature, so
     * a two-argument call cannot be ambiguous with a defaulted overload.
     */
    fun categoryBlocksDomain(
        domain: String,
        categories: Set<ContentCategory>,
        allowedDomains: Set<String> = emptySet(),
    ): Boolean {
        val normalized = normalizeDomain(domain)
        if (isPermanentAllowed(normalized)) return false
        if (allowedDomains.any { matchesDomain(normalized, it) }) return false
        return categories.any { category -> categoryBlocksDomain(category, normalized) }
    }

    /**
     * True when [rules] for [category] block [domain] by suffix match.
     * Essential-connectivity domains bypass only the ads/trackers
     * category; every other category still blocks them. [rules] defaults
     * to the category's seed domains.
     */
    fun categoryBlocksDomain(
        category: Category,
        domain: String,
        rules: Set<String> = category.domains,
    ): Boolean {
        val normalized = normalizeDomain(domain)
        if (categoryExempt(category, normalized)) {
            return false
        }
        return rules.any { matchesDomain(normalized, it) }
    }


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

/**
 * Real tunnel state, as opposed to the saved switch preferences: the UI
 * must never claim filtering is on just because a switch is on when the
 * tunnel failed to establish, was revoked by Android, or silently
 * downgraded from the strict full-traffic engine to split-tunnel DNS.
 */
enum class ManulVpnRunState {
    OFF, STARTING, RUNNING_SPLIT, RUNNING_FULL, DOWNGRADED_SPLIT, FAILED, REVOKED,
}

data class ManulVpnStatus(
    val state: ManulVpnRunState = ManulVpnRunState.OFF,
    val detail: String = "",
)


/**
 * DISALLOW_CONFIG_VPN ("נעילת הגדרות VPN") also prevents VPNs from
 * starting, except an always-on VPN created by the Device Owner. So
 * locking VPN settings must never lock Manul's own VPN out: when the
 * restriction is enforced and Manul's tunnel is wanted, Manul is made
 * the always-on package first (previous package/lockdown snapshotted),
 * and that assignment is released again when the tunnel is turned off
 * unless the user enabled Always-on themselves.
 */
internal object ManulVpnLockSupport {
    private const val PREF_OWNED = "dns_vpn_lock_always_on_owned"
    private const val PREF_RESTORE_PACKAGE = "dns_vpn_lock_restore_package"
    private const val PREF_RESTORE_LOCKDOWN = "dns_vpn_lock_restore_lockdown"

    fun tunnelWanted(preferences: android.content.SharedPreferences): Boolean =
        preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)

    fun isOwned(preferences: android.content.SharedPreferences): Boolean =
        preferences.getBoolean(PREF_OWNED, false)

    /**
     * Always-on lockdown ("block connections without VPN") is only
     * safe when the tunnel carries ALL apps' traffic: Strict NetFree.
     * In split-tunnel DNS mode (and focused full-traffic) most traffic
     * deliberately bypasses the tunnel, so lockdown would block the
     * whole device instead of failing closed. There, a tunnel drop
     * leaks only until Android restarts the always-on service, and
     * the UI status says REVOKED/FAILED rather than claiming active.
     * In Strict, lockdown makes a drop fail closed: no unfiltered
     * traffic while the tunnel is down or restarting.
     */
    fun desiredAlwaysOnLockdown(alwaysOn: Boolean, strictNetFree: Boolean): Boolean =
        alwaysOn && strictNetFree

    fun desiredAlwaysOnLockdown(
        preferences: android.content.SharedPreferences,
    ): Boolean = desiredAlwaysOnLockdown(
        preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false),
        preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false),
    )

    private fun currentLockdown(
        dpm: DevicePolicyManager,
        admin: android.content.ComponentName,
    ): Boolean = runCatching {
        dpm.isAlwaysOnVpnLockdownEnabled(admin)
    }.getOrDefault(false)

    /**
     * Lowers lockdown after the replacement (non-Strict) tunnel is
     * already established, so turning Strict off never opens an
     * unfiltered window between the old tunnel and the new one.
     * Raising happens in [ensureCanStart], before establish, which
     * is the fail-closed direction.
     */
    fun lowerLockdownAfterEstablish(
        context: Context,
        preferences: android.content.SharedPreferences,
    ) {
        if (desiredAlwaysOnLockdown(preferences)) return
        if (!preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false)) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as? DevicePolicyManager ?: return
        val admin = manulAdminComponent(context)
        val isOwner = dpm.isDeviceOwnerApp(context.packageName) ||
            dpm.isProfileOwnerApp(context.packageName)
        if (!isOwner) return
        if (runCatching { dpm.getAlwaysOnVpnPackage(admin) }.getOrNull() !=
            context.packageName
        ) return
        if (currentLockdown(dpm, admin)) {
            runCatching {
                dpm.setAlwaysOnVpnPackage(admin, context.packageName, false)
            }
        }
    }

    /** True when Manul's VPN may start despite the VPN-settings lock. */
    fun ensureCanStart(
        context: Context,
        preferences: android.content.SharedPreferences,
        force: Boolean = false,
    ): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as? DevicePolicyManager ?: return true
        val admin = manulAdminComponent(context)
        val isOwner = dpm.isDeviceOwnerApp(context.packageName) ||
            dpm.isProfileOwnerApp(context.packageName)
        if (!isOwner) return true
        val locked = runCatching {
            dpm.getUserRestrictions(admin)
                .getBoolean(UserManager.DISALLOW_CONFIG_VPN, false)
        }.getOrDefault(false)
        val desiredLockdown = desiredAlwaysOnLockdown(preferences)
        val current = runCatching { dpm.getAlwaysOnVpnPackage(admin) }.getOrNull()
        if (current == context.packageName) {
            // Already ours: raise lockdown before the Strict tunnel
            // (re)establishes so a drop fails closed. Lowering is
            // deferred until after establish (see
            // lowerLockdownAfterEstablish). A failed raise must not
            // silently leave Strict+Always-on without lockdown.
            if (desiredLockdown && !currentLockdown(dpm, admin)) {
                val raised = runCatching {
                    dpm.setAlwaysOnVpnPackage(admin, context.packageName, true)
                    currentLockdown(dpm, admin)
                }.getOrDefault(false)
                if (!raised) return false
            }
            return true
        }
        if (!locked && !force) return true
        if (!isOwned(preferences)) {
            val lockdown = currentLockdown(dpm, admin)
            val saved = preferences.edit()
                .putBoolean(PREF_OWNED, true)
                .putString(PREF_RESTORE_PACKAGE, current ?: "")
                .putBoolean(PREF_RESTORE_LOCKDOWN, lockdown)
                .commit()
            if (!saved) return false
        }
        val applied = runCatching {
            dpm.setAlwaysOnVpnPackage(admin, context.packageName, desiredLockdown)
            true
        }.getOrDefault(false)
        val verified = runCatching { dpm.getAlwaysOnVpnPackage(admin) }.getOrNull()
        return applied && verified == context.packageName &&
            (!desiredLockdown || currentLockdown(dpm, admin))
    }

    /** Releases the always-on assignment [ensureCanStart] took. */
    fun releaseIfOwned(
        context: Context,
        preferences: android.content.SharedPreferences,
    ) {
        if (!isOwned(preferences)) return
        if (preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false)) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as? DevicePolicyManager ?: return
        val admin = manulAdminComponent(context)
        val isOwner = dpm.isDeviceOwnerApp(context.packageName) ||
            dpm.isProfileOwnerApp(context.packageName)
        if (!isOwner) return
        val restorePackage = preferences.getString(PREF_RESTORE_PACKAGE, "")
            ?.takeIf { it.isNotBlank() }
        val restoreLockdown = preferences.getBoolean(PREF_RESTORE_LOCKDOWN, false)
        val current = runCatching { dpm.getAlwaysOnVpnPackage(admin) }.getOrNull()
        if (current == context.packageName) {
            val restored = runCatching {
                dpm.setAlwaysOnVpnPackage(admin, restorePackage, restoreLockdown)
                dpm.getAlwaysOnVpnPackage(admin) == restorePackage &&
                    (restorePackage == null ||
                        currentLockdown(dpm, admin) == restoreLockdown)
            }.getOrDefault(false)
            // Keep the snapshot when the exact restore did not take:
            // clearing it would strand Manul as always-on with no
            // record of what to put back. The next stop retries.
            if (!restored) return
        }
        preferences.edit()
            .remove(PREF_OWNED)
            .remove(PREF_RESTORE_PACKAGE)
            .remove(PREF_RESTORE_LOCKDOWN)
            .commit()
    }
}

class ManulVpnService : VpnService() {
    private inner class TunnelSession(
        val descriptor: ParcelFileDescriptor,
        val startId: Int,
        val fullTraffic: Boolean = false,
        val strictNetFree: Boolean = false,
    ) {
        var trafficEngine: FullTrafficEngine? = null
        val active = AtomicBoolean(true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val permits = Semaphore(MAX_PENDING_QUERIES)
        val sockets = ConcurrentHashMap.newKeySet<DatagramSocket>()
        // DNS-over-TCP retry sockets, closed with the session/network.
        val tcpSockets = ConcurrentHashMap.newKeySet<java.net.Socket>()
        val writeLock = Any()
        val output = FileOutputStream(descriptor.fileDescriptor)
        val netFreeCheckRunning = AtomicBoolean(false)
        val networkRevision = AtomicLong()
        var networkCallback: ConnectivityManager.NetworkCallback? = null
        var physicalNetworkCallback: ConnectivityManager.NetworkCallback? = null
        // Last relevant capability signature per network. Android fires
        // onCapabilitiesChanged for signal-strength/bandwidth estimates
        // too; those must not re-run underlay selection or NetFree checks.
        val capabilitySignatures = ConcurrentHashMap<String, Int>()
    }

    private data class Upstream(val network: Network?, val servers: List<InetAddress>)

    private val networkLock = Any()
    private val dnsByNetwork = mutableMapOf<Network, List<InetAddress>>()
    // Merged hash index of the downloaded lists, built in the background
    // on load; the packet path only probes it (see BlocklistIndex).
    @Volatile private var activeBlocklistIndex: DnsFilterPolicy.BlocklistIndex? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val blocklistRevision = AtomicLong()
    private var startJob: Job? = null
    private var blocklistPreferences: android.content.SharedPreferences? = null
    private var blocklistPreferencesListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    @Volatile private var session: TunnelSession? = null
    @Volatile private var upstream = Upstream(null, emptyList())
    // null = not checked yet on this network (see DnsFilterPolicy.evaluate).
    @Volatile private var cachedNetFreeDetected: Boolean? = null
    @Volatile private var lastOwnerUidWarningMillis = 0L
    @Volatile private var lastCapacityWarningMillis = 0L
    @Volatile private var lastUpstreamWarningMillis = 0L
    @Volatile private var lastPacketWarningMillis = 0L
    // Last resolver that actually answered. Trying a dead first resolver
    // cost its full per-resolver timeout on EVERY uncached query, which
    // is what made browsing feel like a turtle on networks whose first
    // DNS server is slow/dead.
    @Volatile private var lastGoodResolver: String? = null

    // Background-refreshed policy/blocklist state. Nothing heavy (disk list
    // loading, encrypted-preference decryption, NetFree HTTP check) runs on
    // VPN opening or on the packet path, and there is no periodic polling
    // loop and no wake lock: refreshes are triggered by events only —
    // tunnel start, a preference-change callback (debounced once), and
    // network-change callbacks for the NetFree check.
    @Volatile private var policySnapshot: DnsFilterPolicy.PolicySnapshot? = null
    private val policyDirty = AtomicBoolean(true)
    private val policyRefreshRunning = AtomicBoolean(false)
    private val policyRefreshScheduled = AtomicBoolean(false)
    private val blocklistsDirty = AtomicBoolean(true)
    private val blocklistReloadRunning = AtomicBoolean(false)

    // Bounded LRU+TTL caches (see LruTtlCache) + in-flight coalescing: a
    // page load fires many duplicate/near-duplicate queries; each one used
    // to wait for its own round trip to the resolver.
    private val responseCache = LruTtlCache<String, ByteArray>(MAX_CACHED_RESPONSES)
    private val inFlightQueries = ConcurrentHashMap<String, CompletableDeferred<ByteArray?>>()
    private val uidPackagesCache = LruTtlCache<Int, List<String>>(MAX_CACHED_UID_PACKAGES)
    private val dnsLogThrottle = LruTtlCache<String, Boolean>(MAX_LOG_THROTTLE_ENTRIES)
    // IP -> domain learned from DNS answers we forwarded. Lets the
    // full-traffic engine name a connection even before/without SNI
    // (e.g. an app connecting to a CDN address it resolved through us).
    private val ipDomainCache = LruTtlCache<String, String>(MAX_CACHED_IP_DOMAINS)

    /**
     * Teardown restore, serialized against prepare by
     * [lifecycleMutex] and applied only if this stop is still the
     * newest intent. NonCancellable: the blocking restore must finish
     * once started, or Private DNS / the VPN-settings lock would be
     * left half-restored. Re-checks tunnelWanted inside the lock, so
     * an off-then-on flip never restores over the new start.
     */
    private suspend fun restoreAfterStop(
        generation: Long,
        preferences: android.content.SharedPreferences,
    ) {
        withContext(NonCancellable) {
            // One retry: restoring a hostname Private DNS runs a live
            // connectivity check that can fail transiently right at
            // toggle time. The snapshot is kept on failure either
            // way, and the mutex is released between attempts so a
            // new start is never blocked behind the wait.
            repeat(2) { attempt ->
                var restoreError: String? = null
                var applies = false
                lifecycleMutex.withLock {
                    applies = generation == lifecycleGeneration.get() &&
                        !ManulVpnLockSupport.tunnelWanted(preferences)
                    if (applies) withContext(Dispatchers.IO) {
                        restoreError = PrivateDnsManager.restoreAfterVpn(
                            this@ManulVpnService,
                            manulAdminComponent(this@ManulVpnService),
                            preferences,
                        )
                        // Release the automatic VPN-settings lock
                        // before the always-on assignment it took, so
                        // the previous state is restored exactly.
                        syncVpnConfigLock(filteringEnabled = false)
                        ManulVpnLockSupport.releaseIfOwned(
                            this@ManulVpnService, preferences,
                        )
                    }
                }
                if (restoreError == null) return@withContext
                (application as ManulApplication).recordLog("WARN", restoreError!!)
                if (attempt == 0) delay(3_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val generation = lifecycleGeneration.incrementAndGet()
        // Hotspot filtering proxy follows its own toggle; syncing here
        // also covers a remote-mirror change, which restarts the VPN.
        HotspotFilterProxyService.sync(this)
        if (intent?.action == ACTION_STOP) {
            startJob?.cancel()
            startJob = null
            stopFiltering()
            publishStatus(ManulVpnRunState.OFF)
            // Restore what turning the VPN on changed (Private DNS
            // hostname, VPN-lock always-on assignment), off-thread.
            val stopPreferences = (application as ManulApplication).securePreferences
            if (!ManulVpnLockSupport.tunnelWanted(stopPreferences)) {
                serviceScope.launch {
                    restoreAfterStop(generation, stopPreferences)
                    stopSelf(startId)
                }
            } else {
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        // ACTION_START/RECONFIGURE (including a system restart of a
        // sticky service) must never establish a tunnel when every
        // switch that needs one is off. A system Always-on assignment
        // to Manul counts as a switch even if the saved preference was
        // lost, so Android's own restart still gets its tunnel.
        val preferences = (application as ManulApplication).securePreferences
        val systemAlwaysOn = runCatching {
            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            dpm.getAlwaysOnVpnPackage(manulAdminComponent(this)) == packageName
        }.getOrDefault(false)
        // A lock-owned always-on assignment alone is not a reason to
        // run: it exists only so the VPN-settings lock cannot block
        // Manul's own VPN while a switch wants the tunnel.
        val tunnelWanted = ManulVpnLockSupport.tunnelWanted(preferences) ||
            (systemAlwaysOn && !ManulVpnLockSupport.isOwned(preferences))
        if (!tunnelWanted) {
            startJob?.cancel()
            startJob = null
            stopFiltering()
            publishStatus(ManulVpnRunState.OFF)
            serviceScope.launch {
                restoreAfterStop(generation, preferences)
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification())
            val shouldReconfigure = intent?.action == ACTION_RECONFIGURE
            val alreadyRunning = session?.active?.get() == true
            if (shouldReconfigure || !alreadyRunning) {
                publishStatus(ManulVpnRunState.STARTING)
                startJob?.cancel()
                startJob = serviceScope.launch {
                    try {
                        // Establish the tunnel immediately. Blocklists, the
                        // policy snapshot and the NetFree check load in the
                        // background right after establish(), never before
                        // it: with always-on VPN, delaying establish()
                        // behind a huge list load left the device with no
                        // DNS at all, and until the first load the bundled
                        // seed lists apply.
                        // Before establish: a hostname Private DNS
                        // bypasses this filter (and can look like no
                        // internet at all), so turn it off
                        // automatically; and DISALLOW_CONFIG_VPN must
                        // not block Manul's own VPN (always-on path).
                        // Serialized against teardown restore and
                        // non-cancellable once started: cancelling
                        // this job (quick off) cannot stop the
                        // blocking setters halfway, and the queued
                        // restore now waits for the snapshot to exist
                        // and then undoes it exactly. A superseded
                        // start applies nothing at all.
                        val prepareError = withContext(NonCancellable) {
                            lifecycleMutex.withLock {
                                // Generation only: a system Always-on
                                // restart legitimately runs with every
                                // saved switch off.
                                if (generation != lifecycleGeneration.get()) {
                                    return@withLock SUPERSEDED
                                }
                                withContext(Dispatchers.IO) {
                                    val admin = manulAdminComponent(this@ManulVpnService)
                                    PrivateDnsManager.disableForVpn(
                                        this@ManulVpnService, admin, preferences,
                                    )?.let { error ->
                                        (application as ManulApplication)
                                            .recordLog("WARN", error)
                                    }
                                    // Lock VPN settings automatically
                                    // while filtering runs. Reconcile
                                    // first makes Manul the always-on
                                    // VPN, the one path
                                    // DISALLOW_CONFIG_VPN exempts, so
                                    // this cannot block Manul itself;
                                    // a failure is logged and the
                                    // tunnel still starts.
                                    syncVpnConfigLock(filteringEnabled = true)
                                    if (ManulVpnLockSupport.ensureCanStart(
                                            this@ManulVpnService, preferences,
                                        )
                                    ) {
                                        null
                                    } else {
                                        "נעילת הגדרות VPN חוסמת הפעלת VPN ומנעול לא הצליחה להפוך ל-Always-on; הסינון לא הופעל."
                                    }
                                }
                            }
                        }
                        if (prepareError == SUPERSEDED) {
                            // A newer intent owns the final state;
                            // its teardown/start is queued on the
                            // same mutex and restores/applies exactly.
                            return@launch
                        }
                        if (prepareError != null) {
                            error(prepareError)
                        }
                        if (generation != lifecycleGeneration.get()) {
                            return@launch
                        }
                        startFiltering(startId)
                        // Strict turned off under Always-on: lockdown
                        // is lowered only now that the replacement
                        // tunnel is up (no unfiltered window).
                        withContext(Dispatchers.IO) {
                            ManulVpnLockSupport.lowerLockdownAfterEstablish(
                                this@ManulVpnService, preferences,
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        // A newer start/reconfigure request owns the service now. Never let an
                        // obsolete job tear down the replacement tunnel.
                        throw cancelled
                    } catch (error: SecurityException) {
                        (application as ManulApplication).recordLog("ERROR", "Android דחה הפעלת VPN מקומי: ${error.message}")
                        stopFiltering()
                        publishStatus(ManulVpnRunState.FAILED, error.message ?: "")
                        stopSelf(startId)
                    } catch (error: IllegalStateException) {
                        (application as ManulApplication).recordLog("ERROR", "הפעלת VPN מקומי נכשלה: ${error.message}")
                        stopFiltering()
                        publishStatus(ManulVpnRunState.FAILED, error.message ?: "")
                        stopSelf(startId)
                    } catch (error: Exception) {
                        (application as ManulApplication).recordLog("ERROR", "הפעלת VPN מקומי נכשלה: ${error.message}")
                        stopFiltering()
                        publishStatus(ManulVpnRunState.FAILED, error.message ?: "")
                        stopSelf(startId)
                    }
                }
            }
        } catch (error: SecurityException) {
            (application as ManulApplication).recordLog("ERROR", "Android דחה הפעלת VPN מקומי: ${error.message}")
            stopFiltering()
            publishStatus(ManulVpnRunState.FAILED, error.message ?: "")
            stopSelf(startId)
        } catch (error: IllegalStateException) {
            (application as ManulApplication).recordLog("ERROR", "הפעלת VPN מקומי נכשלה: ${error.message}")
            stopFiltering()
            publishStatus(ManulVpnRunState.FAILED, error.message ?: "")
            stopSelf(startId)
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        activeService = java.lang.ref.WeakReference(this)
        val preferences = (application as ManulApplication).securePreferences
        blocklistPreferences = preferences
        blocklistPreferencesListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            // Event-driven refresh: mark dirty and schedule one debounced
            // background reload. No polling loop and nothing synchronous
            // here, so toggling switches never blocks on a list reload.
            if (key == null || key.startsWith("dns_filter_") ||
                key.startsWith("private_dns_")
            ) {
                policyDirty.set(true)
                if (key == null || key.startsWith("dns_filter_category_") ||
                    key.startsWith("dns_filter_list_")
                ) {
                    blocklistsDirty.set(true)
                }
                scheduleBackgroundRefresh()
            }
        }.also(preferences::registerOnSharedPreferenceChangeListener)
    }

    private suspend fun reloadBlocklists(preferences: android.content.SharedPreferences) {
        if (!blocklistReloadRunning.compareAndSet(false, true)) return
        try {
            reloadBlocklistsLocked(preferences)
        } finally {
            blocklistReloadRunning.set(false)
            if (blocklistsDirty.get()) scheduleBackgroundRefresh()
        }
    }

    private suspend fun reloadBlocklistsLocked(preferences: android.content.SharedPreferences) {
        blocklistsDirty.set(false)
        while (true) {
            val revision = blocklistRevision.incrementAndGet()
            val loadedIndex = withContext(Dispatchers.IO) {
                // Stream lists straight into the merged hash index, off
                // the packet path. Materializing every category set and
                // then the merged map (while the old index is still live)
                // OOM-crashed low-memory phones (issues #75/#76).
                val builder = DnsFilterPolicy.BlocklistIndex.Builder()
                DnsBlocklistStore.streamEnabled(this@ManulVpnService, preferences) { categoryId, domain ->
                    builder.add(categoryId, domain)
                }
                builder.build()
            }
            // A preference change may land while disk I/O is in flight; it
            // sets the dirty flag and schedules another refresh, so loop
            // only while this load is still the newest request.
            if (blocklistRevision.get() == revision) {
                activeBlocklistIndex = loadedIndex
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
            policyRefreshRunning.set(false)
            // A change that landed mid-refresh re-set the dirty flag and
            // its scheduled refresh may have been coalesced into this
            // one; run once more so no change is lost.
            if (policyDirty.get()) scheduleBackgroundRefresh()
        }
    }

    /**
     * One debounced background refresh, triggered by events only (tunnel
     * start, preference change). A burst of switch toggles coalesces into
     * a single policy-snapshot rebuild and, when lists changed, a single
     * blocklist reload + index build. There is deliberately no periodic
     * loop: the nightly list worker writes preferences, which fires the
     * change listener, and network callbacks drive the NetFree check.
     */
    private fun scheduleBackgroundRefresh() {
        // No background work while the tunnel is off; dirty flags stay set
        // and the next tunnel start refreshes once.
        if (session?.active?.get() != true) return
        if (!policyRefreshScheduled.compareAndSet(false, true)) return
        serviceScope.launch {
            try {
                delay(REFRESH_DEBOUNCE_MILLIS)
                policyRefreshScheduled.set(false)
                val preferences = (application as ManulApplication).securePreferences
                if (policySnapshot == null || policyDirty.get()) {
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
                if (blocklistsDirty.get()) {
                    try {
                        reloadBlocklists(preferences)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: OutOfMemoryError) {
                        // Never crash the VPN on a huge list: the previous
                        // index stays active (issues #75/#76).
                        (application as ManulApplication).recordLog(
                            "WARN", "אין מספיק זיכרון לטעינת רשימות DNS, הרשימה הקודמת נשארת פעילה",
                        )
                    } catch (error: Exception) {
                        (application as ManulApplication).recordLog(
                            "WARN", "טעינת רשימות DNS ברקע נכשלה, הרשימה הקודמת נשארת: ${error.message}",
                        )
                    }
                }
            } finally {
                policyRefreshScheduled.set(false)
            }
        }
    }

    override fun onDestroy() {
        if (activeService?.get() === this) activeService = null
        DohClient.closePool()
        blocklistPreferencesListener?.let { listener ->
            blocklistPreferences?.unregisterOnSharedPreferenceChangeListener(listener)
        }
        blocklistPreferencesListener = null
        blocklistPreferences = null
        activeBlocklistIndex = null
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
        // Keep FAILED/REVOKED visible in the UI after the service dies;
        // only a tunnel that was actually up (or starting) becomes OFF.
        if (status.value.state == ManulVpnRunState.RUNNING_SPLIT ||
            status.value.state == ManulVpnRunState.RUNNING_FULL ||
            status.value.state == ManulVpnRunState.DOWNGRADED_SPLIT ||
            status.value.state == ManulVpnRunState.STARTING
        ) {
            publishStatus(ManulVpnRunState.OFF)
        }
        super.onDestroy()
    }

    override fun onRevoke() {
        // Android took the tunnel away (another VPN, permission
        // withdrawn): the switches may still be on, but filtering is
        // not. Publish that instead of leaving the UI claiming active.
        stopFiltering()
        publishStatus(ManulVpnRunState.REVOKED)
        (application as ManulApplication).recordLog(
            "ERROR", "Android ביטל את ה-VPN המקומי (onRevoke); הסינון אינו פעיל.",
        )
        stopSelf()
        super.onRevoke()
    }

    /**
     * Reconfigure rollback: establishing the new tunnel first tears the
     * old one down, so a failure used to leave no filtering at all even
     * though the previous configuration worked. On failure, re-establish
     * the previous session's mode (full/split + Strict) before giving
     * up; the saved preferences keep the user's new choice, and the
     * published status says the tunnel is running the rolled-back mode.
     */
    private fun startFiltering(startId: Int) {
        val previous = session?.takeIf { it.active.get() }
        try {
            startFilteringInternal(startId, overrideFullTraffic = null, overrideStrictNetFree = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (previous == null) throw failure
            (application as ManulApplication).recordLog(
                "ERROR",
                "הקמת המנהרה החדשה נכשלה (${failure.message}); משחזר את המנהרה הקודמת.",
            )
            try {
                startFilteringInternal(
                    startId,
                    overrideFullTraffic = previous.fullTraffic,
                    overrideStrictNetFree = previous.strictNetFree,
                )
                publishStatus(
                    if (previous.fullTraffic) ManulVpnRunState.RUNNING_FULL
                    else ManulVpnRunState.DOWNGRADED_SPLIT,
                    "rollback: ${failure.message ?: ""}",
                )
            } catch (rollbackFailure: Exception) {
                (application as ManulApplication).recordLog(
                    "ERROR", "גם שחזור המנהרה הקודמת נכשל: ${rollbackFailure.message}",
                )
                throw failure
            }
        }
    }

    private fun startFilteringInternal(
        startId: Int,
        overrideFullTraffic: Boolean?,
        overrideStrictNetFree: Boolean?,
    ) {
        stopFiltering(removeNotification = false)
        val preferences = (application as ManulApplication).securePreferences
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            (application as ManulApplication).recordLog("WARN", "שיוך DNS לאפליקציות דורש Android 10 ומעלה; VPN מקומי נשאר זמין.")
        }
        val selectedUnderlyingNetworks = refreshUnderlyingNetworks()
        // Mode switches are read directly: a reconfigure right after a
        // toggle must not resurrect the stale snapshot's mode. A dirty
        // snapshot is likewise ignored for app modes below.
        val snapshot = policySnapshot?.takeIf { !policyDirty.get() }
        // DNS-only by design (battery): the tunnel routes only the
        // DNS server address; all other traffic bypasses it. A stale
        // full-traffic preference from older builds is cleared and
        // never honored again.
        if (preferences.getBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)) {
            preferences.edit()
                .putBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)
                .putBoolean("dns_blocked_owns_full", false)
                .commit()
            (application as ManulApplication).recordLog(
                "INFO", "מנוע מלא כובה: ה-VPN המקומי מעביר רק DNS.",
            )
        }
        val strictNetFree = overrideStrictNetFree
            ?: preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
        // Regular filtering stays DNS-only for battery. Strict is the
        // one mode that promises near-total blocking, so only Strict
        // runs the full-traffic engine (direct IPs, DoH/DoT, QUIC).
        val requestedFullTraffic = overrideFullTraffic ?: strictNetFree
        // Prefer the background snapshot; only the very first start (before
        // the first background refresh) scans encrypted preferences.
        val appModes = snapshot?.appModes ?: preferences.all.entries
            .filter { it.key.startsWith("dns_filter_app_mode_") }
            .mapNotNull { (key, value) ->
                DnsAppMode.entries.firstOrNull { it.name == value }
                    ?.let { key.removePrefix("dns_filter_app_mode_") to it }
            }.toMap()
        val appRulePackages = snapshot?.appBlockedDomains?.keys ?: preferences.all.keys
            .filter { it.startsWith("dns_filter_app_domains_") }
            .map { it.removePrefix("dns_filter_app_domains_") }.toSet()
        val excludedPackages = appModes.filterValues { it == DnsAppMode.EXCLUDED }.keys
        // Strict full-traffic focus: browsers + known risk apps + apps the
        // user blocked or gave per-app rules. EXCLUDED apps stay out.
        // With Strict NetFree on there is no focus: every app enters, so
        // nothing can walk around the strict guarantee.
        val focusedPackages: Set<String> = if (requestedFullTraffic && !strictNetFree) {
            (DnsFilterPolicy.knownBrowserPackages + DnsFilterPolicy.knownRiskPackages +
                installedBrowserPackages() +
                appModes.filterValues { it == DnsAppMode.BLOCKED }.keys +
                appRulePackages - excludedPackages - packageName -
                DnsFilterPolicy.playInstallChainPackages)
        } else {
            emptySet()
        }

        // Returns the builder and how many focused apps were accepted.
        // Android treats "no allowed apps" as "all apps", so a strict
        // tunnel with zero accepted apps must never be established: the
        // caller downgrades to split-tunnel DNS instead of silently
        // proxying every app.
        fun makeBuilder(fullTraffic: Boolean, withIpv6: Boolean): Pair<Builder, Int> {
            val builder = Builder()
                .setSession(if (fullTraffic) "Manul Strict Full Traffic" else "Manul DNS")
                .setMtu(1500)
                .addAddress(TUN_ADDRESS, 32)
                .addDnsServer(DNS_ADDRESS)
            // Declare the physical underlay before establish(), not only
            // after: with no underlay declared at establish time some
            // devices treat the tunnel itself as the tethering upstream,
            // and hotspot clients lose internet the moment the VPN turns
            // on (their forwarded traffic is not app traffic and this
            // tunnel does not forward it). Tethering must stay on the
            // physical network; only this phone's apps enter the tunnel.
            if (selectedUnderlyingNetworks.isNotEmpty()) {
                builder.setUnderlyingNetworks(selectedUnderlyingNetworks)
            }
            var focusedAdded = 0
            if (fullTraffic) {
                // Focused apps' packets enter the tunnel and are proxied
                // in userspace by FullTrafficEngine, checked per
                // connection (app mode + domain), not only at DNS time.
                // IPv6 included so they cannot walk around the filter on
                // a v6 network. Non-focused apps bypass entirely.
                builder.addRoute("0.0.0.0", 0)
                // Full mode only (default split-tunnel untouched):
                // inherit the underlying network's metered state so
                // focused apps are not throttled as if on a metered
                // VPN, and keep LAN/private destinations off the
                // userspace proxy entirely (API 33+ split tunneling).
                // setMetered is API 29+; minSdk is 26.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    builder.setMetered(false)
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    listOf(
                        "10.0.0.0" to 8, "172.16.0.0" to 12,
                        "192.168.0.0" to 16, "169.254.0.0" to 16,
                    ).forEach { (address, prefix) ->
                        runCatching {
                            builder.excludeRoute(
                                android.net.IpPrefix(
                                    InetAddress.getByName(address), prefix,
                                ),
                            )
                        }
                    }
                    if (withIpv6) {
                        runCatching {
                            builder.excludeRoute(
                                android.net.IpPrefix(
                                    InetAddress.getByName("fe80::"), 10,
                                ),
                            )
                        }
                    }
                }
                if (withIpv6) {
                    builder.addAddress(TUN_ADDRESS_V6, 128)
                    builder.addDnsServer(DNS_ADDRESS_V6)
                    builder.addRoute("::", 0)
                }
                if (!strictNetFree) {
                    focusedPackages.forEach { focusedPackage ->
                        try {
                            builder.addAllowedApplication(focusedPackage)
                            focusedAdded++
                        } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
                            // Known browser/risk package not installed: skip.
                        }
                    }
                }
            } else {
                // Default split-tunnel: only the DNS server address is
                // routed into the tunnel; all other traffic (TCP, UDP,
                // QUIC, direct IPs) bypasses it untouched.
                builder.addRoute(DNS_ADDRESS, 32)
                if (!strictNetFree) {
                    (excludedPackages + DnsFilterPolicy.playInstallChainPackages)
                        .forEach { excludedPackage ->
                        try {
                            builder.addDisallowedApplication(excludedPackage)
                        } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
                            (application as ManulApplication).recordLog(
                                "WARN", "דילוג על אפליקציה שאינה מותקנת: $excludedPackage",
                            )
                        }
                    }
                }
            }
            return builder to focusedAdded
        }

        fun establish(fullTraffic: Boolean, withIpv6: Boolean): ParcelFileDescriptor? {
            val (builder, focusedAdded) = makeBuilder(fullTraffic, withIpv6)
            if (fullTraffic && !strictNetFree && focusedAdded == 0) return null
            return try {
                builder.establish()
            } catch (error: Exception) {
                null
            }
        }

        // Some devices/networks reject an IPv6 tunnel; fall back to
        // IPv4-only strict traffic, and if even that cannot open, to
        // split-tunnel DNS, instead of losing the VPN entirely.
        var effectiveFullTraffic = requestedFullTraffic
        var descriptor: ParcelFileDescriptor? = null
        if (requestedFullTraffic) {
            descriptor = establish(fullTraffic = true, withIpv6 = true)
            if (descriptor == null) {
                (application as ManulApplication).recordLog(
                    "WARN", "מנהרת Strict עם IPv6/מיקוד אפליקציות נדחתה; מנסה IPv4 בלבד.",
                )
                descriptor = establish(fullTraffic = true, withIpv6 = false)
            }
            if (descriptor == null && strictNetFree) {
                // Fail closed: silently downgrading Strict to DNS-only
                // would leave direct-IP/DoH bypasses while the switch
                // still promises near-total blocking.
                error("Strict full-traffic tunnel could not be established.")
            }
            if (descriptor == null) {
                effectiveFullTraffic = false
            }
        }
        if (!effectiveFullTraffic) {
            descriptor = establish(fullTraffic = false, withIpv6 = false)
        }
        val establishedDescriptor = descriptor
            ?: error("Android refused to establish the Local VPN.")

        val newSession = TunnelSession(establishedDescriptor, startId, effectiveFullTraffic, strictNetFree)
        if (effectiveFullTraffic) {
            newSession.trafficEngine = FullTrafficEngine(
                scope = newSession.scope,
                // The engine exists only in opt-in strict mode, which is
                // the only mode that blocks QUIC / DoH / 853 bypass.
                strictBypassBlocking = true,
                writePacket = { packet -> writeRawPacket(newSession, packet) },
                protectSocket = { socket -> protect(socket) },
                protectDatagram = { socket -> protect(socket) },
                underlyingNetwork = { upstream.network },
                ownerPackages = { protocol, src, srcPort, dst, dstPort ->
                    // Always attribute in full-traffic (Strict) mode:
                    // the domain is not known when a flow starts, and
                    // Manul's exact infrastructure hosts are exempt
                    // only for Manul itself. Skipping attribution when
                    // no per-app rule existed made that exemption
                    // unreachable and Strict blocked Manul's own
                    // update chain (#193).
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
                // The selected Private DNS host must stay reachable on
                // 853 through the tunnel while it is being activated
                // (Android's connectivity check runs in this process)
                // and while it is the system resolver. A flow whose
                // domain is not learned yet is allowed only during the
                // activation window; afterwards the exact host must
                // match, so other DoT servers stay blocked in Strict.
                allowDnsOverTls = { domain ->
                    val policy = policySnapshot
                    policy != null && if (domain != null) {
                        policy.isPrivateDnsExempt(domain)
                    } else {
                        policy.privateDnsHost != null &&
                            policy.privateDnsActivatingUntilMillis >
                            System.currentTimeMillis()
                    }
                },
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
        publishStatus(
            when {
                effectiveFullTraffic -> ManulVpnRunState.RUNNING_FULL
                requestedFullTraffic -> ManulVpnRunState.DOWNGRADED_SPLIT
                else -> ManulVpnRunState.RUNNING_SPLIT
            },
            if (requestedFullTraffic && !effectiveFullTraffic) {
                "strict full-traffic unavailable; split-tunnel DNS only"
            } else {
                ""
            },
        )
        refreshNetworkStatus(newSession, null)
        // Event-driven background load after establish (policy, lists,
        // NetFree state); no periodic polling from here on.
        scheduleBackgroundRefresh()
        launchNetFreeCheck(newSession)
    }

    /** Installed browsers, resolved dynamically for the strict focus. */
    private fun installedBrowserPackages(): Set<String> = try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        @Suppress("DEPRECATION")
        packageManager.queryIntentActivities(
            intent,
            android.content.pm.PackageManager.MATCH_ALL,
        ).mapNotNull { it.activityInfo?.packageName }.toSet()
    } catch (error: RuntimeException) {
        emptySet()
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
                    if (now - lastCapacityWarningMillis >= WARNING_THROTTLE_MILLIS) {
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
                            reportPacketProblem("עיבוד חבילת DNS נכשל: ${error.message}")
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
                reportPacketProblem("עיבוד חבילת DNS נכשל: ${error.message}")
            }
        }
        if (current.active.get()) {
            (application as ManulApplication).recordLog("ERROR", "DNS tunnel reader stopped unexpectedly.")
            stopSelf(current.startId)
        }
    }

    /** Packet-path errors are logged at most once per throttle window. */
    private fun reportPacketProblem(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastPacketWarningMillis >= WARNING_THROTTLE_MILLIS) {
            lastPacketWarningMillis = now
            (application as ManulApplication).recordLog("ERROR", message)
        }
    }

    private suspend fun processIpv4Packet(
        current: TunnelSession,
        query: VpnDnsPacket,
        question: DnsQuestion,
        preferences: android.content.SharedPreferences,
    ) {
        val policy = policySnapshot
        // Per-app attribution is two IPC calls per query. Skip it when
        // no per-app rule is configured (the common case) -- except for
        // Manul's exact infrastructure hosts, whose exemption applies
        // only to Manul itself and is unreachable unattributed (#193).
        val packageNames = if (policy == null ||
            DnsFilterPolicy.needsOwnerAttribution(policy.hasPerAppRules, question.domain)
        ) {
            connectionPackages(
                InetAddress.getByAddress(query.source), query.sourcePort,
                InetAddress.getByAddress(query.destination), query.destinationPort,
            )
        } else {
            emptyList()
        }
        // Switch changes are applied by the preference-change listener's
        // debounced background refresh; the packet path never triggers
        // preference decryption or list loading.
        val netFreeDetected = cachedNetFreeDetected
        val decision = if (policy != null) {
            DnsFilterPolicy.evaluate(policy, packageNames, question.domain, netFreeDetected, activeBlocklistIndex)
        } else {
            DnsFilterPolicy.evaluate(preferences, packageNames, question.domain, netFreeDetected, activeBlocklistIndex)
        }
        // No logging per packet: only blocks and errors are recorded
        // (throttled in logDns); allowed queries never touch Room.
        var logAction: String? = if (decision.blocked) {
            "${decision.action} — ${decision.reason}"
        } else {
            null
        }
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
        logAction?.let { action ->
            val logPackage = packageNames.takeIf { it.isNotEmpty() }?.joinToString(",") ?: "—"
            current.scope.launch { logDns(current, logPackage, question.domain, action) }
        }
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
        val transportMode = policySnapshot?.transportMode
            ?: DnsFilterPolicy.transportMode(preferences)
        val key = "${question.domain}|${question.qtype}|$qclass|strict=$strict|netfree=$netFreeDetected|dns=$transportMode"
        responseCache.get(key)?.let { cached ->
            return withTransactionId(cached, query)
        }
        val mine = CompletableDeferred<ByteArray?>()
        val existing = inFlightQueries.putIfAbsent(key, mine)
        if (existing != null) {
            val shared = withTimeoutOrNull(DOH_TIMEOUT_MILLIS + 1_000L) { existing.await() }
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
        // LRU eviction past the bound; TTL is the answer's own (capped).
        responseCache.put(key, response, ttlSeconds * 1_000L)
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
            uidPackagesCache.get(uid)
                ?: packageManager.getPackagesForUid(uid)?.toList().orEmpty().also {
                    if (it.isEmpty()) {
                        reportUnknownOwnerUid("לא נמצאה אפליקציה עבור UID של בקשת DNS.")
                    } else {
                        // TTL: a UID can be reused after uninstall/reinstall.
                        uidPackagesCache.put(uid, it, UID_PACKAGES_CACHE_TTL_MILLIS)
                    }
                }
        } catch (error: IllegalArgumentException) {
            reportUnknownOwnerUid("לא ניתן לשייך בקשת DNS לאפליקציה: ${error.message}")
            emptyList()
        } catch (error: SecurityException) {
            reportPacketProblem("אין הרשאה לזהות אפליקציית DNS: ${error.message}")
            emptyList()
        }
    }

    private fun reportUnknownOwnerUid(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastOwnerUidWarningMillis >= WARNING_THROTTLE_MILLIS) {
            lastOwnerUidWarningMillis = now
            (application as ManulApplication).recordLog("WARN", message)
        }
    }

    // NetFree state is refreshed only by events (tunnel start and
    // network-change callbacks); queries never trigger a check and
    // there is no polling loop.

    /** True only when a capability the underlay logic uses changed. */
    private fun capabilitiesChanged(
        current: TunnelSession,
        network: Network,
        capabilities: NetworkCapabilities,
        callbackName: String,
    ): Boolean {
        var signature = 0
        val relevantCapabilities = intArrayOf(
            NetworkCapabilities.NET_CAPABILITY_INTERNET,
            NetworkCapabilities.NET_CAPABILITY_VALIDATED,
            NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED,
            NetworkCapabilities.NET_CAPABILITY_NOT_VPN,
            NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
        )
        relevantCapabilities.forEachIndexed { index, capability ->
            if (capabilities.hasCapability(capability)) signature = signature or (1 shl index)
        }
        val relevantTransports = intArrayOf(
            NetworkCapabilities.TRANSPORT_WIFI,
            NetworkCapabilities.TRANSPORT_CELLULAR,
            NetworkCapabilities.TRANSPORT_ETHERNET,
            NetworkCapabilities.TRANSPORT_VPN,
        )
        relevantTransports.forEachIndexed { index, transport ->
            if (capabilities.hasTransport(transport)) {
                signature = signature or (1 shl (relevantCapabilities.size + index))
            }
        }
        return current.capabilitySignatures.put("$callbackName:$network", signature) != signature
    }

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
                if (capabilitiesChanged(current, network, networkCapabilities, "default")) {
                    refreshNetworkStatus(current, network)
                }
            }

            override fun onLost(network: Network) {
                current.capabilitySignatures.keys.removeAll { it.endsWith(":$network") }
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
                if (capabilitiesChanged(current, network, networkCapabilities, "physical")) {
                    refreshPhysicalNetwork(current, network, capabilities = networkCapabilities)
                }
            }

            override fun onLost(network: Network) {
                current.capabilitySignatures.keys.removeAll { it.endsWith(":$network") }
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
        // A hotspot downstream also looks like validated Wi-Fi; it must
        // never replace cellular as the underlay (see candidates filter).
        val preferWifi = candidate?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
            candidate.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            candidate.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED) &&
            !isTetheringDownstream(connectivity, network) &&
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
        var upstreamChanged = false
        synchronized(networkLock) {
            if (session !== current || !current.active.get()) return
            val previous = upstream
            val underlyingNetworks = refreshUnderlyingNetworks(activeNetwork, lost, updatedNetwork, properties)
            if (previous != upstream) {
                upstreamChanged = true
                current.networkRevision.incrementAndGet()
                // Unknown until the event-driven check below reports — not
                // "not NetFree", which used to NXDOMAIN everything after
                // each network change.
                cachedNetFreeDetected = null
                responseCache.clear()
                synchronized(current.sockets) { current.sockets.forEach { it.close() } }
                synchronized(current.tcpSockets) { current.tcpSockets.forEach { runCatching { it.close() } } }
                updateHotspotRestriction(false)
                if (previous.network != upstream.network &&
                    !setUnderlyingNetworks(underlyingNetworks.takeIf { it.isNotEmpty() })
                ) {
                    (application as ManulApplication).recordLog("WARN", "Android did not accept the updated VPN underlay.")
                }
            }
        }
        // Network event: re-check NetFree state for the new underlay (or
        // retry a check whose result was discarded) without polling.
        if (upstreamChanged || cachedNetFreeDetected == null) {
            launchNetFreeCheck(current)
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
                        updateHotspotRestriction(isNetFree)
                    }
                }
            } finally {
                current.netFreeCheckRunning.set(false)
                // If the network changed mid-check the result was
                // discarded; that change event re-checks once for the new
                // network instead of waiting for a polling tick.
                if (current.active.get() && revision != current.networkRevision.get()) {
                    launchNetFreeCheck(current)
                }
            }
        }
    }

    /**
     * True for a tethering downstream interface (the hotspot/USB/Bluetooth
     * side serving other devices), by interface name. Such a network is
     * never a valid VPN underlay. Wi-Fi client interfaces (wlan0) and
     * cellular (rmnet/ccmni) do not match.
     */
    private fun isTetheringDownstream(
        connectivity: ConnectivityManager,
        network: Network,
    ): Boolean {
        val iface = connectivity.getLinkProperties(network)?.interfaceName
            ?.lowercase() ?: return false
        return iface.startsWith("ap") || iface.startsWith("softap") ||
            iface.startsWith("swlan") || iface.startsWith("rndis") ||
            iface.startsWith("usb") || iface.startsWith("bt-pan") ||
            iface.startsWith("pan") || iface.startsWith("ncm")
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
            // Never pick a tethering downstream (the hotspot itself) or a
            // restricted carrier network as the VPN underlay: declaring
            // the hotspot as underlay makes a loop (hotspot upstream =
            // VPN, VPN underlay = hotspot) and hotspot clients lose
            // internet as soon as the VPN turns on. A real underlay is
            // an unrestricted internet network (cellular/Wi-Fi client/
            // Ethernet), matching NetworkRequest's default capabilities.
            network != lost && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED) &&
                !isTetheringDownstream(connectivity, network)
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

    /**
     * Forwards one already-allowed DNS query. Policy is evaluated by
     * the caller before this point, so blocked domains never reach
     * any upstream resolver and are never sent to DoH.
     *
     * DOH_443 mode sends allowed-domain DNS through DNS-over-HTTPS on
     * port 443 (for routers blocking 53/853); website traffic itself
     * still goes through the normal VPN/connection with filtering.
     * In Strict/NetFree state, non-permanent domains stay on the
     * physical network DNS so NetFree filtering is not bypassed.
     * Permanent GitHub/Supabase names fall back to DoH in every mode
     * when regular DNS fails, so updates/sync keep working.
     */
    private fun forwardDns(
        current: TunnelSession,
        query: ByteArray,
        question: DnsQuestion,
        preferences: android.content.SharedPreferences,
        netFreeDetected: Boolean?,
    ): ByteArray? {
        val strict = policySnapshot?.strictNetFree
            ?: preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
        val mode = policySnapshot?.transportMode
            ?: DnsFilterPolicy.transportMode(preferences)
        // Already policy-approved by the caller; exact infrastructure
        // hosts additionally get the DoH fallback / longer budget.
        val permanent = DnsFilterPolicy.isPermanentAllowed(question.domain) ||
            PermanentHttps.isPermanentHost(question.domain)
        val dohForAllowed = mode == DnsFilterPolicy.DnsTransportMode.DOH_443 &&
            (permanent || (!strict && netFreeDetected == false))
        if (dohForAllowed) {
            forwardDnsDoh(current, query, question)?.let { return it }
            // DoH failed (443 may also be blocked): try regular DNS
            // before giving up, then report clearly in Hebrew.
            forwardDnsUdp(current, query, question, preferences, netFreeDetected)?.let { return it }
            reportUpstreamProblem(
                "אין חיבור DNS עבור ${question.domain}: גם DNS דרך HTTPS בפורט 443 " +
                    "וגם DNS רגיל לא הגיבו בזמן. הסיבה לא הוכחה (לא בהכרח חסימה בראוטר).",
            )
            return null
        }
        val udp = forwardDnsUdp(current, query, question, preferences, netFreeDetected)
        if (udp != null) return udp
        if (permanent) {
            forwardDnsDoh(current, query, question)?.let { return it }
            reportUpstreamProblem(
                "אין חיבור ל־${question.domain}: ה־DNS הרגיל לא הגיב בזמן וגם " +
                    "DNS דרך HTTPS בפורט 443 לא הצליח. הסיבה לא הוכחה.",
            )
        }
        return null
    }

    private fun forwardDnsDoh(
        current: TunnelSession,
        query: ByteArray,
        question: DnsQuestion,
    ): ByteArray? {
        if (!current.active.get()) return null
        return try {
            val selected = upstream
            val response = DohClient.resolveWire(
                query = query,
                timeoutMillis = DOH_TIMEOUT_MILLIS.toInt(),
                // protect() takes Manul's own DoH socket out of its
                // own tunnel: no loop, and the strict DoH block for
                // other apps cannot block Manul itself. Binding to
                // the physical underlay keeps it off the VPN network.
                protectSocket = { socket -> protect(socket) },
                bindNetwork = selected.network,
            )
            val returnedQuestion = DnsFilterPolicy.parseQuestion(
                response, response.size, allowResponse = true,
            )
            if (response.size !in 12..65535 ||
                VpnPacketCodec.readU16(response, 0) != VpnPacketCodec.readU16(query, 0) ||
                VpnPacketCodec.readU16(response, 2) and 0x8000 == 0 ||
                returnedQuestion == null || returnedQuestion.domain != question.domain ||
                returnedQuestion.qtype != question.qtype ||
                VpnPacketCodec.readU16(response, returnedQuestion.questionEnd - 2) !=
                VpnPacketCodec.readU16(query, question.questionEnd - 2)
            ) {
                reportUpstreamProblem("תשובת DNS דרך HTTPS לא תקינה עבור ${question.domain}.")
                null
            } else {
                response
            }
        } catch (error: Exception) {
            if (current.active.get()) {
                reportUpstreamProblem(
                    "DNS דרך HTTPS בפורט 443 לא הגיב עבור ${question.domain}: ${error.message}",
                )
            }
            null
        }
    }

    private fun forwardDnsUdp(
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
        var resolvers = resolversFor(selected).let { list ->
            val good = lastGoodResolver
            if (good == null) list
            else list.sortedByDescending { it.hostAddress == good }
        }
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
        // Permanent infrastructure names (GitHub updates, Supabase)
        // get a longer budget: the short browsing budget turned a
        // merely slow upstream resolver into SERVFAIL for an uncached
        // api.github.com while cached browsing kept working, which
        // then surfaced as "no internet / DNS blocked in the router".
        // Already policy-approved by the caller; exact infrastructure
        // hosts additionally get the DoH fallback / longer budget.
        val permanent = DnsFilterPolicy.isPermanentAllowed(question.domain) ||
            PermanentHttps.isPermanentHost(question.domain)
        val totalTimeoutMillis =
            if (permanent) PERMANENT_DNS_TIMEOUT_MILLIS else DNS_TIMEOUT_MILLIS
        val perResolverCapMillis =
            if (permanent) PERMANENT_PER_RESOLVER_TIMEOUT_MILLIS
            else PER_RESOLVER_TIMEOUT_MILLIS
        val deadline = System.nanoTime() + totalTimeoutMillis * 1_000_000L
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
                            perResolverCapMillis,
                        ).toInt().coerceAtLeast(1)
                        socket.send(DatagramPacket(query, query.size))
                        val buffer = dnsResponseBuffer.get()!!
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
                        if (VpnPacketCodec.isTruncatedDnsResponse(bytes)) {
                            // Large answer truncated over UDP. The
                            // client would retry over TCP to the
                            // tunnel DNS address, which split-tunnel
                            // mode does not serve, so retry upstream
                            // over DNS-over-TCP ourselves and return
                            // the full answer.
                            val tcpTimeout = maxOf(
                                (deadline - System.nanoTime()) / 1_000_000L,
                                if (permanent) {
                                    PERMANENT_DNS_TCP_TIMEOUT_MILLIS
                                } else {
                                    DNS_TCP_TIMEOUT_MILLIS
                                },
                            )
                            val tcpBytes = forwardDnsTcp(
                                current, resolver, selected.network,
                                query, question, tcpTimeout,
                            )
                            lastGoodResolver = resolver.hostAddress
                            return tcpBytes
                        }
                        lastGoodResolver = resolver.hostAddress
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

    /**
     * DNS-over-TCP retry to the same resolver after a truncated UDP
     * answer: two-byte length-prefixed query and response, validated
     * exactly like the UDP answer. Throws IOException on any failure
     * so the caller fails over to the next resolver.
     */
    private fun forwardDnsTcp(
        current: TunnelSession,
        resolver: InetAddress,
        network: Network?,
        query: ByteArray,
        question: DnsQuestion,
        timeoutMillis: Long,
    ): ByteArray {
        val timeout = timeoutMillis.coerceIn(1L, 30_000L).toInt()
        val socket = java.net.Socket()
        synchronized(current.tcpSockets) {
            if (!current.active.get()) {
                runCatching { socket.close() }
                throw java.io.IOException("DNS tunnel is no longer active.")
            }
            current.tcpSockets.add(socket)
        }
        try {
            if (!protect(socket)) {
                throw java.io.IOException("Could not protect the upstream DNS TCP socket.")
            }
            network?.bindSocket(socket)
            socket.connect(InetSocketAddress(resolver, DNS_PORT), timeout)
            socket.soTimeout = timeout
            socket.getOutputStream().apply {
                write(VpnPacketCodec.dnsTcpFrame(query))
                flush()
            }
            val input = java.io.DataInputStream(socket.getInputStream())
            val length = input.readUnsignedShort()
            if (length !in 12..65535) {
                throw java.io.IOException("Invalid DNS-over-TCP response length.")
            }
            val bytes = ByteArray(length)
            input.readFully(bytes)
            val returnedQuestion =
                DnsFilterPolicy.parseQuestion(bytes, bytes.size, allowResponse = true)
            if (VpnPacketCodec.readU16(bytes, 0) != VpnPacketCodec.readU16(query, 0) ||
                VpnPacketCodec.readU16(bytes, 2) and 0x8000 == 0 ||
                VpnPacketCodec.isTruncatedDnsResponse(bytes) ||
                returnedQuestion == null || returnedQuestion.domain != question.domain ||
                returnedQuestion.qtype != question.qtype ||
                VpnPacketCodec.readU16(bytes, returnedQuestion.questionEnd - 2) !=
                VpnPacketCodec.readU16(query, question.questionEnd - 2)
            ) throw java.io.IOException("Invalid upstream DNS-over-TCP response.")
            return bytes
        } finally {
            synchronized(current.tcpSockets) { current.tcpSockets.remove(socket) }
            runCatching { socket.close() }
        }
    }

    private fun reportUpstreamProblem(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastUpstreamWarningMillis >= WARNING_THROTTLE_MILLIS) {
            lastUpstreamWarningMillis = now
            (application as ManulApplication).recordLog("WARN", message)
        }
    }

    /**
     * Records a block/error only — allowed packets are never logged.
     * Apps retry blocked/failed names aggressively; keep the first
     * occurrence of each domain+outcome per throttle window (bounded
     * LRU+TTL, so the throttle itself cannot grow without limit).
     */
    private suspend fun logDns(current: TunnelSession, packageName: String, domain: String, action: String) {
        if (!current.active.get()) return
        val throttleKey = "$domain|$action"
        if (dnsLogThrottle.get(throttleKey) != null) return
        dnsLogThrottle.put(throttleKey, true, DNS_LOG_THROTTLE_MILLIS)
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
                    reportPacketProblem("כתיבת חבילת תנועה נכשלה: ${error.message}")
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
                DnsFilterPolicy.evaluate(policy, packages, domain, netFreeDetected, activeBlocklistIndex)
            } else {
                DnsFilterPolicy.evaluate(preferences, packages, domain, netFreeDetected, activeBlocklistIndex)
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
        return ipDomainCache.get(key)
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
                    ipDomainCache.put(
                        ip.hostAddress ?: return@repeat,
                        question.domain,
                        ttl.coerceIn(MIN_CACHE_SECONDS, MAX_CACHE_SECONDS) * 1_000L,
                    )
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
            DnsFilterPolicy.evaluate(policy, packages, question.domain, cachedNetFreeDetected, activeBlocklistIndex)
        } else {
            DnsFilterPolicy.evaluate(preferences, packages, question.domain, cachedNetFreeDetected, activeBlocklistIndex)
        }
        var logAction: String? = if (decision.blocked) {
            "${decision.action} — ${decision.reason}"
        } else {
            null
        }
        val response = when {
            decision.blocked -> DnsFilterPolicy.nxDomain(payload, question)
            decision.forwardedDomain != question.domain ->
                VpnPacketCodec.safeSearchResponse(payload, question.questionEnd, question.qtype, decision.forwardedDomain)
                    ?: run {
                        logAction = "שגיאת DNS — יעד חיפוש בטוח לא מוכר: ${decision.forwardedDomain}"
                        VpnPacketCodec.dnsResponse(payload, question.questionEnd, 2)
                    }
            else -> forwardDnsCached(current, payload, question, preferences, cachedNetFreeDetected)
                ?: run {
                    logAction = "שגיאת DNS — שרת ה-DNS לא הגיב בזמן (לא חסימת מדיניות)"
                    VpnPacketCodec.dnsResponse(payload, question.questionEnd, 2)
                }
        }
        // Blocks/errors only; allowed DNS is never logged per packet.
        logAction?.let { action ->
            val logPackage = packages.takeIf { it.isNotEmpty() }?.joinToString(",") ?: "—"
            current.scope.launch { logDns(current, logPackage, question.domain, action) }
        }
        return response
    }

    private fun writeResponse(current: TunnelSession, query: VpnDnsPacket, dns: ByteArray) {
        val packet = VpnPacketCodec.ipv4Response(query, dns)
        if (packet == null) {
            reportPacketProblem("DNS response exceeds the IPv4 packet limit.")
            return
        }
        synchronized(current.writeLock) {
            if (!current.active.get()) return
            try {
                current.output.write(packet)
            } catch (error: java.io.IOException) {
                if (current.active.get()) {
                    reportPacketProblem("כתיבת תשובת DNS נכשלה: ${error.message}")
                }
            }
        }
    }

    private fun stopFiltering(removeNotification: Boolean = true) {
        DohClient.closePool()
        val current = synchronized(networkLock) {
            val old = session
            session = null
            old?.active?.set(false)
            cachedNetFreeDetected = null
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
            synchronized(current.tcpSockets) { current.tcpSockets.forEach { runCatching { it.close() } } }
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

    private fun publishStatus(state: ManulVpnRunState, detail: String = "") {
        mutableStatus.value = ManulVpnStatus(state, detail)
    }

    /**
     * Automatic DISALLOW_CONFIG_VPN while filtering is wanted, so the
     * VPN profile cannot be deleted/changed in Android Settings.
     * Best-effort by design: a lock failure is logged but never
     * blocks Manul's own tunnel from starting or stopping (reconcile
     * makes Manul the always-on VPN before adding the restriction,
     * and releases only the filtering source's own claim on stop —
     * a pre-existing manual/external lock is restored exactly).
     */
    private fun syncVpnConfigLock(filteringEnabled: Boolean) {
        runCatching {
            SettingPolicyEnforcementManager.setVpnFilteringRestriction(
                this, filteringEnabled,
            )
        }.onFailure { error ->
            (application as ManulApplication).recordLog(
                "ERROR",
                if (filteringEnabled) {
                    "נעילת הגדרות VPN האוטומטית לא הופעלה: ${error.message}"
                } else {
                    "שחרור נעילת הגדרות VPN האוטומטית נכשל: ${error.message}"
                },
            )
        }
    }

    companion object {
        @Volatile
        private var activeService: java.lang.ref.WeakReference<ManulVpnService>? = null

        /**
         * Serializes the blocking prepare (Private DNS off + VPN
         * settings lock + always-on assignment) against the blocking
         * teardown restore, across service instances. Without it, a
         * quick off-after-on let the restore run before the prepare
         * had even taken its snapshot: restore found nothing, then
         * prepare finished and left Private DNS off and VPN settings
         * locked with filtering off. The generation makes only the
         * newest intent apply its side effects; superseded prepare /
         * teardown work that was queued behind the mutex is skipped.
         */
        private val lifecycleMutex = Mutex()
        private val lifecycleGeneration = AtomicLong(0)
        private const val SUPERSEDED = "\u0000superseded"

        /**
         * Keeps Manul's own permanent-infrastructure / DoH sockets out
         * of Manul's own VPN tunnel. Without a running tunnel there is
         * nothing to bypass, so the socket is already direct.
         */
        fun protectInfrastructureSocket(socket: java.net.Socket): Boolean {
            val service = activeService?.get() ?: return true
            if (service.session?.active?.get() != true) return true
            return runCatching { service.protect(socket) }.getOrDefault(false)
        }

        /** True while Manul's own tunnel is actually established. */
        fun isTunnelActive(): Boolean =
            activeService?.get()?.session?.active?.get() == true

        /**
         * Physical underlay network for permanent-infrastructure
         * sockets, so they can be bound off the VPN network exactly
         * like the tunnel's own DoH forwarding already is. Null when
         * no tunnel is up (the default network is already direct).
         */
        fun infrastructureNetwork(): Network? {
            val service = activeService?.get() ?: return null
            if (service.session?.active?.get() != true) return null
            return service.upstream.network
        }

        private val mutableStatus = MutableStateFlow(ManulVpnStatus())

        /** Real tunnel state for the UI; switches alone never prove it. */
        val status: StateFlow<ManulVpnStatus> = mutableStatus.asStateFlow()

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
        private const val PERMANENT_DNS_TIMEOUT_MILLIS = 4_000L
        private const val DOH_TIMEOUT_MILLIS = 5_000L
        private const val PER_RESOLVER_TIMEOUT_MILLIS = 700L
        private const val PERMANENT_PER_RESOLVER_TIMEOUT_MILLIS = 1_500L
        // DNS-over-TCP retry budget after a truncated UDP answer.
        private const val DNS_TCP_TIMEOUT_MILLIS = 2_500L
        private const val PERMANENT_DNS_TCP_TIMEOUT_MILLIS = 4_000L
        // Event-driven refresh debounce + warning throttle. There is no
        // periodic polling interval anymore, and no wake lock is held.
        private const val REFRESH_DEBOUNCE_MILLIS = 300L
        private const val WARNING_THROTTLE_MILLIS = 60_000L
        private const val MAX_CACHED_RESPONSES = 2_048
        private const val MAX_CACHED_IP_DOMAINS = 4_096
        private const val MAX_CACHED_UID_PACKAGES = 512
        private const val MAX_LOG_THROTTLE_ENTRIES = 1_024
        private const val UID_PACKAGES_CACHE_TTL_MILLIS = 10 * 60_000L
        private const val MIN_CACHE_SECONDS = 5L
        private const val MAX_CACHE_SECONDS = 300L
        private const val NEGATIVE_CACHE_SECONDS = 30L
        private const val DNS_LOG_THROTTLE_MILLIS = 30_000L
        // Reused per forwarding thread instead of a fresh 64KB
        // allocation for every uncached query.
        private val dnsResponseBuffer = ThreadLocal.withInitial { ByteArray(65535) }

    }
}
