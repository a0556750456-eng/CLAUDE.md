package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileDataPolicyTest {
    @Test
    fun recognizesOnlyExplicitMobileDataControls() {
        assertTrue(isExplicitMobileDataLabel("Mobile data"))
        assertTrue(isExplicitMobileDataLabel("נתונים סלולריים"))
        assertFalse(isExplicitMobileDataLabel("Internet"))
        assertFalse(isExplicitMobileDataLabel("Wi-Fi"))
        assertFalse(isExplicitMobileDataLabel("Airplane mode"))
    }

    @Test
    fun settingsRestrictionRemainsWhileEitherControlIsEnabled() {
        assertTrue(keepMobileNetworkSettingsLocked(true, false))
        assertTrue(keepMobileNetworkSettingsLocked(false, true))
        assertTrue(keepMobileNetworkSettingsLocked(true, true))
        assertFalse(keepMobileNetworkSettingsLocked(false, false))
    }
}
