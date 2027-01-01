package com.manul.lock

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsFilterPolicyTest {
    @Test
    fun domainRulesMatchOnlyTheDomainAndItsSubdomains() {
        assertTrue(DnsFilterPolicy.matchesDomain("video.example.com", "example.com"))
        assertTrue(DnsFilterPolicy.matchesDomain("example.com", "*.example.com"))
        assertFalse(DnsFilterPolicy.matchesDomain("notexample.com", "example.com"))
        assertEquals("example.com", DnsFilterPolicy.normalizeDomain(" *.Example.com. "))
    }

    @Test
    fun essentialConnectivityDomainsBypassOnlyAdsAndTrackerLists() {
        val ads = DnsFilterPolicy.categories.first { it.id == "ads_trackers" }
        val malware = DnsFilterPolicy.categories.first { it.id == "phishing_malware" }
        val rules = setOf("gstatic.com", "google.com", "googleapis.com", "googleusercontent.com")

        listOf(
            "connectivitycheck.gstatic.com",
            "clients3.google.com",
            "googleapis.com",
            "storage.googleapis.com",
            "lh3.googleusercontent.com",
        ).forEach { domain ->
            assertFalse(DnsFilterPolicy.categoryBlocksDomain(ads, domain, rules))
            assertTrue(DnsFilterPolicy.categoryBlocksDomain(malware, domain, rules))
        }
        assertTrue(DnsFilterPolicy.categoryBlocksDomain(ads, "other.gstatic.com", rules))
        assertTrue(DnsFilterPolicy.categoryBlocksDomain(ads, "notclients3.google.com", rules))
    }

    @Test
    fun explicitBlacklistAndOtherCategoriesStillBlockEssentialDomains() {
        val ads = DnsFilterPolicy.categories.first { it.id == "ads_trackers" }
        val malware = DnsFilterPolicy.categories.first { it.id == "phishing_malware" }
        val values = mutableMapOf<String, Any>(
            DnsFilterPolicy.PREF_MASTER to true,
            ads.preferenceKey to true,
            ads.listKey to setOf("googleapis.com"),
        )
        val preferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getBoolean", "getString", "getStringSet" -> values[args[0] as String] ?: args[1]
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences

        fun blocked() = DnsFilterPolicy.evaluate(preferences, emptyList(), "storage.googleapis.com", true).blocked

        assertFalse(blocked())
        values[DnsFilterPolicy.PREF_BLACKLIST] = setOf("googleapis.com")
        values[DnsFilterPolicy.PREF_WHITELIST] = setOf("googleapis.com")
        assertTrue(blocked())
        values.remove(DnsFilterPolicy.PREF_BLACKLIST)
        assertFalse(blocked())
        values[DnsFilterPolicy.PREF_BLACKLIST] = setOf("googleapis.com")
        assertTrue(blocked())
        values.remove(DnsFilterPolicy.PREF_WHITELIST)
        values.remove(DnsFilterPolicy.PREF_BLACKLIST)
        values[malware.preferenceKey] = true
        values[malware.listKey] = setOf("googleapis.com")
        assertTrue(blocked())
        values.remove(malware.preferenceKey)
        values[DnsFilterPolicy.PREF_KEYWORDS] = setOf("storage")
        assertTrue(blocked())
        values.remove(DnsFilterPolicy.PREF_KEYWORDS)
        values[DnsFilterPolicy.appBlockedDomainsKey("example.app")] = setOf("googleapis.com")
        assertTrue(DnsFilterPolicy.evaluate(preferences, listOf("example.app"), "storage.googleapis.com", true).blocked)
        values.remove(DnsFilterPolicy.appBlockedDomainsKey("example.app"))
        values[DnsFilterPolicy.appModeKey("example.app")] = DnsAppMode.BLOCKED.name
        assertTrue(DnsFilterPolicy.evaluate(preferences, listOf("example.app"), "storage.googleapis.com", true).blocked)
        values[DnsFilterPolicy.PREF_STRICT_NETFREE] = true
        assertTrue(DnsFilterPolicy.evaluate(preferences, emptyList(), "storage.googleapis.com", false).blocked)
    }

    @Test
    fun playInstallChainDomainsAreNeverBlocked() {
        val values = mutableMapOf<String, Any>(
            DnsFilterPolicy.PREF_MASTER to true,
            DnsFilterPolicy.PREF_BLACKLIST to setOf(
                "google.com", "googleapis.com", "gvt1.com", "gstatic.com",
            ),
            DnsFilterPolicy.PREF_KEYWORDS to setOf("play", "google"),
            DnsFilterPolicy.PREF_STRICT_NETFREE to true,
            DnsFilterPolicy.appModeKey("com.android.vending") to DnsAppMode.BLOCKED.name,
        )
        val preferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getBoolean", "getString", "getStringSet" -> values[args[0] as String] ?: args[1]
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences

        listOf(
            "play.googleapis.com",
            "android.clients.google.com",
            "play.google.com",
            "rr1---sn.example.gvt1.com",
            "connectivitycheck.gstatic.com",
        ).forEach { domain ->
            assertFalse(
                domain,
                DnsFilterPolicy.evaluate(
                    preferences, listOf("com.android.vending"), domain, false,
                ).blocked,
            )
        }
        // The allowlist stays narrow: other Google domains still block.
        assertTrue(
            DnsFilterPolicy.evaluate(preferences, emptyList(), "storage.googleapis.com", false).blocked,
        )
    }

    @Test
    fun allSevenContentCategoriesAreOffByDefault() {
        assertEquals(7, DnsFilterPolicy.categories.size)
        val values = mapOf<String, Any>(DnsFilterPolicy.PREF_MASTER to true)
        val preferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getBoolean", "getString", "getStringSet" -> values[args[0] as String] ?: args[1]
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences

        DnsFilterPolicy.categories.forEach { category ->
            val domain = category.domains.first()
            assertFalse(DnsFilterPolicy.evaluate(preferences, emptyList(), domain, true).blocked)
        }
    }

    @Test
    fun parsesDnsQuestionAndCreatesNxDomainResponse() {
        val query = dnsQuery("blocked.example")
        val question = DnsFilterPolicy.parseQuestion(query, query.size)

        assertNotNull(question)
        assertEquals("blocked.example", question?.domain)
        assertEquals(query.size, question?.questionEnd)

        val response = DnsFilterPolicy.nxDomain(query, requireNotNull(question))
        val flags = ((response[2].toInt() and 0xff) shl 8) or (response[3].toInt() and 0xff)
        assertTrue((flags and 0x8000) != 0)
        assertEquals(3, flags and 0x000f)
        assertEquals(0, ((response[6].toInt() and 0xff) shl 8) or (response[7].toInt() and 0xff))
    }

    @Test
    fun safeSearchIsOptInAndStillHonorsExplicitBlocking() {
        val values = mutableMapOf<String, Any>(DnsFilterPolicy.PREF_MASTER to true)
        val preferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getBoolean", "getString", "getStringSet" -> values[args[0] as String] ?: args[1]
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences

        assertEquals("www.google.com", DnsFilterPolicy.evaluate(preferences, emptyList(), "www.google.com", true).forwardedDomain)
        values["dns_filter_safe_search"] = true
        val decision = DnsFilterPolicy.evaluate(preferences, emptyList(), "www.google.com", true)
        assertEquals("forcesafesearch.google.com", decision.forwardedDomain)
        val query = dnsQuery("www.google.com")
        val question = requireNotNull(DnsFilterPolicy.parseQuestion(query, query.size))
        assertNotNull(VpnPacketCodec.safeSearchResponse(query, question.questionEnd, question.qtype, decision.forwardedDomain))
        values[DnsFilterPolicy.PREF_BLACKLIST] = setOf("google.com")
        assertTrue(DnsFilterPolicy.evaluate(preferences, emptyList(), "www.google.com", true).blocked)
    }


    @Test
    fun parsesPlainHaGeZiDomainsAndHostsFileEntries() {
        val parsed = DnsFilterListWorker.parseDomains(
            """
            # list header
            example.com
            sub.example.org # inline comment
            0.0.0.0 ads.example.net
            127.0.0.1 tracker.example.io
            localhost
            """.trimIndent(),
        )

        assertEquals(setOf("example.com", "sub.example.org", "ads.example.net", "tracker.example.io"), parsed)
    }

    @Test
    fun parsesOnlyValidDomainTokensFromListFiles() {
        val parsed = DnsFilterListWorker.parseDomains(
            """
            not a domain
            -invalid.example
            valid.example.com
            """.trimIndent(),
        )

        assertEquals(setOf("valid.example.com"), parsed)
    }

    @Test
    fun oversizedListFailsInsteadOfSilentlyTruncating() {
        val lines = (1..10).map { "host$it.example.com" }.asSequence()
        val failure = runCatching {
            DnsFilterListWorker.parseDomainLines(lines, maxDomains = 5)
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        // Duplicates do not count toward the cap.
        val deduped = DnsFilterListWorker.parseDomainLines(
            sequenceOf("a.example.com", "a.example.com", "b.example.com"),
            maxDomains = 2,
        )
        assertEquals(setOf("a.example.com", "b.example.com"), deduped)
    }


    @Test
    fun aliExpressFilteredAppKeepsInternetAndBlockedAppBlocksDns() {
        val ads = DnsFilterPolicy.categories.first { it.id == "ads_trackers" }
        val values = mutableMapOf<String, Any>(
            DnsFilterPolicy.PREF_MASTER to true,
            ads.preferenceKey to true,
            ads.listKey to setOf("aliexpress.com", "alicdn.com", "alibaba.com"),
            DnsFilterPolicy.appModeKey("com.alibaba.aliexpresshd") to DnsAppMode.FILTERED.name,
        )
        val preferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getBoolean", "getString", "getStringSet" -> values[args[0] as String] ?: args[1]
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences

        // Filtered: essential AliExpress domains are not blocked by the
        // ads/trackers list, so the app keeps its internet.
        listOf("www.aliexpress.com", "ae01.alicdn.com", "gw.alibaba.com").forEach { domain ->
            assertFalse(
                domain,
                DnsFilterPolicy.evaluate(
                    preferences, listOf("com.alibaba.aliexpresshd"), domain, true,
                ).blocked,
            )
        }
        assertTrue(DnsFilterPolicy.isEssentialConnectivityDomain("ae01.alicdn.com"))
        // Blocked mode blocks the app's DNS outright (DNS-only).
        values[DnsFilterPolicy.appModeKey("com.alibaba.aliexpresshd")] = DnsAppMode.BLOCKED.name
        assertTrue(
            DnsFilterPolicy.evaluate(
                preferences, listOf("com.alibaba.aliexpresshd"), "www.aliexpress.com", true,
            ).blocked,
        )
    }

    @Test
    fun removedDoh443ChoiceReturnsToRegularDns() {
        assertEquals(
            DnsFilterPolicy.DnsTransportMode.REGULAR,
            DnsFilterPolicy.transportModeFrom("DOH_443", false),
        )
        assertEquals(
            DnsFilterPolicy.DnsTransportMode.PRIVATE_DOT,
            DnsFilterPolicy.transportModeFrom("PRIVATE_DOT", false),
        )
        assertEquals(
            DnsFilterPolicy.DnsTransportMode.REGULAR,
            DnsFilterPolicy.transportModeFrom("REGULAR", true),
        )
    }

    @Test
    fun aliExpressOpenWinsAndCoreDomainsPassEveryCategory() {
        val nsfw = DnsFilterPolicy.categories.first { it.id == "nsfw" }
        val values = mutableMapOf<String, Any>(
            DnsFilterPolicy.PREF_MASTER to true,
            nsfw.preferenceKey to true,
            nsfw.listKey to setOf("aliexpress.com", "alicdn.com", "aliexpress-media.com"),
            DnsFilterPolicy.appModeKey("com.alibaba.aliexpresshd") to DnsAppMode.FILTERED.name,
        )
        val preferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getBoolean", "getString", "getStringSet" -> values[args[0] as String] ?: args[1]
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences
        // Filtered: core domains pass even a non-ads category.
        listOf("www.aliexpress.com", "ae01.alicdn.com", "img.aliexpress-media.com").forEach { domain ->
            assertFalse(domain, DnsFilterPolicy.evaluate(
                preferences, listOf("com.alibaba.aliexpresshd"), domain, true,
            ).blocked)
        }
        // Explicitly open wins even if attribution also lists another app.
        values[DnsFilterPolicy.appModeKey("com.alibaba.aliexpresshd")] = DnsAppMode.EXCLUDED.name
        assertFalse(DnsFilterPolicy.evaluate(
            preferences,
            listOf("com.alibaba.aliexpresshd", "com.example.other"),
            "example.com", true,
        ).blocked)
    }

    @Test
    fun onlyGoogleAccountSignInAlwaysAllowed() {
        val values = mutableMapOf<String, Any>(
            DnsFilterPolicy.PREF_MASTER to true,
            DnsFilterPolicy.PREF_BLACKLIST to setOf("google.com", "googleapis.com", "gstatic.com"),
        )
        val preferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getBoolean", "getString", "getStringSet" -> values[args[0] as String] ?: args[1]
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences
        listOf(
            "oauth2.googleapis.com", "accounts.google.com",
            "appleid.apple.com", "login.microsoftonline.com",
        ).forEach { domain ->
            assertFalse(domain, DnsFilterPolicy.evaluate(
                preferences, listOf("com.example.app"), domain, true,
            ).blocked)
        }
        // Everything else is back under filtering.
        listOf("fcm.googleapis.com", "ssl.gstatic.com", "www.google.com").forEach { domain ->
            assertTrue(domain, DnsFilterPolicy.evaluate(
                preferences, listOf("com.example.app"), domain, true,
            ).blocked)
        }
        // Sign-in never breaks a real block: fully blocked app and
        // Strict still block even the account endpoints.
        values[DnsFilterPolicy.appModeKey("com.example.app")] = DnsAppMode.BLOCKED.name
        assertTrue(DnsFilterPolicy.evaluate(
            preferences, listOf("com.example.app"), "accounts.google.com", true,
        ).blocked)
        values.remove(DnsFilterPolicy.appModeKey("com.example.app"))
        values[DnsFilterPolicy.PREF_STRICT_NETFREE] = true
        assertTrue(DnsFilterPolicy.evaluate(
            preferences, listOf("com.example.app"), "accounts.google.com", false,
        ).blocked)
    }

    private fun dnsQuery(domain: String): ByteArray {
        val question = java.io.ByteArrayOutputStream()
        domain.split('.').forEach { label ->
            val labelBytes = label.toByteArray(Charsets.US_ASCII)
            question.write(labelBytes.size)
            question.write(labelBytes)
        }
        question.write(byteArrayOf(0, 0, 1, 0, 1))
        return byteArrayOf(
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        ) + question.toByteArray()
    }
}
