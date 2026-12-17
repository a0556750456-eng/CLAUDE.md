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

internal enum class ScheduledHomeMode {
    NORMAL,
    CONSOLE,
    MULTI_KIOSK,
    SINGLE_KIOSK,
}

internal enum class ScheduledAppAction {
    NORMAL,
    HIDE,
    SUSPEND,
}

internal enum class ScheduledQuickControl {
    MEDIA,
    BRIGHTNESS,
    VOLUME,
    WIFI,
    BLUETOOTH,
    FLASHLIGHT,
    LOCATION,
    RAM,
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
    val priority: Int = 0,
    val updatedAtMillis: Long = 0,
    val appActions: Map<String, ScheduledAppAction> = emptyMap(),
    val quickControls: Set<String> = emptySet(),
)

internal data class WeeklyScheduleDecision(
    val blockedPackages: Set<String>,
    val hiddenPackages: Set<String>,
    val launcherPackages: Set<String>,
    val quickControls: Set<String>,
    val activeRuleId: Long?,
    val activePriority: Int?,
    val homeMode: ScheduledHomeMode?,
    val activePresetIds: Set<Long>,
    val activeScheduleIds: Set<Long>,
    val homeScheduleId: Long?,
    val homeRangeDurationMinutes: Long?,
    val nextBoundary: Instant?,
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
    val winner = active.maxWithOrNull(
        compareBy<ScheduleWindow> { it.rule.priority }
            .thenBy { it.rule.updatedAtMillis }
            .thenBy { it.rule.id },
    )
    val winningRule = winner?.rule
    val actions = winningRule?.let { rule ->
        rule.packages.associateWith { packageName ->
            rule.appActions[packageName] ?: when (rule.appPolicy) {
                ScheduledAppPolicy.BLOCK_DURING_RANGE -> ScheduledAppAction.SUSPEND
                ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE -> ScheduledAppAction.NORMAL
            }
        }
    }.orEmpty()
    val blocked = actions.filterValues { it == ScheduledAppAction.SUSPEND }.keys
    val hidden = actions.filterValues { it == ScheduledAppAction.HIDE }.keys
    val launcherPackages = if (winningRule?.homeMode in setOf(
            ScheduledHomeMode.CONSOLE,
            ScheduledHomeMode.MULTI_KIOSK,
            ScheduledHomeMode.SINGLE_KIOSK,
        )
    ) winningRule?.packages.orEmpty() else emptySet()
    val nextBoundary = windows.asSequence()
        .flatMap { sequenceOf(it.start, it.end) }
        .filter { it > now }
        .minOrNull()
    return WeeklyScheduleDecision(
        blockedPackages = blocked,
        hiddenPackages = hidden,
        launcherPackages = launcherPackages,
        quickControls = if (winningRule?.homeMode == ScheduledHomeMode.NORMAL) emptySet()
            else winningRule?.quickControls.orEmpty(),
        activeRuleId = winningRule?.id,
        activePriority = winningRule?.priority,
        homeMode = winningRule?.homeMode,
        activePresetIds = winningRule?.presetId?.let { setOf(it) }.orEmpty(),
        activeScheduleIds = winningRule?.id?.let { setOf(it) }.orEmpty(),
        homeScheduleId = winningRule?.id,
        homeRangeDurationMinutes = winner?.range?.durationMinutes,
        nextBoundary = nextBoundary,
    )
}
