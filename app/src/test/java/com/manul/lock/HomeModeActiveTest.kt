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
    fun manualModesAreSeparateAndStackInEnableOrder() {
        val single = ManulHomeLauncher.SINGLE_KIOSK_ACTIVE
        val multi = ManulHomeLauncher.MULTI_KIOSK_ACTIVE
        val console = ManulHomeLauncher.CONSOLE_ENABLED
        // Enabling multi does not cancel single: multi is foreground,
        // single stays on underneath and returns when multi turns off.
        assertEquals(
            ManulHomeLauncher.MODE_MULTI,
            ManulHomeLauncher.resolveHomeMode(true, true, false, null, listOf(single, multi)),
        )
        assertEquals(
            ManulHomeLauncher.MODE_SINGLE,
            ManulHomeLauncher.resolveHomeMode(true, false, false, null, listOf(single)),
        )
        // Scheduled overlay wins foreground without cancelling manual.
        assertEquals(
            ManulHomeLauncher.MODE_CONSOLE,
            ManulHomeLauncher.resolveHomeMode(true, true, false, "CONSOLE", listOf(single, multi)),
        )
        assertEquals(
            ManulHomeLauncher.MODE_MULTI,
            ManulHomeLauncher.resolveHomeMode(true, true, true, null, listOf(single, console, multi)),
        )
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
}
