package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class LockTaskPolicyOwnershipTest {
    @Test
    fun enablingAddsOnlyRequiredPackagesAndTracksOnlyNewEntries() {
        val current = setOf("system.admin", "other.kiosk")
        val original = current
        val required = setOf("com.manul.lock", "com.example.target")

        val (desired, owned) = planManulLockTaskEnable(
            currentPackages = current,
            previouslyOwnedPackages = emptySet(),
            originalPackages = original,
            requiredPackages = required,
        )

        assertEquals(setOf("system.admin", "other.kiosk", "com.manul.lock", "com.example.target"), desired)
        assertEquals(required, owned)
    }

    @Test
    fun disablingRemovesOnlyPackagesManulAdded() {
        val current = setOf(
            "system.admin",
            "other.kiosk",
            "com.manul.lock",
            "com.example.target",
            "another.admin.added.later",
        )
        val owned = setOf("com.manul.lock", "com.example.target")

        assertEquals(
            setOf("system.admin", "other.kiosk", "another.admin.added.later"),
            planManulLockTaskDisable(current, owned),
        )
    }

    @Test
    fun changingTargetRemovesPreviousManulEntriesButPreservesExternalEntries() {
        val current = setOf("system.admin", "com.manul.lock", "com.old.target", "external.addition")
        val previouslyOwned = setOf("com.manul.lock", "com.old.target")
        val original = setOf("system.admin")
        val required = setOf("com.manul.lock", "com.new.target")

        val (desired, owned) = planManulLockTaskEnable(
            currentPackages = current,
            previouslyOwnedPackages = previouslyOwned,
            originalPackages = original,
            requiredPackages = required,
        )

        assertEquals(setOf("system.admin", "external.addition", "com.manul.lock", "com.new.target"), desired)
        assertEquals(required, owned)
    }

    @Test
    fun noOwnedEntriesLeavesAllCurrentPackagesUntouched() {
        val current = setOf("system.admin", "another.admin.added.later")

        assertEquals(current, planManulLockTaskDisable(current, emptySet()))
    }
}
