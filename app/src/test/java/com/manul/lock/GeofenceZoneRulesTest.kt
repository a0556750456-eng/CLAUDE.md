package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

class GeofenceZoneRulesTest {
    private val utc = ZoneId.of("UTC")

    private fun zone(
        activeRanges: String,
        activeHoursEnabled: Boolean = true,
        activeStartMinute: Int = 22 * 60,
        activeEndMinute: Int = 7 * 60,
    ) = GeofenceZoneEntity(
        id = "zone",
        name = "Test zone",
        latitude = 32.0,
        longitude = 34.0,
        radiusMeters = 300f,
        enabled = true,
        activeHoursEnabled = activeHoursEnabled,
        activeStartMinute = activeStartMinute,
        activeEndMinute = activeEndMinute,
        activeRanges = activeRanges,
    )

    @Test
    fun multipleActiveRangesAreCombinedAsOneLocationWindow() {
        val zone = zone("540-720,780-900")
        assertTrue(zone.isWithinActiveHours(LocalTime.of(9, 0)))
        assertTrue(zone.isWithinActiveHours(LocalTime.of(11, 59)))
        assertFalse(zone.isWithinActiveHours(LocalTime.of(12, 0)))
        assertTrue(zone.isWithinActiveHours(LocalTime.of(13, 0)))
        assertFalse(zone.isWithinActiveHours(LocalTime.of(15, 0)))
    }

    @Test
    fun overnightRangeIncludesLateNightAndEarlyMorningButExcludesEnd() {
        val zone = zone("1320-420")
        assertTrue(zone.isWithinActiveHours(LocalTime.of(22, 0)))
        assertTrue(zone.isWithinActiveHours(LocalTime.of(23, 59)))
        assertTrue(zone.isWithinActiveHours(LocalTime.of(6, 59)))
        assertFalse(zone.isWithinActiveHours(LocalTime.of(7, 0)))
        assertFalse(zone.isWithinActiveHours(LocalTime.of(21, 59)))
    }

    @Test
    fun nextBoundaryUsesTheNextOvernightEnd() {
        val zone = zone("1320-420,600-660")
        val now = Instant.parse("2024-01-01T23:00:00Z")
        assertEquals(
            Instant.parse("2024-01-02T07:00:00Z"),
            zone.nextActiveHoursBoundary(now, utc),
        )
    }

    @Test
    fun legacySingleRangeIsUsedWhenNoEncodedRangesExist() {
        val zone = zone("", activeStartMinute = 22 * 60, activeEndMinute = 7 * 60)
        assertTrue(zone.isWithinActiveHours(LocalTime.of(23, 0)))
        assertFalse(zone.isWithinActiveHours(LocalTime.of(12, 0)))
    }

    @Test
    fun disabledOrAlwaysActiveZoneHasNoScheduledBoundary() {
        assertNull(zone("1320-420", activeHoursEnabled = false).nextActiveHoursBoundary(
            Instant.parse("2024-01-01T12:00:00Z"), utc,
        ))
        assertFalse(zone("1320-420", activeHoursEnabled = false).isWithinActiveHours(LocalTime.NOON) == false)
    }
}
