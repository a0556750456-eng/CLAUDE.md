package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickTileSupportTest {
    @Test fun restrictionWinsOverMissingGrant() {
        assertEquals(
            "blocked_by_restriction",
            secureSettingTileBlocker(
                hasWriteSecureSettings = false,
                blockedByRestriction = true,
            ),
        )
    }

    @Test fun missingSecureGrantIsNamed() {
        assertEquals(
            "missing_write_secure_settings",
            secureSettingTileBlocker(
                hasWriteSecureSettings = false,
                blockedByRestriction = false,
            ),
        )
    }

    @Test fun grantedAndUnblockedHasNoBlocker() {
        assertNull(
            secureSettingTileBlocker(
                hasWriteSecureSettings = true,
                blockedByRestriction = false,
            ),
        )
    }
}
