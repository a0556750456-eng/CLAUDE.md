package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureRestrictionsTest {
    @Test
    fun turningOffOneSwitchKeepsOtherPolicyActive() {
        val both = CaptureRestrictions(screen = true, thirdParty = true)
        assertTrue(both.withScreen(false).platformBlocked)
        assertTrue(both.withThirdParty(false).platformBlocked)
    }

    @Test
    fun platformPolicyClearsWhenLastSwitchIsDisabled() {
        val onlyThirdParty = CaptureRestrictions(screen = false, thirdParty = true)
        assertFalse(onlyThirdParty.withThirdParty(false).platformBlocked)
        val onlyScreen = CaptureRestrictions(screen = true, thirdParty = false)
        assertFalse(onlyScreen.withScreen(false).platformBlocked)
    }
}
