package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondSpaceKindTest {
    @Test
    fun noSpaceIsNone() {
        assertEquals(
            SecondSpace.Kind.NONE,
            SecondSpace.classify(exists = false, profileOwnerKnown = null, recordedManaged = false),
        )
    }

    @Test
    fun verifiedProfileOwnerIsManaged() {
        assertEquals(
            SecondSpace.Kind.MANAGED,
            SecondSpace.classify(exists = true, profileOwnerKnown = true, recordedManaged = false),
        )
    }

    @Test
    fun recordedManagedCreationIsManagedEvenWhenAndroidWillNotSay() {
        assertEquals(
            SecondSpace.Kind.MANAGED,
            SecondSpace.classify(exists = true, profileOwnerKnown = null, recordedManaged = true),
        )
    }

    @Test
    fun legacySpaceWithoutManulAdminIsUnmanaged() {
        // The pre-1417 space: exists, Android says Manul is not the
        // profile owner inside it, and it was never recorded as managed.
        assertEquals(
            SecondSpace.Kind.LEGACY_UNMANAGED,
            SecondSpace.classify(exists = true, profileOwnerKnown = false, recordedManaged = false),
        )
    }

    @Test
    fun unverifiedSpaceIsUnknownNotManaged() {
        assertEquals(
            SecondSpace.Kind.UNKNOWN,
            SecondSpace.classify(exists = true, profileOwnerKnown = null, recordedManaged = false),
        )
    }

    @Test
    fun staleRecordNeverOverridesProofManulIsNotAdmin() {
        assertEquals(
            SecondSpace.Kind.LEGACY_UNMANAGED,
            SecondSpace.classify(exists = true, profileOwnerKnown = false, recordedManaged = true),
        )
    }

    @Test
    fun managedWithoutProfileOwnerProofWarns() {
        assertTrue(
            SecondSpace.managedUnverifiedWarning(SecondSpace.Kind.MANAGED, false),
        )
        assertFalse(
            SecondSpace.managedUnverifiedWarning(SecondSpace.Kind.MANAGED, true),
        )
        assertFalse(
            SecondSpace.managedUnverifiedWarning(SecondSpace.Kind.UNKNOWN, false),
        )
        val status = SecondSpace.Status(
            deviceOwner = true, exists = true, userId = 10, currentUserId = 0,
            kind = SecondSpace.Kind.MANAGED, message = "",
            profileOwnerVerified = false,
        )
        assertTrue(status.unverifiedWarning)
    }

    @Test
    fun entryOnlyForManaged() {
        assertTrue(SecondSpace.entryAllowed(SecondSpace.Kind.MANAGED))
        assertFalse(SecondSpace.entryAllowed(SecondSpace.Kind.LEGACY_UNMANAGED))
        assertFalse(SecondSpace.entryAllowed(SecondSpace.Kind.UNKNOWN))
        assertFalse(SecondSpace.entryAllowed(SecondSpace.Kind.NONE))
    }
}
