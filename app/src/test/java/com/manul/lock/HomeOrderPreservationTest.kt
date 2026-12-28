package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeOrderPreservationTest {
    @Test
    fun scheduleHiddenAppKeepsItsHomeSlotWhenOthersAreReordered() {
        // "b" is hidden by a time schedule while the user drags d before a.
        val merged = mergeHomeOrderPreservingInvisible(
            savedOrder = listOf("a", "b", "c", "d"),
            visibleReordered = listOf("d", "a", "c"),
        )
        // b keeps slot 2, so it returns exactly there after the schedule.
        assertEquals(listOf("d", "b", "a", "c"), merged)
    }

    @Test
    fun drawerOnlyAppDoesNotReturnToHomeAfterRelease() {
        // "drawer" is approved but was never put on Home; a schedule
        // hiding and releasing it must not add it to Home.
        val home = resolveHomeMembership(
            initialized = true,
            savedHomeApps = setOf("a", "b"),
            approvedApps = setOf("a", "b", "drawer"),
            drawerOnlyApps = setOf("drawer"),
            folderMembers = emptySet(),
            dockApps = emptySet(),
        )
        assertEquals(setOf("a", "b"), home)
    }

    @Test
    fun firstRunSeedsHomeFromExistingLayout() {
        val home = resolveHomeMembership(
            initialized = false,
            savedHomeApps = emptySet(),
            approvedApps = setOf("a", "drawer", "folder", "dock"),
            drawerOnlyApps = setOf("drawer"),
            folderMembers = setOf("folder"),
            dockApps = setOf("dock"),
        )
        assertEquals(setOf("a"), home)
    }

    @Test
    fun newVisibleAppsAreAppendedWithoutDroppingInvisibleOnes() {
        val merged = mergeHomeOrderPreservingInvisible(
            savedOrder = listOf("a", "hidden"),
            visibleReordered = listOf("a", "new"),
        )
        assertEquals(listOf("a", "hidden", "new"), merged)
    }
}
