package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeModeActiveTest {
    @Test
    fun inactiveByDefaultAndInNormalSchedule() {
        assertFalse(homeModeActive(false, false, false, null))
        assertFalse(homeModeActive(false, false, false, "NORMAL"))
        assertFalse(homeModeActive(false, false, false, "INVALID"))
    }

    @Test
    fun manualAndScheduledModesActivateHome() {
        assertTrue(homeModeActive(true, false, false, null))
        assertTrue(homeModeActive(false, true, false, null))
        assertTrue(homeModeActive(false, false, true, null))
        listOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE").forEach {
            assertTrue(homeModeActive(false, false, false, it))
        }
    }
}
