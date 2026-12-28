package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherModeSeparationTest {
    @Test
    fun floatingButtonKeysAreSeparatePerMode() {
        assertEquals(
            "stage9_qs_tile_single_wifi",
            kioskFloatingIconKey(ManulHomeLauncher.MODE_SINGLE, "wifi"),
        )
        assertEquals(
            "stage9_qs_tile_multi_wifi",
            kioskFloatingIconKey(ManulHomeLauncher.MODE_MULTI, "wifi"),
        )
        assertEquals(
            "stage9_qs_tile_console_wifi",
            kioskFloatingIconKey(ManulHomeLauncher.MODE_CONSOLE, "wifi"),
        )
        assertEquals(
            "stage9_qs_tile_single_wifi",
            kioskFloatingIconKey("SINGLE_KIOSK", "wifi"),
        )
        assertEquals(
            "stage9_qs_tile_multi_wifi",
            kioskFloatingIconKey("MULTI_KIOSK", "wifi"),
        )
        assertEquals(
            "stage9_qs_tile_console_wifi",
            kioskFloatingIconKey("CONSOLE", "wifi"),
        )
    }

    @Test
    fun perModeChoiceWinsOverLegacySharedChoice() {
        // Off for this mode stays off even if legacy shared was on.
        assertEquals(false, resolveKioskFloatingIconEnabled(false, true))
        assertEquals(true, resolveKioskFloatingIconEnabled(true, false))
        // No per-mode choice yet: legacy is the first-time fallback.
        assertEquals(true, resolveKioskFloatingIconEnabled(null, true))
        assertEquals(false, resolveKioskFloatingIconEnabled(null, false))
    }

    @Test
    fun effectiveSingleTargetUsesScheduledChoiceOnlyInScheduledSingle() {
        assertEquals(
            "scheduled.app",
            ManulHomeLauncher.resolveEffectiveSingleKioskTarget(
                ScheduledHomeMode.SINGLE_KIOSK.name,
                setOf("scheduled.app"),
                "permanent.app",
            ),
        )
        assertEquals(
            "permanent.app",
            ManulHomeLauncher.resolveEffectiveSingleKioskTarget(
                ScheduledHomeMode.SINGLE_KIOSK.name,
                emptySet(),
                "permanent.app",
            ),
        )
        assertEquals(
            "permanent.app",
            ManulHomeLauncher.resolveEffectiveSingleKioskTarget(
                ScheduledHomeMode.MULTI_KIOSK.name,
                setOf("scheduled.app"),
                "permanent.app",
            ),
        )
        assertEquals(
            "",
            ManulHomeLauncher.resolveEffectiveSingleKioskTarget(null, emptySet(), null),
        )
    }
}
