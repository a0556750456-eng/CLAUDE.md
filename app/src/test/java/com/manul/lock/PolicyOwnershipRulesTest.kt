package com.manul.lock

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyOwnershipRulesTest {
    @Test
    fun systemAndUnknownPackagesAreIneligibleAndPreviouslyOwnedSuspensionsAreReleased() {
        assertTrue(isUserAppFlags(0))
        assertFalse(isUserAppFlags(null))
        assertFalse(isUserAppFlags(ApplicationInfo.FLAG_SYSTEM))
        assertFalse(isUserAppFlags(ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
        val flags = mapOf("user" to 0, "system" to ApplicationInfo.FLAG_SYSTEM)
        val desired = flags.keys.filterTo(mutableSetOf()) { isUserAppFlags(flags[it]) }
        val plan = resolvePolicyOwnership(listOf(desired), setOf("system"), setOf("system"))
        assertEquals(setOf("user"), plan.suspend)
        assertEquals(setOf("system"), plan.release)
    }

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
