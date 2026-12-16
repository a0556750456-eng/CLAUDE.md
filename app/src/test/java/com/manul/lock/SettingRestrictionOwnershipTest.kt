package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingRestrictionOwnershipTest {
    @Test
    fun doesNotAdoptOrClearRestrictionsThatWereAlreadyEnabledExternally() {
        val plan = resolveSettingRestrictionOwnership(
            desired = emptySet(),
            owned = emptySet(),
            currentlyEnabled = setOf("wifi", "bluetooth", "location"),
        )
        assertEquals(emptySet<String>(), plan.add)
        assertEquals(emptySet<String>(), plan.clear)
        assertEquals(emptySet<String>(), plan.keep)
    }

    @Test
    fun turningOffOneSourceKeepsRestrictionsStillRequiredByAnotherSource() {
        val plan = resolveSettingRestrictionOwnership(
            desired = setOf("wifi"),
            owned = setOf("wifi", "bluetooth"),
            currentlyEnabled = setOf("wifi", "bluetooth"),
        )
        assertEquals(emptySet<String>(), plan.add)
        assertEquals(setOf("bluetooth"), plan.clear)
        assertEquals(setOf("wifi"), plan.keep)
    }

    @Test
    fun onlyNewlyAppliedRestrictionsBecomeOwned() {
        val plan = resolveSettingRestrictionOwnership(
            desired = setOf("wifi", "date"),
            owned = emptySet(),
            currentlyEnabled = setOf("bluetooth"),
        )
        assertEquals(setOf("wifi", "date"), plan.add)
        assertEquals(emptySet<String>(), plan.clear)
    }

    @Test
    fun releasesOnlyRestrictionsPresentInOwnershipLedger() {
        val plan = resolveSettingRestrictionOwnership(
            desired = emptySet(),
            owned = setOf("wifi"),
            currentlyEnabled = setOf("wifi", "bluetooth"),
        )
        assertEquals(setOf("wifi"), plan.clear)
        assertEquals(emptySet<String>(), plan.add)
    }
}
