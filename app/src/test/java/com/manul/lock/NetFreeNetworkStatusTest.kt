package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetFreeNetworkStatusTest {
    @Test
    fun acceptsUserSuppliedResponseWithoutExposingUserId() {
        val result = NetFreeCertificateManager.parseNetworkStatus(
            """{"isNetFree":true,"provider":"NetFree","sector":"Default","userId":12345}""",
        )
        assertTrue(result.connected == true)
        assertEquals("NetFree", result.provider)
        assertEquals("Default", result.sector)
        assertFalse(result.toString().contains("12345"))
    }

    @Test
    fun rejectsHtmlAndExplicitNegativeStatus() {
        assertEquals(false, NetFreeCertificateManager.parseNetworkStatus("<html>login</html>").connected)
        assertEquals(
            false,
            NetFreeCertificateManager.parseNetworkStatus("""{"isNetFree":false,"provider":"NetFree"}""").connected,
        )
    }

    @Test
    fun acceptsProviderAndUserFieldsWithoutExplicitFlag() {
        assertEquals(true, NetFreeCertificateManager.parseNetworkStatus("""{"provider":"NetFree"}""").connected)
        assertEquals(true, NetFreeCertificateManager.parseNetworkStatus("""{"userId":12345}""").connected)
        assertEquals(false, NetFreeCertificateManager.parseNetworkStatus("""{"error":"unavailable"}""").connected)
    }
}
