package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteDraftKeyTest {
    @Test
    fun oppositeRestrictionValuesShareOneDraftKey() {
        assertEquals(
            remoteDraftKey("restriction", "wifi:block"),
            remoteDraftKey("restriction", "wifi:allow"),
        )
        assertEquals(
            remoteDraftKey("restriction", "bluetooth:block"),
            remoteDraftKey("restriction", "bluetooth:allow"),
        )
    }

    @Test
    fun scheduleAndModeChangesReplaceEarlierIntent() {
        assertEquals(remoteDraftKey("schedule", "pause"), remoteDraftKey("schedule", "resume"))
        assertEquals(remoteDraftKey("mode", "console"), remoteDraftKey("mode", "kiosk"))
        assertEquals(remoteDraftKey("mode", "kiosk"), remoteDraftKey("mode", "off"))
    }

    @Test
    fun appCommandsRemainSeparatePerPackageAndPreviewKeyWins() {
        assertNotEquals(remoteDraftKey("app_control", "com.example.one"), remoteDraftKey("app_control", "com.example.two"))
        assertEquals("remote:bluetooth", remoteDraftKey("restriction", "bluetooth:block", "remote:bluetooth"))
    }

    private fun assertNotEquals(expected: String, actual: String) {
        org.junit.Assert.assertNotEquals(expected, actual)
    }
}
