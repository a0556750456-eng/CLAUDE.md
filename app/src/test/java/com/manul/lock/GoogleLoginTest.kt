package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class GoogleLoginTest {
    @Test
    fun oauthCookiePreservesTokenCharacters() {
        assertEquals("a+b/=", googleOAuthCookie("other=1; oauth_token=a+b%2F%3D; next=2"))
        assertNull(googleOAuthCookie("oauth_token_other=abc"))
    }

    @Test
    fun exchangeResponseUsesReturnedEmailAndWholeToken() {
        assertEquals(
            "actual@example.com" to "a=b",
            parseGoogleAuthResponse("input@example.com", "Email=actual@example.com\r\nToken=a=b\n"),
        )
        assertEquals(
            "input@example.com" to "token",
            parseGoogleAuthResponse("input@example.com", "Token=token"),
        )
    }

    @Test(expected = IOException::class)
    fun exchangeResponseRequiresToken() {
        parseGoogleAuthResponse("input@example.com", "Error=BadAuthentication")
    }
}
