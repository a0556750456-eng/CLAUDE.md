package com.manul.lock

import com.kosherjava.zmanim.hebrewcalendar.HebrewDateFormatter
import com.kosherjava.zmanim.hebrewcalendar.JewishCalendar
import java.net.URI
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal fun isWithinLockedWebDomain(baseUrl: String, targetUrl: String): Boolean = runCatching {
    val base = URI(baseUrl)
    val target = URI(targetUrl)
    val baseHost = base.host?.lowercase(Locale.ROOT) ?: return@runCatching false
    val targetHost = target.host?.lowercase(Locale.ROOT) ?: return@runCatching false
    base.scheme.equals("https", ignoreCase = true) &&
        target.scheme.equals("https", ignoreCase = true) &&
        base.rawUserInfo == null &&
        target.rawUserInfo == null &&
        (targetHost == baseHost || targetHost.endsWith(".$baseHost"))
}.getOrDefault(false)

internal fun weeklyTorahPortion(
    date: LocalDate,
    inIsrael: Boolean,
    useHebrewNames: Boolean,
): String? {
    val shabbat = date.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
    val jewishCalendar = JewishCalendar().apply {
        setGregorianDate(shabbat.year, shabbat.monthValue - 1, shabbat.dayOfMonth)
        setInIsrael(inIsrael)
    }
    val formatter = HebrewDateFormatter().apply {
        setHebrewFormat(useHebrewNames)
    }
    return formatter.formatParsha(jewishCalendar)?.takeIf { it.isNotBlank() }
}
