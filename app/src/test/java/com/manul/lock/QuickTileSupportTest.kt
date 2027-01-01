package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun installerTilesMissingWithoutGrant() {
        val none = KioskTileGrants()
        assertEquals(
            KioskTileGrant.INSTALLER_WRITE_SECURE,
            kioskTileMissingGrant("airplane", none),
        )
        assertEquals(
            KioskTileGrant.INSTALLER_WRITE_SECURE,
            kioskTileMissingGrant("battery_saver", none),
        )
        assertNull(
            kioskTileMissingGrant("airplane", KioskTileGrants(writeSecureSettings = true)),
        )
    }

    @Test fun writeSettingsAndOwnerTiles() {
        val none = KioskTileGrants()
        assertEquals(KioskTileGrant.WRITE_SETTINGS, kioskTileMissingGrant("hotspot", none))
        assertEquals(KioskTileGrant.WRITE_SETTINGS, kioskTileMissingGrant("rotation", none))
        assertEquals(KioskTileGrant.OWNER, kioskTileMissingGrant("wifi", none))
        assertEquals(KioskTileGrant.DEVICE_OWNER, kioskTileMissingGrant("location", none))
        assertEquals(KioskTileGrant.CARRIER, kioskTileMissingGrant("cellular", none))
        // Brightness works with either the app-op or ownership.
        assertNull(kioskTileMissingGrant("brightness", KioskTileGrants(owner = true)))
        assertNull(kioskTileMissingGrant("brightness", KioskTileGrants(writeSettings = true)))
        // Owner can grant runtime Bluetooth/camera itself.
        assertNull(kioskTileMissingGrant("bluetooth", KioskTileGrants(owner = true)))
        assertNull(kioskTileMissingGrant("flashlight", KioskTileGrants(owner = true)))
        // Ungated tiles never warn.
        assertNull(kioskTileMissingGrant("volume", none))
        assertNull(kioskTileMissingGrant("close_app", none))
    }

    @Test fun missingGrantHiddenInShadeExceptRuntime() {
        assertTrue(kioskTileHiddenInShade(KioskTileGrant.INSTALLER_WRITE_SECURE))
        assertTrue(kioskTileHiddenInShade(KioskTileGrant.WRITE_SETTINGS))
        assertTrue(kioskTileHiddenInShade(KioskTileGrant.DEVICE_OWNER))
        assertTrue(kioskTileHiddenInShade(KioskTileGrant.CARRIER))
        assertFalse(kioskTileHiddenInShade(KioskTileGrant.BLUETOOTH))
        assertFalse(kioskTileHiddenInShade(KioskTileGrant.CAMERA))
        assertFalse(kioskTileHiddenInShade(null))
    }
}
