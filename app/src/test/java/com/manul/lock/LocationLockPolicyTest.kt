package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationLockPolicyTest {
    @Test
    fun anyEnabledZoneLocksLocationOn() {
        assertFalse(LocationLockPolicy.shouldLock(0))
        assertTrue(LocationLockPolicy.shouldLock(1))
        assertTrue(LocationLockPolicy.shouldLock(5))
    }

    @Test
    fun restoreOffOnlyWhenItWasOffAndNoOtherHolder() {
        assertTrue(LocationLockPolicy.shouldRestoreOff(wasOnBeforeLock = false, heldByOtherSource = false))
        assertFalse(LocationLockPolicy.shouldRestoreOff(wasOnBeforeLock = true, heldByOtherSource = false))
        assertFalse(LocationLockPolicy.shouldRestoreOff(wasOnBeforeLock = false, heldByOtherSource = true))
    }
}
