package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchdogRulesTest {
    @Test
    fun selfProtectionAloneDoesNotTriggerSuspension() {
        val required = watchdogRequirements(mapOf("guard_anti_tamper" to true), 33)
        assertFalse(watchdogNeedsSuspension(required, WatchdogRequirements(false, false, false)))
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
        assertTrue(watchdogRequirements(mapOf("stage7_whatsapp_status" to true), 33).whatsapp)
        assertTrue(watchdogRequirements(mapOf("stage7_shorts" to true), 33).media)
        assertFalse(watchdogRequirements(emptyMap<String, Boolean>(), 33).media)
    }
}
