package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NfcControlLabelsTest {
    @Test
    fun recognizesNfcSettingsAndTileLabels() {
        listOf("NFC", "NFC, Off. Button", "nfc_switch", "Near field communication", "תקשורת שדה קרוב")
            .forEach { assertTrue(isNfcControlLabel(it)) }
    }

    @Test
    fun ignoresUnrelatedLabels() {
        listOf("Bluetooth", "incompatible", "infc").forEach { assertFalse(isNfcControlLabel(it)) }
    }
}
