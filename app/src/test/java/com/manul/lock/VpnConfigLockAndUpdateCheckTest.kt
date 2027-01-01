package com.manul.lock

import android.os.UserManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class VpnConfigLockAndUpdateCheckTest {

    // ---- Automatic DISALLOW_CONFIG_VPN while filtering runs ----

    @Test
    fun filteringOnClaimsOnlyVpnConfigLockAndOffClaimsNothing() {
        assertEquals(
            setOf(UserManager.DISALLOW_CONFIG_VPN),
            vpnFilteringRestrictions(filteringEnabled = true),
        )
        assertEquals(
            emptySet<String>(),
            vpnFilteringRestrictions(filteringEnabled = false),
        )
        // Separate source: it can never overwrite the manual switch.
        assertEquals(
            "setting_policy_vpn_filtering",
            SettingRestrictionSource.VPN_FILTERING.preferenceKey,
        )
    }

    @Test
    fun preExistingVpnLockIsNotAdoptedOrClearedByFiltering() {
        val lock = UserManager.DISALLOW_CONFIG_VPN
        // Filtering turns on while the lock is already enforced by
        // the manual switch / another admin: nothing to add, and
        // ownership is not claimed.
        val on = resolveSettingRestrictionOwnership(
            desired = vpnFilteringRestrictions(true) + lock,
            owned = setOf(lock),
            currentlyEnabled = setOf(lock),
        )
        assertEquals(emptySet<String>(), on.add)
        // Filtering turns off, manual claim remains: still desired.
        val offManualRemains = resolveSettingRestrictionOwnership(
            desired = setOf(lock),
            owned = setOf(lock),
            currentlyEnabled = setOf(lock),
        )
        assertEquals(emptySet<String>(), offManualRemains.clear)
        // Filtering turns off, lock was external (never owned):
        // Manul must not clear somebody else's restriction.
        val offExternal = resolveSettingRestrictionOwnership(
            desired = emptySet(),
            owned = emptySet(),
            currentlyEnabled = setOf(lock),
        )
        assertEquals(emptySet<String>(), offExternal.clear)
        // Filtering itself applied it (owned): turning filtering
        // off releases exactly that claim.
        val offOwned = resolveSettingRestrictionOwnership(
            desired = emptySet(),
            owned = setOf(lock),
            currentlyEnabled = setOf(lock),
        )
        assertEquals(setOf(lock), offOwned.clear)
    }

    // ---- Update check must not blame the router without proof ----

    @Test
    fun failureMessageReportsEvidenceNotRouterBlock() {
        val message = permanentHttpsFailureMessage(
            "api.github.com",
            listOf(
                "חיבור רגיל" to UnknownHostException("api.github.com"),
                "ניסיון ישיר מוגן" to SocketTimeoutException("connect timed out"),
            ),
        )
        assertTrue(message.contains("api.github.com"))
        assertTrue(message.contains("שם המארח לא נפתר"))
        assertTrue(message.contains("פג זמן ההמתנה"))
        assertTrue(message.contains("לא הוכח"))
        // The old unproven diagnosis must not come back as a claim.
        assertFalse(message.contains("אין חיבור לאינטרנט או"))
        assertFalse(message.contains("חסום בראוטר, ולכן"))
    }

    @Test
    fun describeNetworkFailureClassifiesRootCause() {
        assertTrue(
            describeNetworkFailure(ConnectException("Connection refused"))
                .contains("נדחה"),
        )
        assertTrue(
            describeNetworkFailure(
                java.io.IOException("wrapper", UnknownHostException("api.github.com")),
            ).contains("שם המארח לא נפתר"),
        )
    }

    @Test
    fun firstDohEndpointCannotConsumeWholeDeadline() {
        // 5s budget, 5 endpoints: first gets a share, not all of it.
        assertEquals(1_000, dohEndpointTimeoutMillis(5_000, 5))
        assertEquals(1_250, dohEndpointTimeoutMillis(5_000, 4))
        assertEquals(5_000, dohEndpointTimeoutMillis(5_000, 1))
        assertEquals(0, dohEndpointTimeoutMillis(0, 3))
        // Every endpoint still gets a usable minimum slice.
        assertTrue(dohEndpointTimeoutMillis(900, 5) >= 250)
    }

    @Test
    fun ipv4CandidatesAreTriedBeforeIpv6() {
        val v6 = InetAddress.getByAddress(
            ByteArray(16) { if (it == 15) 1 else 0 },
        )
        val v4 = InetAddress.getByAddress(byteArrayOf(140.toByte(), 82, 121, 6))
        val ordered = orderAddressesForConnect(listOf(v6, v4, v4))
        assertEquals(listOf(v4, v6), ordered)
    }

    @Test
    fun manualConnectTimeoutIsCappedPerAddress() {
        assertEquals(6_000, manualConnectTimeoutMillis(15_000, candidateCount = 4))
        assertEquals(15_000, manualConnectTimeoutMillis(15_000, candidateCount = 1))
        assertEquals(3_000, manualConnectTimeoutMillis(3_000, candidateCount = 4))
    }

    @Test
    fun githubHostsStayPermanentAllowlisted() {
        assertTrue(PermanentHttps.isPermanentHost("api.github.com"))
        assertTrue(PermanentHttps.isPermanentHost("github.com"))
        // Exact hosts for Manul itself only; no all-app exemption.
        assertFalse(DnsFilterPolicy.isPermanentAllowed("api.github.com"))
        assertTrue(
            DnsFilterPolicy.isPermanentAllowed(
                "api.github.com", listOf("com.manul.lock"),
            ),
        )
        assertFalse(PermanentHttps.isPermanentHost("example.com"))
        assertFalse(PermanentHttps.isPermanentHost("notgithub.com"))
    }
}
