package com.manul.lock

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal data class WeeklyTimeRange(val start: LocalTime, val end: LocalTime) {
    init {
        require(start != end) { "A schedule range must not have equal start and end times." }
        require(start.second == 0 && start.nano == 0 && end.second == 0 && end.nano == 0) {
            "Schedule times must use whole minutes."
        }
    }

    val durationMinutes: Long
        get() {
            val minutes = Duration.between(start, end).toMinutes()
            return if (minutes > 0) minutes else minutes + 24 * 60
        }
}

internal enum class ScheduledAppPolicy {
    BLOCK_DURING_RANGE,
    ALLOW_ONLY_DURING_RANGE,
}

internal enum class ScheduledQuickControl {
    MEDIA, BRIGHTNESS, VOLUME, WIFI, BLUETOOTH, FLASHLIGHT, LOCATION, MEMORY_CLEANER,
}

internal enum class ScheduledAppDisplayMode {
    INCLUDE, HIDE, SUSPEND,
}

internal enum class ScheduledHomeMode {
    NORMAL,
    CONSOLE,
    MULTI_KIOSK,
    SINGLE_KIOSK,
}

internal data class WeeklyScheduleRule(
    val id: Long,
    val enabled: Boolean = false,
    val days: Set<DayOfWeek>,
    val ranges: List<WeeklyTimeRange>,
    val packages: Set<String> = emptySet(),
    val appPolicy: ScheduledAppPolicy = ScheduledAppPolicy.BLOCK_DURING_RANGE,
    val homeMode: ScheduledHomeMode? = null,
    val presetId: Long? = null,
    val quickControls: Set<String> = emptySet(),
    val appDisplayModes: Map<String, ScheduledAppDisplayMode> = emptyMap(),
)

internal data class WeeklyScheduleDecision(
    val blockedPackages: Set<String>,
    val homeMode: ScheduledHomeMode?,
    val activePresetIds: Set<Long>,
    val activeScheduleIds: Set<Long>,
    val homeScheduleId: Long?,
    val homeRangeDurationMinutes: Long?,
    val nextBoundary: Instant?,
    val quickControls: Set<String> = emptySet(),
    val hiddenPackages: Set<String> = emptySet(),
    val suspendedPackages: Set<String> = emptySet(),
    val launcherPackages: Set<String> = emptySet(),
)

private data class ScheduleWindow(
    val rule: WeeklyScheduleRule,
    val range: WeeklyTimeRange,
    val start: Instant,
    val end: Instant,
)

private fun WeeklyScheduleRule.windowsOn(date: LocalDate, zone: ZoneId): List<ScheduleWindow> {
    if (date.dayOfWeek !in days) return emptyList()
    return ranges.mapNotNull { range ->
        val start = date.atTime(range.start).atZone(zone).toInstant()
        val endDate = if (range.end <= range.start) date.plusDays(1) else date
        val end = endDate.atTime(range.end).atZone(zone).toInstant()
        if (end > start) ScheduleWindow(this, range, start, end) else null
    }
}

internal fun resolveWeeklySchedules(
    rules: List<WeeklyScheduleRule>,
    now: Instant,
    zone: ZoneId,
): WeeklyScheduleDecision {
    val enabled = rules.filter { it.enabled }
    require(enabled.map { it.id }.distinct().size == enabled.size) { "Schedule IDs must be unique." }
    require(enabled.all { it.days.isNotEmpty() && it.ranges.isNotEmpty() }) {
        "Enabled schedules must have at least one day and one time range."
    }
    val today = now.atZone(zone).toLocalDate()
    val windows = enabled.flatMap { rule ->
        (-1L..7L).flatMap { day -> rule.windowsOn(today.plusDays(day), zone) }
    }
    val active = windows.filter { now >= it.start && now < it.end }
    val activeIds = active.mapTo(mutableSetOf()) { it.rule.id }
    val legacyBlocked = enabled.asSequence()
        .filter { rule ->
            (rule.homeMode == null || rule.homeMode == ScheduledHomeMode.NORMAL) && when (rule.appPolicy) {
                ScheduledAppPolicy.BLOCK_DURING_RANGE -> rule.id in activeIds
                ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE -> rule.id !in activeIds
            }
        }
        .flatMap { it.packages.asSequence() }
        .toSet()
    val activeDisplayModes = active.asSequence()
        .filter { it.rule.homeMode == null || it.rule.homeMode == ScheduledHomeMode.NORMAL }
        .sortedWith(compareBy<ScheduleWindow> { it.range.durationMinutes }.thenBy { it.rule.id })
        .flatMap { it.rule.appDisplayModes.entries.asSequence() }
        .toList()
        .associate { it.key to it.value }
    val blocked = if (activeDisplayModes.isEmpty()) legacyBlocked else
        activeDisplayModes.filterValues { it == ScheduledAppDisplayMode.SUSPEND }.keys
    val hiddenPackages = activeDisplayModes.filterValues { it == ScheduledAppDisplayMode.HIDE }.keys
    val homeWindow = active.asSequence()
        .filter { it.rule.homeMode != null || it.rule.presetId != null }
        .sortedWith(
            compareBy<ScheduleWindow> { it.range.durationMinutes }
                .thenByDescending { it.rule.homeMode?.ordinal ?: -1 }
                .thenBy { it.rule.id },
        )
        .firstOrNull()
    val nextBoundary = windows.asSequence()
        .flatMap { sequenceOf(it.start, it.end) }
        .filter { it > now }
        .minOrNull()
    return WeeklyScheduleDecision(
        blockedPackages = blocked,
        homeMode = homeWindow?.rule?.homeMode,
        activePresetIds = active.mapNotNullTo(mutableSetOf()) { it.rule.presetId },
        activeScheduleIds = active.mapTo(mutableSetOf()) { it.rule.id },
        homeScheduleId = homeWindow?.rule?.id,
        homeRangeDurationMinutes = homeWindow?.range?.durationMinutes,
        nextBoundary = nextBoundary,
        quickControls = homeWindow?.rule?.quickControls.orEmpty(),
        hiddenPackages = hiddenPackages,
        suspendedPackages = activeDisplayModes.filterValues { it == ScheduledAppDisplayMode.SUSPEND }.keys,
        launcherPackages = homeWindow?.rule?.packages.orEmpty(),
    )
}
