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
    val activeIds = active.mapTo(mutableSetOf()) { it.rule.id }
    val windowWinner = active.maxWithOrNull(
        compareBy<ScheduleWindow> { it.rule.priority }
            .thenBy { it.rule.updatedAtMillis }
            .thenBy { it.rule.id },
    )
    // Keep the legacy ALLOW_ONLY behavior for schedules created by older app versions:
    // selected apps are suspended outside their configured windows.
    val inactiveAllowOnlyWinner = enabled.asSequence()
        .filter { it.appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE && it.id !in activeIds }
        .maxWithOrNull(
            compareBy<WeeklyScheduleRule> { it.priority }
                .thenBy { it.updatedAtMillis }
                .thenBy { it.id },
        )
    val windowRule = windowWinner?.rule
    val legacyOutsideRule = inactiveAllowOnlyWinner?.takeIf { legacy ->
        windowRule == null || compareBy<WeeklyScheduleRule> { it.priority }
            .thenBy { it.updatedAtMillis }
            .thenBy { it.id }
            .compare(legacy, windowRule) > 0
    }
    val appWinner = legacyOutsideRule ?: windowRule
    val actions = when {
        legacyOutsideRule != null -> legacyOutsideRule.packages.associateWith { ScheduledAppAction.SUSPEND }
        appWinner != null -> appWinner.packages.associateWith { packageName ->
            appWinner.appActions[packageName] ?: when (appWinner.appPolicy) {
                ScheduledAppPolicy.BLOCK_DURING_RANGE -> ScheduledAppAction.SUSPEND
                ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE -> ScheduledAppAction.NORMAL
            }
        }
        else -> emptyMap()
    }
    val blocked = actions.filterValues { it == ScheduledAppAction.SUSPEND }.keys
    val hidden = actions.filterValues { it == ScheduledAppAction.HIDE }.keys
    val launcherPackages = if (windowRule?.homeMode in setOf(
            ScheduledHomeMode.CONSOLE,
            ScheduledHomeMode.MULTI_KIOSK,
            ScheduledHomeMode.SINGLE_KIOSK,
        )
    ) windowRule?.packages.orEmpty() else emptySet()
    val nextBoundary = windows.asSequence()
        .flatMap { sequenceOf(it.start, it.end) }
        .filter { it > now }
        .minOrNull()
    return WeeklyScheduleDecision(
        blockedPackages = blocked,
        hiddenPackages = hidden,
        launcherPackages = launcherPackages,
        quickControls = if (windowRule?.homeMode == ScheduledHomeMode.NORMAL) emptySet()
            else windowRule?.quickControls.orEmpty(),
        activeRuleId = windowRule?.id,
        activePriority = windowRule?.priority,
        homeMode = windowRule?.homeMode,
        activePresetIds = windowRule?.presetId?.let { setOf(it) }.orEmpty(),
        activeScheduleIds = windowRule?.id?.let { setOf(it) }.orEmpty(),
        homeScheduleId = windowRule?.id,
        homeRangeDurationMinutes = windowWinner?.range?.durationMinutes,
        nextBoundary = nextBoundary,
    )
}
