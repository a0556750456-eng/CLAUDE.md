package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UninstallProtectionHiddenTest {
    @Test
    fun hiddenOrDisabledAppKeepsUninstallSwitchTruthful() {
        // Android reports false for a hidden package even when the
        // block was accepted; remembered state keeps the switch on.
        assertTrue(AppStateMemory.effectiveUninstallBlocked(remembered = true, androidReports = false))
        assertTrue(AppStateMemory.effectiveUninstallBlocked(remembered = null, androidReports = true))
        assertFalse(AppStateMemory.effectiveUninstallBlocked(remembered = false, androidReports = false))
        assertFalse(AppStateMemory.effectiveUninstallBlocked(remembered = null, androidReports = false))
    }
}
