package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class DnsTopSwitchOrderTest {
    @Test fun alwaysOnAndStrictImmediatelyBelowMaster() {
        assertEquals(listOf("master", "always_on", "strict"), DNS_TOP_SWITCH_ORDER)
    }
}
