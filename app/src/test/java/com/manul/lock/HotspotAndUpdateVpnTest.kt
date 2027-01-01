package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotAndUpdateVpnTest {

    // ---- Hotspot tile (#175-#177) ----

    @Test
    fun permissionDenialCodesAreRecognised() {
        // TETHER_ERROR_NO_ACCESS_TETHERING_PERMISSION /
        // TETHER_ERROR_NO_CHANGE_TETHERING_PERMISSION: API 36+
        // TETHER_PRIVILEGED enforcement. Wi-Fi-off retry cannot help.
        assertTrue(hotspotDenialIsPermission(13))
        assertTrue(hotspotDenialIsPermission(14))
        assertFalse(hotspotDenialIsPermission(0))
        assertFalse(hotspotDenialIsPermission(2))
        assertFalse(hotspotDenialIsPermission(Int.MIN_VALUE))
    }

    @Test
    fun tetherSettingsActionsPreferHotspotScreen() {
        val actions = tetherSettingsActions()
        assertEquals("android.settings.TETHER_SETTINGS", actions.first())
        assertTrue(actions.size >= 2)
    }

    // ---- Update chain behind Manul's own VPN (#193) ----

    @Test
    fun infrastructureHostsNeedOwnerAttributionWithoutPerAppRules() {
        // The exemption is Manul-only, so attribution must happen for
        // the exact update hosts even in the common no-per-app-rules
        // case; otherwise Strict blocks Manul's own update DNS.
        assertTrue(DnsFilterPolicy.needsOwnerAttribution(false, "api.github.com"))
        assertTrue(DnsFilterPolicy.needsOwnerAttribution(false, "github.com"))
        assertTrue(
            DnsFilterPolicy.needsOwnerAttribution(
                false, "release-assets.githubusercontent.com",
            ),
        )
        assertTrue(
            DnsFilterPolicy.needsOwnerAttribution(
                false, "objects.githubusercontent.com",
            ),
        )
    }

    @Test
    fun ordinaryDomainsSkipAttributionWithoutPerAppRules() {
        assertFalse(DnsFilterPolicy.needsOwnerAttribution(false, "example.com"))
        // No suffix exemption: other GitHub surfaces stay filtered and
        // unattributed like any ordinary domain.
        assertFalse(DnsFilterPolicy.needsOwnerAttribution(false, "gist.github.com"))
        assertFalse(
            DnsFilterPolicy.needsOwnerAttribution(false, "someone.github.io"),
        )
        // With per-app rules configured, attribution always happens.
        assertTrue(DnsFilterPolicy.needsOwnerAttribution(true, "example.com"))
    }

    @Test
    fun infrastructureExemptionIsManulOnlyAndExactHost() {
        assertTrue(
            DnsFilterPolicy.isManulInfrastructureAllowed(
                "api.github.com", listOf("com.manul.lock"),
            ),
        )
        assertTrue(
            DnsFilterPolicy.isManulInfrastructureAllowed(
                "github.com", listOf("com.manul.home"),
            ),
        )
        assertFalse(
            DnsFilterPolicy.isManulInfrastructureAllowed(
                "api.github.com", listOf("com.example.browser"),
            ),
        )
        assertFalse(
            DnsFilterPolicy.isManulInfrastructureAllowed(
                "api.github.com", emptyList(),
            ),
        )
        assertFalse(
            DnsFilterPolicy.isManulInfrastructureAllowed(
                "gist.github.com", listOf("com.manul.lock"),
            ),
        )
    }
}
