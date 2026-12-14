package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId

class ShabbatHolidayRulesTest {
    private val jerusalem = israeliHolidayCities.first()

    @Test
    fun hebrewWindowKeepsDatesAndTimesInLeftToRightOrder() {
        val window = HolidayWindow(
            LocalDate.of(2026, 12, 19), LocalDate.of(2026, 12, 19),
            Instant.parse("2026-12-18T14:18:00Z"),
            Instant.parse("2026-12-19T15:20:00Z"),
        )
        assertEquals(
            "כניסה: יום ו׳ \u206618/12 • 16:18\u2069  |  יציאה: מוצ״ש \u206619/12 • 17:20\u2069",
            formatHolidayWindow(window, ZoneId.of("Asia/Jerusalem"), true),
        )
    }

    @Test
    fun shabbatUsesFridaySunsetAndSelectedOffsets() {
        val saturday = LocalDate.of(2024, 1, 6)
        val standard = shabbatHolidayWindows(saturday, saturday, jerusalem, 20, HavdalahOption.MINUTES_42).single()
        val stricter = shabbatHolidayWindows(saturday, saturday, jerusalem, 40, HavdalahOption.MINUTES_72).single()
        assertEquals(saturday, standard.firstDay)
        assertEquals(saturday, standard.lastDay)
        assertEquals(Duration.ofMinutes(20), Duration.between(stricter.start, standard.start))
        assertEquals(Duration.ofMinutes(30), Duration.between(standard.end, stricter.end))
        assertEquals(saturday.minusDays(1), standard.start.atZone(jerusalem.zone).toLocalDate())
        assertEquals(saturday, standard.end.atZone(jerusalem.zone).toLocalDate())
        assertTrue(shabbatHolidayWindows(saturday, saturday, jerusalem, 30, HavdalahOption.DEGREES_8_5).single().end > standard.start)
    }

    @Test
    fun combinesConsecutiveDaysAndRespectsIsraelCalendar() {
        val firstDayPesach = LocalDate.of(2024, 4, 23)
        val inIsrael = shabbatHolidayWindows(firstDayPesach, firstDayPesach, jerusalem, 20, HavdalahOption.MINUTES_50, true).single()
        val diaspora = shabbatHolidayWindows(firstDayPesach, firstDayPesach, jerusalem, 20, HavdalahOption.MINUTES_50, false).single()
        assertEquals(firstDayPesach, inIsrael.lastDay)
        assertEquals(firstDayPesach.plusDays(1), diaspora.lastDay)
        assertEquals(inIsrael.start, diaspora.start)
        assertTrue(diaspora.end > inIsrael.end)
    }

    @Test
    fun combinesShabbatAndFollowingHolidayWithoutAnIntermediateRelease() {
        val shabbat = LocalDate.of(2023, 9, 16)
        val result = shabbatHolidayWindows(shabbat, shabbat, jerusalem, 30, HavdalahOption.MINUTES_42).single()
        assertEquals(shabbat, result.firstDay)
        assertEquals(shabbat.plusDays(1), result.lastDay)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidCoordinates() {
        HolidayLocation("invalid", Double.NaN, 0.0, jerusalem.zone)
    }
}
