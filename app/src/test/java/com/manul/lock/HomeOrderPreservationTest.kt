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
    fun newVisibleAppsAreAppendedWithoutDroppingInvisibleOnes() {
        val merged = mergeHomeOrderPreservingInvisible(
            savedOrder = listOf("a", "hidden"),
            visibleReordered = listOf("a", "new"),
        )
        assertEquals(listOf("a", "hidden", "new"), merged)
    }
}
