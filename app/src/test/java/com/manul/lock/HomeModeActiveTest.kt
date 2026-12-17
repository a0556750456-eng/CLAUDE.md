package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeModeActiveTest {
    @Test
    fun inactiveByDefaultAndInNormalSchedule() {
        assertFalse(ManulHomeLauncher.homeModeActive(false, false, false, null))
        assertFalse(ManulHomeLauncher.homeModeActive(false, false, false, "NORMAL"))
        assertFalse(ManulHomeLauncher.homeModeActive(false, false, false, "INVALID"))
    }

    @Test
    fun manualAndScheduledModesActivateHome() {
        assertTrue(ManulHomeLauncher.homeModeActive(true, false, false, null))
        assertTrue(ManulHomeLauncher.homeModeActive(false, true, false, null))
        assertTrue(ManulHomeLauncher.homeModeActive(false, false, true, null))
        listOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE").forEach {
            assertTrue(ManulHomeLauncher.homeModeActive(false, false, false, it))
        }
    }

    @Test
    fun manualExitSuppressesActiveScheduledHome() {
        listOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE").forEach {
            assertNull(ManulHomeLauncher.scheduledHomeAfterExit(it, true))
            assertEquals(it, ManulHomeLauncher.scheduledHomeAfterExit(it, false))
        }
        assertNull(ManulHomeLauncher.scheduledHomeAfterExit(null, true))
        assertEquals("NORMAL", ManulHomeLauncher.scheduledHomeAfterExit("NORMAL", true))
    }
    @Test
    fun scheduledAndroidModeOverridesThePermanentLauncherChoice() {
        assertFalse(ManulHomeLauncher.homeModeActive(true, false, false, "NORMAL"))
        assertFalse(ManulHomeLauncher.homeModeActive(false, true, false, "NORMAL"))
        assertFalse(ManulHomeLauncher.homeModeActive(false, false, true, "NORMAL"))
        assertTrue(ManulHomeLauncher.homeModeActive(false, false, false, "CONSOLE"))
    }

}
