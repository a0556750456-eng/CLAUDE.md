package com.manul.lock

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyOwnershipRulesTest {
    @Test
    fun manualSwitchIsActiveOnlyWhenSelectedAndActuallyEnforcedByManul() {
        assertTrue(isManualRestrictionApplied(manualSelected = true, isDeviceOwner = true, enforcedByManul = true))
        assertFalse(isManualRestrictionApplied(manualSelected = false, isDeviceOwner = true, enforcedByManul = true))
        assertFalse(isManualRestrictionApplied(manualSelected = true, isDeviceOwner = false, enforcedByManul = true))
        assertFalse(isManualRestrictionApplied(manualSelected = true, isDeviceOwner = true, enforcedByManul = false))
    }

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
    fun independentRestrictionSourcesDoNotClearEachOther() {
        val manual = setOf("bluetooth")
        val preset = setOf("bluetooth", "date_time")
        val remote = setOf("bluetooth", "wifi")
        val hotspot = setOf("tethering")

        assertEquals(
            setOf("bluetooth", "date_time", "wifi", "tethering"),
            resolveMostRestrictiveRestrictions(listOf(manual, preset, remote, hotspot)),
        )
        assertEquals(
            setOf("bluetooth", "date_time", "tethering"),
            resolveMostRestrictiveRestrictions(listOf(manual, preset, emptySet(), hotspot)),
        )
        assertEquals(
            setOf("date_time", "tethering"),
            resolveMostRestrictiveRestrictions(listOf(emptySet(), preset - "bluetooth", emptySet(), hotspot)),
        )
        assertEquals(
            emptySet<String>(),
            resolveMostRestrictiveRestrictions(listOf(emptySet(), emptySet(), emptySet(), emptySet())),
        )

        val stillOwned = resolveSettingRestrictionOwnership(
            desired = setOf("bluetooth"),
            owned = setOf("bluetooth", "wifi"),
            currentlyEnabled = setOf("bluetooth", "wifi"),
        )
        assertEquals(setOf("wifi"), stillOwned.clear)
        assertEquals(setOf("bluetooth"), stillOwned.keep)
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
    @Test
    fun scheduledHideOnlyReleasesAppsOwnedByScheduleAndPreservesPermanentOrExternalHides() {
        val plan = resolveScheduledHiddenOwnership(
            desired = setOf("new", "permanent", "external"),
            owned = setOf("old", "permanent"),
            alreadyHidden = setOf("old", "permanent", "external"),
            permanentlyHidden = setOf("permanent"),
        )
        assertEquals(setOf("new"), plan.hide)
        assertEquals(setOf("old"), plan.unhide)
        assertEquals(emptySet<String>(), plan.keep)
    }

    @Test
    fun removingScheduleDoesNotReleaseManualSuspension() {
        val plan = resolvePolicyOwnership(
            sources = listOf(setOf("manually-blocked"), emptySet()),
            owned = setOf("manually-blocked", "schedule-only"),
            alreadySuspended = setOf("manually-blocked", "schedule-only"),
        )
        assertEquals(setOf("schedule-only"), plan.release)
        assertEquals(emptySet<String>(), plan.suspend)
    }

}
