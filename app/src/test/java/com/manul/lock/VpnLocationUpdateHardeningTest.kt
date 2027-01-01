package com.manul.lock

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bugs 16/18/19/20 hardening: pure decisions behind the fixes. */
class VpnLocationUpdateHardeningTest {

    private fun preferences(values: Map<String, Any>): SharedPreferences =
        Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getAll" -> values
                "getBoolean", "getString", "getStringSet" ->
                    values[args[0] as String] ?: args[1]
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences

    // ---- 20: permanent allowlist narrowed to exact Manul hosts ----

    @Test
    fun githubAndSupabaseSuffixesNoLongerBypassForOtherApps() {
        val other = listOf("com.example.browser")
        // User-content / other-customer hosts: no exemption at all.
        assertFalse(DnsFilterPolicy.isPermanentAllowed("gist.github.com", other))
        assertFalse(DnsFilterPolicy.isPermanentAllowed("someone.github.io", other))
        assertFalse(
            DnsFilterPolicy.isPermanentAllowed("avatars.githubusercontent.com", other),
        )
        assertFalse(DnsFilterPolicy.isPermanentAllowed("otherproject.supabase.co", other))
        assertFalse(DnsFilterPolicy.isPermanentAllowed("supabase.com", other))
        // Even the exact infrastructure hosts are Manul-only.
        assertFalse(DnsFilterPolicy.isPermanentAllowed("api.github.com", other))
        assertFalse(DnsFilterPolicy.isPermanentAllowed("github.com", emptyList()))
        // Manul itself keeps its update/management chain.
        val manul = listOf("com.manul.lock")
        assertTrue(DnsFilterPolicy.isPermanentAllowed("api.github.com", manul))
        assertTrue(DnsFilterPolicy.isPermanentAllowed("github.com", manul))
        assertTrue(
            DnsFilterPolicy.isPermanentAllowed(
                "release-assets.githubusercontent.com", manul,
            ),
        )
        assertFalse(DnsFilterPolicy.isPermanentAllowed("gist.github.com", manul))
        // Play update chain stays open for every app.
        assertTrue(DnsFilterPolicy.isPermanentAllowed("play.googleapis.com", other))
        assertTrue(DnsFilterPolicy.isPermanentAllowed("android.clients.google.com", other))
    }

    @Test
    fun strictAndBlockedAppNoLongerBypassedByGithubSuffix() {
        val strict = preferences(
            mapOf(
                DnsFilterPolicy.PREF_MASTER to true,
                DnsFilterPolicy.PREF_STRICT_NETFREE to true,
            ),
        )
        // Strict, not on NetFree: another app cannot reach GitHub.
        assertTrue(
            DnsFilterPolicy.evaluate(
                strict, listOf("com.example.browser"), "github.com", false,
            ).blocked,
        )
        assertTrue(
            DnsFilterPolicy.evaluate(
                strict, listOf("com.example.browser"), "gist.github.com", false,
            ).blocked,
        )
        // Manul's own update chain still works in Strict.
        assertFalse(
            DnsFilterPolicy.evaluate(
                strict, listOf("com.manul.lock"), "api.github.com", false,
            ).blocked,
        )
        // Fully blocked app: no GitHub/Supabase exemption either.
        val blockedApp = preferences(
            mapOf(
                DnsFilterPolicy.PREF_MASTER to true,
                DnsFilterPolicy.appModeKey("com.example.browser") to
                    DnsAppMode.BLOCKED.name,
            ),
        )
        assertTrue(
            DnsFilterPolicy.evaluate(
                blockedApp, listOf("com.example.browser"), "github.com", true,
            ).blocked,
        )
        // Play chain still open even for the blocked app (updates).
        assertFalse(
            DnsFilterPolicy.evaluate(
                blockedApp, listOf("com.example.browser"), "play.googleapis.com", true,
            ).blocked,
        )
    }

    @Test
    fun permanentHttpsHostsAreExact() {
        assertTrue(PermanentHttps.isPermanentHost("api.github.com"))
        assertTrue(PermanentHttps.isPermanentHost("objects.githubusercontent.com"))
        assertFalse(PermanentHttps.isPermanentHost("gist.github.com"))
        assertFalse(PermanentHttps.isPermanentHost("raw.githubusercontent.com.evil.com"))
        assertFalse(PermanentHttps.isPermanentHost("otherproject.supabase.co"))
        assertFalse(PermanentHttps.isPermanentHost("supabase.co"))
    }

    // ---- 20: Always-on lockdown only where it can fail closed ----

    @Test
    fun lockdownOnlyForAlwaysOnStrict() {
        assertTrue(ManulVpnLockSupport.desiredAlwaysOnLockdown(true, true))
        // Split-DNS Always-on: lockdown would block all non-tunnel
        // traffic, so it must stay off.
        assertFalse(ManulVpnLockSupport.desiredAlwaysOnLockdown(true, false))
        assertFalse(ManulVpnLockSupport.desiredAlwaysOnLockdown(false, true))
        assertFalse(ManulVpnLockSupport.desiredAlwaysOnLockdown(false, false))
    }

    // ---- 18: bounded re-verification + cell capture provenance ----

    @Test
    fun zoneReverifyIsBoundedAndSparse() {
        assertTrue(ZoneReverifyPolicy.shouldRetry(0))
        assertTrue(ZoneReverifyPolicy.shouldRetry(ZoneReverifyPolicy.MAX_ATTEMPTS - 1))
        assertFalse(ZoneReverifyPolicy.shouldRetry(ZoneReverifyPolicy.MAX_ATTEMPTS))
        assertFalse(ZoneReverifyPolicy.shouldRetry(-1))
        val delays = (0 until ZoneReverifyPolicy.MAX_ATTEMPTS)
            .map { ZoneReverifyPolicy.delayMillis(it) }
        assertEquals(delays.sorted(), delays)
        assertTrue(delays.all { it >= 60_000L })
    }

    @Test
    fun editorSaveNeverCapturesCellsFromEditLocation() {
        val capturedAtHome = setOf("lte:1:2:3:4")
        // Unchanged fence: keep the proven capture, whatever is
        // visible where the user is editing from.
        assertEquals(
            capturedAtHome,
            CellZoneManager.capturedCellsOnSave(
                capturedAtHome, cellularEnabled = true, fenceChanged = false,
            ),
        )
        // Changed/new fence: clear for recapture on proven entry.
        assertEquals(
            emptySet<String>(),
            CellZoneManager.capturedCellsOnSave(
                capturedAtHome, cellularEnabled = true, fenceChanged = true,
            ),
        )
        // Cellular off: cleared.
        assertEquals(
            emptySet<String>(),
            CellZoneManager.capturedCellsOnSave(
                capturedAtHome, cellularEnabled = false, fenceChanged = false,
            ),
        )
    }

    // ---- 19: update pagination + installability ----

    @Test
    fun releasePaginationContinuesUntilChannelCandidateFound() {
        // Full page, no Stable candidate yet (many experiments):
        // keep paging instead of missing Stable.
        assertTrue(
            GitHubUpdateManager.shouldFetchNextReleasePage(
                pageSize = 100, perPage = 100,
                candidatesFound = false, page = 1, maxPages = 10,
            ),
        )
        // Candidate found: stop.
        assertFalse(
            GitHubUpdateManager.shouldFetchNextReleasePage(
                pageSize = 100, perPage = 100,
                candidatesFound = true, page = 1, maxPages = 10,
            ),
        )
        // Short page = last page; cap respected.
        assertFalse(
            GitHubUpdateManager.shouldFetchNextReleasePage(
                pageSize = 37, perPage = 100,
                candidatesFound = false, page = 3, maxPages = 10,
            ),
        )
        assertFalse(
            GitHubUpdateManager.shouldFetchNextReleasePage(
                pageSize = 100, perPage = 100,
                candidatesFound = false, page = 10, maxPages = 10,
            ),
        )
    }

    @Test
    fun experimentToStableNeverOffersUninstallableUpdate() {
        // Installed experiment 1535 (code 2535); Stable 1.4.7 notes
        // carry a lower versionCode: not an update, however the
        // version names compare.
        assertFalse(
            GitHubUpdateManager.isNewerRelease(
                candidateVersion = "1.4.7",
                installedVersion = "1.4.7-experiment.1535",
                installedVersionCode = 2535,
                candidateVersionCode = 2400,
            ),
        )
        // A Stable actually built later (higher code) is offered.
        assertTrue(
            GitHubUpdateManager.isNewerRelease(
                candidateVersion = "1.4.7",
                installedVersion = "1.4.7-experiment.1535",
                installedVersionCode = 2535,
                candidateVersionCode = 2600,
            ),
        )
        // Unknown candidate code on an experiment install: unprovable,
        // not offered.
        assertFalse(
            GitHubUpdateManager.isNewerRelease(
                candidateVersion = "1.4.8",
                installedVersion = "1.4.7-experiment.1535",
                installedVersionCode = 2535,
                candidateVersionCode = null,
            ),
        )
        // Stable-to-stable by version name still works.
        assertTrue(
            GitHubUpdateManager.isNewerRelease("1.4.7", "1.4.6", 2400, null),
        )
        assertFalse(
            GitHubUpdateManager.isNewerRelease("1.4.6", "1.4.6", 2400, null),
        )
    }

    @Test
    fun releaseVersionCodeParsedFromNotes() {
        assertEquals(
            2535L,
            GitHubUpdateManager.parseReleaseVersionCode(
                "Manul v1.4.7 (versionCode 2535). API checks...",
            ),
        )
        assertNull(GitHubUpdateManager.parseReleaseVersionCode("no code here"))
        assertNull(GitHubUpdateManager.parseReleaseVersionCode(null))
    }

    @Test
    fun homeVersionCodeFromExperimentTag() {
        assertEquals(2535L, HomeUpdater.versionCodeFromTag("v1.4.7-experiment.1535"))
        assertEquals(2535L, HomeUpdater.versionCodeFromTag("1.4.7-experiment.1535"))
        assertNull(HomeUpdater.versionCodeFromTag("v1.4.6"))
    }
}
