package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppStatusViewerTest {
    @Test
    fun recognizesViewerButNotStatusNavigation() {
        assertTrue(isWhatsAppStatusViewerId("com.whatsapp.status.playback.StatusPlaybackActivity"))
        assertTrue(isWhatsAppStatusViewerId("com.whatsapp:id/status_viewer"))
        assertFalse(isWhatsAppStatusViewerId("com.whatsapp:id/status_tab"))
        assertFalse(isWhatsAppStatusViewerId("com.whatsapp:id/updates_tab"))
    }
}
