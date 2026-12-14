package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchdogRulesTest {
    @Test
    fun allSystemGuardsDefaultOff() {
        assertTrue(stageFiveGuardRules.all { !it.defaultEnabled })
    }

    @Test
    fun selfProtectionAloneDoesNotTriggerSuspension() {
        val required = watchdogRequirements(mapOf("guard_anti_tamper" to true), 33)
        assertFalse(watchdogNeedsSuspension(required, WatchdogRequirements(false, false, false)))
    }

    @Test
    fun ownerSettingsHideDoesNotRequireAccessibility() {
        assertFalse(watchdogRequirements(mapOf(OWNER_HIDE_SETTINGS to true), 33).settings)
    }

    @Test
    fun settingsRestrictionRequiresSettingsService() {
        val required = watchdogRequirements(mapOf("disable_archive" to true), 33)
        assertTrue(watchdogNeedsSuspension(required, WatchdogRequirements(false, true, true)))
        assertFalse(watchdogNeedsSuspension(required, WatchdogRequirements(true, false, false)))
    }

    @Test
    fun keywordRuleRequiresMediaServiceOnlyWhenConfigured() {
        val empty = watchdogRequirements(mapOf("guard_on_screen_keyword" to true), 33)
        assertFalse(watchdogNeedsSuspension(empty, WatchdogRequirements(false, false, false)))
        val active = watchdogRequirements(
            mapOf("guard_on_screen_keyword" to true, "guard_keywords" to setOf("word")), 33,
        )
        assertTrue(watchdogNeedsSuspension(active, WatchdogRequirements(true, false, true)))
    }

    @Test
    fun legacyNfcGuardNeedsAccessibilityButAndroid15RadioPolicyDoesNot() {
        val values = mapOf("nfc" to true)
        assertTrue(watchdogRequirements(values, 33).settings)
        assertFalse(watchdogRequirements(values, 35).settings)
    }

    @Test
    fun mobileDataFallbackRequiresSettingsService() {
        val required = watchdogRequirements(mapOf("mobile_data" to true), 33)
        assertTrue(watchdogNeedsSuspension(required, WatchdogRequirements(false, true, true)))
        assertFalse(watchdogNeedsSuspension(required, WatchdogRequirements(true, false, false)))
    }

    @Test
    fun stageSevenRulesRequireTheirCorrespondingService() {
        for (key in listOf("parental_whatsapp_filter", "stage7_whatsapp_channels", "stage7_whatsapp_status")) {
            val required = watchdogRequirements(mapOf(key to true), 33)
            assertTrue(watchdogNeedsSuspension(required, WatchdogRequirements(true, true, false)))
            assertFalse(watchdogNeedsSuspension(required, WatchdogRequirements(true, true, true)))
        }
        for (key in listOf("stage7_webview", "stage7_video", "stage7_external_video", "stage7_shorts", "stage7_reels")) {
            val required = watchdogRequirements(mapOf(key to true), 33)
            assertTrue(watchdogNeedsSuspension(required, WatchdogRequirements(true, false, true)))
            assertFalse(watchdogNeedsSuspension(required, WatchdogRequirements(true, true, true)))
        }
        assertFalse(watchdogRequirements(emptyMap<String, Boolean>(), 33).media)
    }
}
