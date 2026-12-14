package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiFilterTest {
    @Test
    fun allowlistAndDenylistMatchExactNetworkNames() {
        val allow = WifiFilter(true, setOf("Home"))
        assertTrue(allow.allows("Home"))
        assertFalse(allow.allows("home"))
        val deny = WifiFilter(false, setOf("Home"))
        assertFalse(deny.allows("Home"))
        assertTrue(deny.allows("Guest"))
        assertTrue(WifiFilter(null, emptySet()).allows("Guest"))
        assertFalse(WifiFilter(true, emptySet(), "unavailable").allows("Home"))
    }
}
