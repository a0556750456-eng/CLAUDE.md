package com.manul.lock

import com.kosherjava.zmanim.ZmanimCalendar
import com.kosherjava.zmanim.hebrewcalendar.JewishCalendar
import com.kosherjava.zmanim.util.GeoLocation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.GregorianCalendar
import java.util.TimeZone

internal data class HolidayLocation(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val zone: ZoneId,
) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude.isFinite() && longitude in -180.0..180.0)
    }
}

internal val israeliHolidayCities = listOf(
    HolidayLocation("ירושלים", 31.7683, 35.2137, ZoneId.of("Asia/Jerusalem")),
    HolidayLocation("תל אביב", 32.0853, 34.7818, ZoneId.of("Asia/Jerusalem")),
    HolidayLocation("חיפה", 32.7940, 34.9896, ZoneId.of("Asia/Jerusalem")),
    HolidayLocation("באר שבע", 31.2530, 34.7915, ZoneId.of("Asia/Jerusalem")),
    HolidayLocation("אילת", 29.5577, 34.9519, ZoneId.of("Asia/Jerusalem")),
)

internal enum class HavdalahOption {
    MINUTES_42,
    MINUTES_50,
    MINUTES_72,
    DEGREES_8_5,
}

internal data class HolidayWindow(
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    val start: Instant,
    val end: Instant,
)

internal fun formatHolidayWindow(window: HolidayWindow, zone: ZoneId, hebrew: Boolean): String {
    val start = window.start.atZone(zone)
    val end = window.end.atZone(zone)
    val formatter = DateTimeFormatter.ofPattern("dd/MM • HH:mm", Locale.ROOT)
    fun day(day: DayOfWeek): String = when (day) {
        DayOfWeek.SUNDAY -> "א׳"
        DayOfWeek.MONDAY -> "ב׳"
        DayOfWeek.TUESDAY -> "ג׳"
        DayOfWeek.WEDNESDAY -> "ד׳"
        DayOfWeek.THURSDAY -> "ה׳"
        DayOfWeek.FRIDAY -> "ו׳"
        DayOfWeek.SATURDAY -> "ש׳"
    }
    val startDate = "\u2066${formatter.format(start)}\u2069"
    val endDate = "\u2066${formatter.format(end)}\u2069"
    return if (hebrew) {
        val endDay = if (end.dayOfWeek == DayOfWeek.SATURDAY) "מוצ״ש" else "יום ${day(end.dayOfWeek)}"
        "כניסה: יום ${day(start.dayOfWeek)} $startDate  |  יציאה: $endDay $endDate"
    } else {
        "Starts: ${start.dayOfWeek} $startDate  |  Ends: ${end.dayOfWeek} $endDate"
    }
}

internal fun shabbatHolidayWindows(
    from: LocalDate,
    through: LocalDate,
    location: HolidayLocation,
    candleMinutes: Int,
    havdalah: HavdalahOption,
    inIsrael: Boolean = true,
): List<HolidayWindow> {
    require(!through.isBefore(from)) { "End date must not precede start date." }
    require(candleMinutes in setOf(20, 30, 40)) { "Unsupported candle-lighting offset." }
    val timeZone = TimeZone.getTimeZone(location.zone)
    val geo = GeoLocation(location.name, location.latitude, location.longitude, timeZone)

    fun forbidden(date: LocalDate): Boolean =
        JewishCalendar(date).apply { setInIsrael(inIsrael) }.isAssurBemelacha

    fun astronomy(date: LocalDate): ZmanimCalendar =
        ZmanimCalendar(geo).apply {
            calendar = GregorianCalendar.from(date.atTime(12, 0).atZone(location.zone))
        }

    fun sunset(date: LocalDate): Instant =
        requireNotNull(astronomy(date).seaLevelSunset) { "Sunset is unavailable on $date at ${location.name}." }.toInstant()

    fun havdalah(date: LocalDate): Instant {
        val end = when (havdalah) {
            HavdalahOption.MINUTES_42 -> sunset(date).plusSeconds(42 * 60L)
            HavdalahOption.MINUTES_50 -> sunset(date).plusSeconds(50 * 60L)
            HavdalahOption.MINUTES_72 -> sunset(date).plusSeconds(72 * 60L)
            HavdalahOption.DEGREES_8_5 ->
                requireNotNull(astronomy(date).getSunsetOffsetByDegrees(98.5)) {
                    "Nightfall is unavailable on $date at ${location.name}."
                }.toInstant()
        }
        return end
    }

    val result = mutableListOf<HolidayWindow>()
    var date = from.minusDays(7)
    val limit = through.plusDays(7)
    while (!date.isAfter(limit)) {
        if (!forbidden(date)) {
            date = date.plusDays(1)
            continue
        }
        val first = date
        while (forbidden(date.plusDays(1))) date = date.plusDays(1)
        val last = date
        if (!last.isBefore(from) && !first.isAfter(through)) {
            val start = sunset(first.minusDays(1)).minusSeconds(candleMinutes * 60L)
            val end = havdalah(last)
            check(end > start) { "Invalid holiday window." }
            result += HolidayWindow(first, last, start, end)
        }
        date = date.plusDays(1)
    }
    return result
}
