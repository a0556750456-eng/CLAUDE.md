package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class GeofenceZoneRulesTest {
    private val utc = ZoneId.of("UTC")

    private fun zone(
        activeRanges: String,
        activeHoursEnabled: Boolean = true,
        activeStartMinute: Int = 22 * 60,
        activeEndMinute: Int = 7 * 60,
        daysMask: Int = 127,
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
        daysMask = daysMask,
    )

    @Test
    fun multipleActiveRangesAreCombinedAsOneLocationWindow() {
        val zone = zone("540-720,780-900")
        assertTrue(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 9, 0).atZone(utc)))
        assertTrue(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 11, 59).atZone(utc)))
        assertFalse(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 12, 0).atZone(utc)))
        assertTrue(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 13, 0).atZone(utc)))
        assertFalse(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 15, 0).atZone(utc)))
    }

    @Test
    fun overnightRangeIncludesLateNightAndEarlyMorningButExcludesEnd() {
        val zone = zone("1320-420")
        assertTrue(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 22, 0).atZone(utc)))
        assertTrue(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 23, 59).atZone(utc)))
        assertTrue(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 6, 59).atZone(utc)))
        assertFalse(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 7, 0).atZone(utc)))
        assertFalse(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 21, 59).atZone(utc)))
    }

    @Test
    fun nextBoundaryUsesTheNextOvernightEnd() {
        val zone = zone("1320-420,600-660")
        val now = Instant.parse("2024-01-01T23:00:00Z")
        assertEquals(
            Instant.parse("2024-01-02T00:00:00Z"),
            zone.nextActiveHoursBoundary(now, utc),
        )
    }

    @Test
    fun legacySingleRangeIsUsedWhenNoEncodedRangesExist() {
        val zone = zone("", activeStartMinute = 22 * 60, activeEndMinute = 7 * 60)
        assertTrue(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 23, 0).atZone(utc)))
        assertFalse(zone.isActiveAt(LocalDateTime.of(2024, 1, 1, 12, 0).atZone(utc)))
    }

    @Test
    fun alwaysActiveZoneBoundaryIsMidnightForDayChange() {
        assertEquals(
            Instant.parse("2024-01-02T00:00:00Z"),
            zone("1320-420", activeHoursEnabled = false).nextActiveHoursBoundary(
                Instant.parse("2024-01-01T12:00:00Z"), utc,
            ),
        )
        assertTrue(zone("1320-420", activeHoursEnabled = false).isActiveAt(LocalDateTime.of(2024, 1, 1, 12, 0).atZone(utc)))
    }

    @Test
    fun midnightToMidnightZoneRangeMeansAllSelectedDay() {
        val monday = zone("0-0", daysMask = 1)
        assertEquals(listOf(0 to 0), monday.parsedActiveRanges())
        assertTrue(monday.isActiveAt(LocalDateTime.of(2024, 1, 1, 0, 0).atZone(utc)))
        assertTrue(monday.isActiveAt(LocalDateTime.of(2024, 1, 1, 23, 59).atZone(utc)))
        assertFalse(monday.isActiveAt(LocalDateTime.of(2024, 1, 2, 0, 0).atZone(utc)))
    }

    @Test
    fun zoneDaysApplyLikeWeeklySchedules() {
        // Monday only (bit 0), overnight 22:00-07:00.
        val monday = zone("1320-420", daysMask = 1)
        assertTrue(monday.isActiveAt(LocalDateTime.of(2024, 1, 1, 23, 0).atZone(utc)))
        // Overnight belongs to start day: Tuesday 02:00 still Monday's window.
        assertTrue(monday.isActiveAt(LocalDateTime.of(2024, 1, 2, 2, 0).atZone(utc)))
        assertFalse(monday.isActiveAt(LocalDateTime.of(2024, 1, 2, 23, 0).atZone(utc)))
        // No active hours: day alone decides.
        val mondayAllDay = zone("", activeHoursEnabled = false, daysMask = 1)
        assertTrue(mondayAllDay.isActiveAt(LocalDateTime.of(2024, 1, 1, 12, 0).atZone(utc)))
        assertFalse(mondayAllDay.isActiveAt(LocalDateTime.of(2024, 1, 3, 12, 0).atZone(utc)))
    }

    @Test
    fun legacyRadiusBelow500IsRaisedToTheFloor() {
        // Fixture radius is 300 m: effective radius is the 500 m floor.
        assertEquals(500f, zone("540-720").effectiveRadiusMeters)
        assertEquals(
            750f,
            zone("540-720").copy(radiusMeters = 750f).effectiveRadiusMeters,
        )
    }

    @Test
    fun conditionMetOnlyWhenProvenInsideAndInsideActiveHours() {
        val mondayMorning = LocalDateTime.of(2024, 1, 1, 10, 0).atZone(utc)
        val mondayNight = LocalDateTime.of(2024, 1, 1, 23, 0).atZone(utc)
        val place = zone("540-720")
        // Proven inside + active hours: governs.
        assertTrue(place.isConditionMetAt(setOf("zone"), mondayMorning))
        // Not proven inside: silent, even in active hours.
        assertFalse(place.isConditionMetAt(emptySet(), mondayMorning))
        // Proven inside but outside active hours: silent.
        assertFalse(place.isConditionMetAt(setOf("zone"), mondayNight))
        // Disabled place never governs.
        assertFalse(
            place.copy(enabled = false).isConditionMetAt(setOf("zone"), mondayMorning),
        )
    }
}
