package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CellZoneManagerTest {
    @Test
    fun matchingCellsNeverProveEntryOrExit() {
        // Same cells as captured: no drastic exit, and (by design in
        // the automation) no entry either -- cellular is exit-only.
        assertFalse(
            CellZoneManager.isDrasticExit(
                capturedCells = setOf("lte:1:2:3:4", "lte:1:2:3:5"),
                currentCells = setOf("lte:1:2:3:4"),
            ),
        )
    }

    @Test
    fun drasticExitOnlyWhenEveryCapturedCellIsGone() {
        assertTrue(
            CellZoneManager.isDrasticExit(
                capturedCells = setOf("lte:1:2:3:4", "lte:1:2:3:5"),
                currentCells = setOf("lte:1:2:9:9", "gsm:1:2:9:9"),
            ),
        )
        // One captured neighbour still visible: not drastic.
        assertFalse(
            CellZoneManager.isDrasticExit(
                capturedCells = setOf("lte:1:2:3:4", "lte:1:2:3:5"),
                currentCells = setOf("lte:1:2:9:9", "lte:1:2:3:5"),
            ),
        )
    }

    @Test
    fun unknownCellsProveNothing() {
        // No capture, or no readable cells now (no signal / permission
        // / airplane mode): UNKNOWN must not change proven state.
        assertFalse(CellZoneManager.isDrasticExit(emptySet(), setOf("lte:1:2:3:4")))
        assertFalse(CellZoneManager.isDrasticExit(setOf("lte:1:2:3:4"), emptySet()))
        assertFalse(CellZoneManager.isDrasticExit(emptySet(), emptySet()))
    }
}
