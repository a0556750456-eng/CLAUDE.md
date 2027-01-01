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
    fun passwordLockoutBacksOffAndCaps() {
        assertEquals(0L, SecondSpace.passwordLockDurationMillis(0))
        assertEquals(0L, SecondSpace.passwordLockDurationMillis(4))
        assertEquals(30_000L, SecondSpace.passwordLockDurationMillis(5))
        assertEquals(60_000L, SecondSpace.passwordLockDurationMillis(6))
        assertEquals(15 * 60_000L, SecondSpace.passwordLockDurationMillis(50))
    }

    @Test
    fun passwordMatchFailsClosedOnEmptyAndMalformed() {
        val salt = ByteArray(32) { it.toByte() }
        val spec = javax.crypto.spec.PBEKeySpec("secret1".toCharArray(), salt, 120_000, 256)
        val hash = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertTrue(SecondSpace.passwordMatches(hash.hex(), salt.hex(), "secret1"))
        assertFalse(SecondSpace.passwordMatches(hash.hex(), salt.hex(), "wrong"))
        // Empty password must fail closed, never crash PBKDF2.
        assertFalse(SecondSpace.passwordMatches(hash.hex(), salt.hex(), ""))
        assertFalse(SecondSpace.passwordMatches(null, salt.hex(), "secret1"))
        assertFalse(SecondSpace.passwordMatches(hash.hex(), null, "secret1"))
        assertFalse(SecondSpace.passwordMatches("not-a-hash", salt.hex(), "secret1"))
        assertFalse(SecondSpace.passwordMatches(hash.hex(), "", "secret1"))
    }

    @Test
    fun orphanSecondaryUserIsAdoptedOnlyWithUniqueProof() {
        assertEquals(
            SecondSpace.OrphanDecision.NONE,
            SecondSpace.orphanDecision(recordedExists = true, secondaryCount = 1, verifiedCount = 0),
        )
        assertEquals(
            SecondSpace.OrphanDecision.NONE,
            SecondSpace.orphanDecision(recordedExists = false, secondaryCount = 0, verifiedCount = 0),
        )
        assertEquals(
            SecondSpace.OrphanDecision.ADOPT_VERIFIED,
            SecondSpace.orphanDecision(recordedExists = false, secondaryCount = 1, verifiedCount = 1),
        )
        // Unproven or ambiguous: block creation, never adopt/delete.
        assertEquals(
            SecondSpace.OrphanDecision.BLOCK_UNRECORDED,
            SecondSpace.orphanDecision(recordedExists = false, secondaryCount = 1, verifiedCount = 0),
        )
        assertEquals(
            SecondSpace.OrphanDecision.BLOCK_UNRECORDED,
            SecondSpace.orphanDecision(recordedExists = false, secondaryCount = 2, verifiedCount = 2),
        )
    }

    @Test
    fun entryOnlyForManaged() {
        assertTrue(SecondSpace.entryAllowed(SecondSpace.Kind.MANAGED))
        assertFalse(SecondSpace.entryAllowed(SecondSpace.Kind.LEGACY_UNMANAGED))
        assertFalse(SecondSpace.entryAllowed(SecondSpace.Kind.UNKNOWN))
        assertFalse(SecondSpace.entryAllowed(SecondSpace.Kind.NONE))
    }
}
