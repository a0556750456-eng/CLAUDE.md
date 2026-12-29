package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuspensionRefusalTest {
    @Test
    fun screenshotAndProtectedSystemPackagesNeverSuspended() {
        assertTrue(SuspensionRefusal.isProtected("com.android.screenshot"))
        assertTrue(SuspensionRefusal.isProtected("com.android.systemui"))
        assertFalse(SuspensionRefusal.shouldAttempt("com.android.screenshot", 0, 1_000))
        assertTrue(SuspensionRefusal.shouldAttempt("com.example.app", 0, 1_000))
    }

    @Test
    fun refusedPackageIsNotRetriedInLoop() {
        val now = 10_000_000L
        assertFalse(SuspensionRefusal.shouldAttempt("com.example.app", now - 60_000, now))
        assertTrue(SuspensionRefusal.shouldAttempt(
            "com.example.app", now - SuspensionRefusal.REFUSAL_TTL_MS - 1, now))
    }

    @Test
    fun appDisabledByAnotherRuleStaysVisibleInEveryPicker() {
        // Disabled by another schedule/location/quota: visible with
        // badge, addable. Permanently disabled manually: hidden.
        assertTrue(isVisibleInTimeManagementPicker(
            "sched.app", emptySet(), setOf("sched.app"), emptySet(), false))
        assertEquals(false, isVisibleInTimeManagementPicker(
            "perm.app", setOf("perm.app"), setOf("perm.app"), emptySet(), false))
    }
}
