package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class PolicyOwnershipRulesTest {
    @Test
    fun settingRestrictionsUseMostRestrictiveActiveSource() {
        assertEquals(
            setOf("wifi", "time"),
            resolveMostRestrictiveRestrictions(listOf(setOf("wifi"), setOf("wifi", "time"), emptySet())),
        )
    }

    @Test
    fun manualAndScheduledLocksRemainUntilBothSourcesRelease() {
        val plan = resolvePolicyOwnership(
            listOf(setOf("app"), setOf("app", "other")),
            owned = setOf("app", "other"),
            alreadySuspended = setOf("app", "other"),
        )
        assertEquals(setOf("app", "other"), plan.desired)
        assertEquals(emptySet<String>(), plan.suspend)
        assertEquals(emptySet<String>(), plan.release)
        val afterSchedule = resolvePolicyOwnership(
            listOf(setOf("app"), emptySet()),
            owned = setOf("app", "other"),
            alreadySuspended = setOf("app", "other"),
        )
        assertEquals(setOf("other"), afterSchedule.release)
    }

    @Test
    fun externallySuspendedAppsAreNeverClaimedOrReleased() {
        val plan = resolvePolicyOwnership(
            listOf(emptySet()),
            owned = emptySet(),
            alreadySuspended = setOf("external"),
        )
        assertEquals(emptySet<String>(), plan.suspend)
        assertEquals(emptySet<String>(), plan.release)
    }

    @Test
    fun disabledSourceDoesNotRemoveAnotherSourcesRestriction() {
        val plan = resolvePolicyOwnership(
            listOf(setOf("app"), emptySet()),
            owned = setOf("app"),
            alreadySuspended = setOf("app"),
        )
        assertEquals(emptySet<String>(), plan.release)
    }
}
