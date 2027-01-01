package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PocoKioskSurfaceTest {
    @Test
    fun regularHomeHasNoAllowlist() {
        assertNull(pocoKioskAllowedApps(false, setOf("a"), setOf("b")))
        assertNull(pocoKioskAllowedApps(false, null, setOf("b")))
    }

    @Test
    fun multiKioskUsesPermanentApprovedApps() {
        assertEquals(
            setOf("a", "b"),
            pocoKioskAllowedApps(true, null, setOf("a", "b")),
        )
    }

    @Test
    fun scheduledMultiKioskUsesScheduledAppsOnly() {
        assertEquals(
            setOf("s"),
            pocoKioskAllowedApps(true, setOf("s"), setOf("a", "b")),
        )
        assertEquals(
            emptySet<String>(),
            pocoKioskAllowedApps(true, emptySet(), setOf("a")),
        )
    }

    @Test
    fun sidePanelCloseIsReachableAndDirectional() {
        // Right panel: outward is +x; 18dp drag / 12dp release scale.
        assertTrue(pocoSidePanelShouldClose(19f, 4f, true, 18f))
        assertTrue(pocoSidePanelShouldClose(13f, 2f, true, 12f))
        assertFalse(pocoSidePanelShouldClose(-30f, 0f, true, 18f))
        // Left panel: outward is -x.
        assertTrue(pocoSidePanelShouldClose(-19f, 4f, false, 18f))
        assertFalse(pocoSidePanelShouldClose(30f, 0f, false, 18f))
        // Vertical scroll intent never closes.
        assertFalse(pocoSidePanelShouldClose(20f, 40f, true, 18f))
        assertFalse(pocoSidePanelShouldClose(-20f, -40f, false, 18f))
    }
}
