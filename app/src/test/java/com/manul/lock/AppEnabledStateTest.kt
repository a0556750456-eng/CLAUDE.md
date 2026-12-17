package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class AppEnabledStateTest {
    @Test fun preservesExplicitlyEnabledState() {
        assertEquals(1, resolveRememberedEnabledSetting(false, 1))
    }
    @Test fun preservesDefaultState() {
        assertEquals(0, resolveRememberedEnabledSetting(false, 0))
    }
    @Test fun preservesDisabledUserState() {
        assertEquals(3, resolveRememberedEnabledSetting(true, 3))
    }
    @Test fun legacyDisabledRecordUsesDisabledUserFallback() {
        assertEquals(3, resolveRememberedEnabledSetting(true, null))
    }
    @Test fun legacyEnabledRecordUsesDefaultFallback() {
        assertEquals(0, resolveRememberedEnabledSetting(false, null))
    }
}
