package com.manul.lock

import android.content.pm.PackageManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HiddenSettingsLayerTest {
    @Test
    fun appliesToEnabledNonEssentialApp() {
        assertTrue(
            shouldApplySettingsDisableLayer(
                essential = false,
                alreadyApplied = false,
                currentEnabledSetting = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            ),
        )
        assertTrue(
            shouldApplySettingsDisableLayer(
                essential = false,
                alreadyApplied = false,
                currentEnabledSetting = PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            ),
        )
    }

    @Test
    fun neverDisablesEssentialOrReapplies() {
        assertFalse(
            shouldApplySettingsDisableLayer(
                essential = true,
                alreadyApplied = false,
                currentEnabledSetting = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            ),
        )
        assertFalse(
            shouldApplySettingsDisableLayer(
                essential = false,
                alreadyApplied = true,
                currentEnabledSetting = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            ),
        )
    }

    @Test
    fun skipsAlreadyDisabledAndUnknown() {
        assertFalse(
            shouldApplySettingsDisableLayer(
                essential = false,
                alreadyApplied = false,
                currentEnabledSetting = PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            ),
        )
        assertFalse(
            shouldApplySettingsDisableLayer(
                essential = false,
                alreadyApplied = false,
                currentEnabledSetting = null,
            ),
        )
    }

    @Test
    fun indicationOnlyWhenLayerNotApplied() {
        assertTrue(hiddenMayShowInSettings(settingsDisableApplied = false))
        assertFalse(hiddenMayShowInSettings(settingsDisableApplied = true))
    }
}
