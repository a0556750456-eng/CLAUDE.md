package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SupabaseSessionRefreshTest {
    private fun jwt(expiresAt: Long): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("""{"alg":"none"}""".toByteArray())
        val payload = encoder.encodeToString("""{"exp":$expiresAt}""".toByteArray())
        return "$header.$payload.signature"
    }

    @Test
    fun expiryIsReadFromJwtPayload() {
        assertEquals(2_000_000_000L, supabaseJwtExpiresAtSeconds(jwt(2_000_000_000L)))
        assertEquals(null, supabaseJwtExpiresAtSeconds("not-a-jwt"))
    }

    @Test
    fun tokenRefreshesBeforeItExpires() {
        val now = 1_700_000_000L
        assertTrue(isSupabaseAccessTokenExpiring(jwt(now - 1), now))
        assertTrue(isSupabaseAccessTokenExpiring(jwt(now + 60), now))
        assertFalse(isSupabaseAccessTokenExpiring(jwt(now + 3600), now))
        assertFalse(isSupabaseAccessTokenExpiring("opaque", now))
    }

    @Test
    fun expiredSessionErrorsAreRecognizedWithoutRawDisplay() {
        assertTrue(isSupabaseSessionExpiredError(401, "JWT expired"))
        assertTrue(isSupabaseSessionExpiredError(403, "PGRST303 JWT expired"))
        assertFalse(isSupabaseSessionExpiredError(403, "row-level security policy"))
        assertEquals(
            "ההתחברות פגה. יש להתחבר מחדש לחשבון הניהול מרחוק.",
            SupabaseSessionExpiredException().message,
        )
    }

    @Test
    fun rejectedRefreshTokenIsDistinguishedFromNetworkFailure() {
        assertTrue(isSupabaseRefreshTokenRejected(400, "Invalid Refresh Token: Already Used"))
        assertTrue(isSupabaseRefreshTokenRejected(401, "session_not_found"))
        assertFalse(isSupabaseRefreshTokenRejected(503, "temporarily unavailable"))
    }

    @Test
    fun authErrorsAreClearHebrew() {
        assertTrue(supabaseAuthErrorMessage("Invalid login credentials")!!.contains("אינם נכונים"))
        assertTrue(supabaseAuthErrorMessage("Email not confirmed")!!.contains("לא אומת"))
        assertEquals(null, supabaseAuthErrorMessage("unexpected"))
    }
}
