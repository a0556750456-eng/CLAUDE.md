package com.manul.lock

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal data class WeeklyTimeRange(val start: LocalTime, val end: LocalTime) {
    init {
        // 00:00-00:00 means the whole selected day. Any other equal
        // endpoints are ambiguous and must be changed by the user.
        require(start != end || start == LocalTime.MIDNIGHT) {
            "שעת ההתחלה והסיום זהות. שנו אחת מהן, או בחרו 00:00–00:00 כדי שזה יהיה כל היום."
        }
        require(start.second == 0 && start.nano == 0 && end.second == 0 && end.nano == 0) {
            "Schedule times must use whole minutes."
        }
    }

    val isAllDay: Boolean get() = start == LocalTime.MIDNIGHT && end == LocalTime.MIDNIGHT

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

/** How a scheduled restriction is applied. DISABLE uses package suspension, not uninstall. */
internal enum class ScheduledAppAction {
    HIDE,
    DISABLE,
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
    val appAction: ScheduledAppAction = ScheduledAppAction.HIDE,
    val homeMode: ScheduledHomeMode? = null,
    val presetId: Long? = null,
)

/**
 * Time-management picker visibility: a permanently disabled app is never
 * offered, while an app already managed by another schedule always stays
 * visible (even when that schedule currently suspends/hides it and Android
 * therefore reports no launch intent), so it can be added here too.
 */
internal fun isVisibleInTimeManagementPicker(
    packageName: String,
    permanentlyDisabledPackages: Set<String>,
    otherSchedulePackages: Set<String>,
    selectedPackages: Set<String>,
    hasLaunchIntent: Boolean,
): Boolean =
    packageName !in permanentlyDisabledPackages &&
        (hasLaunchIntent || packageName in otherSchedulePackages || packageName in selectedPackages)

/**
 * True when this rule is restricting its apps right now. Only
 * "closed during these hours" ever restricts, and only inside its
 * window. "Open during these hours" is a permit only: inside the
 * window it opens, outside it is silent -- it never closes, hides or
 * disables anything, on a selected day or any other day.
 */
internal fun WeeklyScheduleRule.isBlockingNow(
    activeWindow: Boolean,
    @Suppress("UNUSED_PARAMETER") daySelected: Boolean,
): Boolean =
    enabled && appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE && activeWindow

/**
 * Zone radius floor: at least half a kilometre, and only ever
 * enlarged above it. A stored/imported smaller (or unreadable) radius
 * is raised to the minimum instead of being honoured or failing.
 */
internal object ZoneRadiusPolicy {
    const val MIN_METERS = 500f
    const val MAX_METERS = 100_000f

    fun normalize(radiusMeters: Float): Float =
        if (radiusMeters.isFinite()) {
            radiusMeters.coerceIn(MIN_METERS, MAX_METERS)
        } else {
            MIN_METERS
        }
}

/** Which side wins when a package is governed by both time and location. */
internal enum class TimeLocationPriority {
    LOCATION_STRONGER,
    TIME_STRONGER,
}

internal data class TimeLocationPriorityDecision(
    val scheduleHiddenPackages: Set<String>,
    val scheduleSuspendedPackages: Set<String>,
    val zoneHiddenPackages: Set<String>,
    val zoneSuspendedPackages: Set<String>,
)

/**
 * The stronger side alone decides open/closed for a package governed by
 * both sides at once. A side governs only while its own condition is
 * actually met (inside its hours / inside its zone): a waiting
 * "open during these hours/zone" permit and a waiting
 * "closed during these hours/zone" block both govern nothing, so the
 * other side applies in full. When both conditions are met, the
 * weaker side's block is dropped and only the stronger side's
 * decision (permit or its hide/disable action) applies. Packages
 * governed by only one side are untouched, as are manual, quota,
 * preset and remote restrictions.
 */
internal fun resolveTimeLocationPriority(
    priority: TimeLocationPriority,
    scheduleHiddenPackages: Set<String>,
    scheduleSuspendedPackages: Set<String>,
    scheduleGovernedPackages: Set<String>,
    zoneHiddenPackages: Set<String>,
    zoneSuspendedPackages: Set<String>,
    zoneGovernedPackages: Set<String>,
): TimeLocationPriorityDecision {
    val overlap = scheduleGovernedPackages intersect zoneGovernedPackages
    return when (priority) {
        TimeLocationPriority.LOCATION_STRONGER -> TimeLocationPriorityDecision(
            scheduleHiddenPackages = scheduleHiddenPackages - overlap,
            scheduleSuspendedPackages = scheduleSuspendedPackages - overlap,
            zoneHiddenPackages = zoneHiddenPackages,
            zoneSuspendedPackages = zoneSuspendedPackages,
        )
        TimeLocationPriority.TIME_STRONGER -> TimeLocationPriorityDecision(
            scheduleHiddenPackages = scheduleHiddenPackages,
            scheduleSuspendedPackages = scheduleSuspendedPackages,
            zoneHiddenPackages = zoneHiddenPackages - overlap,
            zoneSuspendedPackages = zoneSuspendedPackages - overlap,
        )
    }
}

/**
 * The open permits that may actually open apps right now: "open
 * during these hours" inside its window and "open in this zone"
 * inside the zone. A permit is silent outside its condition, so
 * these sets are already empty then. When both sides' conditions are
 * met for the same app, the stronger side alone decides: a stronger
 * blocking zone is not undone by the clock permit, and a stronger
 * blocking schedule is not undone by the zone permit. A permit from
 * the stronger side, or from either side while the other side's
 * condition is not met, opens immediately.
 */
internal fun resolveOpenPermitPackages(
    priority: TimeLocationPriority,
    scheduleOpenPackages: Set<String>,
    zoneOpenPackages: Set<String>,
    scheduleGovernedPackages: Set<String>,
    zoneGovernedPackages: Set<String>,
): Set<String> = when (priority) {
    TimeLocationPriority.LOCATION_STRONGER ->
        (scheduleOpenPackages - zoneGovernedPackages) + zoneOpenPackages
    TimeLocationPriority.TIME_STRONGER ->
        scheduleOpenPackages + (zoneOpenPackages - scheduleGovernedPackages)
}

/** One location-zone group as the automation sees it right now. */
internal data class ZoneGroupInput(
    val packages: Set<String>,
    val appPolicy: ScheduledAppPolicy,
    /** Inside a place of the group and inside its active days/hours. */
    val conditionMet: Boolean,
)

internal data class ZoneGroupDecision(
    /** Packages of groups whose condition is met right now. */
    val governedPackages: Set<String>,
    /** Packages a met "closed in this zone" group blocks. */
    val blockingPackages: Set<String>,
    /** Packages a met "open in this zone" group permits. */
    val openPackages: Set<String>,
)

/**
 * "Open in this zone" is a permit only: inside it opens and governs,
 * outside it is silent and governs nothing. "Closed in this zone"
 * blocks and governs only inside; outside it waits silently too.
 */
internal fun resolveZoneGroups(groups: List<ZoneGroupInput>): ZoneGroupDecision {
    val met = groups.filter { it.conditionMet }
    return ZoneGroupDecision(
        governedPackages = met.flatMapTo(mutableSetOf()) { it.packages },
        blockingPackages = met
            .filter { it.appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE }
            .flatMapTo(mutableSetOf()) { it.packages },
        openPackages = met
            .filter { it.appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE }
            .flatMapTo(mutableSetOf()) { it.packages },
    )
}

/**
 * Whether a schedule's own decision is acting right now, for its
 * status badge: inside its window it is acting (blocking, or open
 * now for a permit), outside it is waiting -- never "active now"
 * because of the location side, and never because a selected day
 * merely started.
 */
internal fun isScheduleDecisionActiveNow(scheduleWindowActive: Boolean): Boolean =
    scheduleWindowActive

/**
 * Whether a zone's own decision is acting right now, mirroring
 * [isScheduleDecisionActiveNow]: inside the zone (and its active
 * days/hours) it is acting (blocking, or open now for a permit),
 * outside it is waiting -- never "active now" because of the clock.
 */
internal fun isZoneDecisionActiveNow(zoneConditionMet: Boolean): Boolean =
    zoneConditionMet

/**
 * Apps inside a scheduled launcher, kept completely separate from the
 * schedule's restriction list. Launcher mode neither blocks nor opens
 * any app: with [autoHomeApps] the Home-screen apps move into the
 * launcher by themselves; otherwise only the separately chosen
 * [launcherApps] are inside. The restriction/open list never adds an
 * app here, and being marked here never changes a block -- blocks
 * apply exactly as in normal mode, so a currently hidden app stays
 * hidden (and therefore unshown) until its own block ends.
 */
internal fun resolveScheduledLauncherApps(
    autoHomeApps: Boolean,
    homeApps: Set<String>,
    launcherApps: Set<String>,
): Set<String> = if (autoHomeApps) homeApps else launcherApps

/**
 * The one app of a scheduled single-app kiosk: only the app chosen
 * for that schedule's single mode, never the restriction list and
 * never more than one app. Empty means no scheduled single app was
 * chosen, so the permanent single selection stays in charge.
 */
internal fun resolveScheduledSingleKioskApp(launcherApps: Set<String>): String? =
    launcherApps.firstOrNull { it.isNotBlank() }

internal data class WeeklyScheduleDecision(
    val blockedPackages: Set<String>,
    val hiddenPackages: Set<String>,
    val suspendedPackages: Set<String>,
    /** Packages of schedules whose window condition is met right now. */
    val governedPackages: Set<String>,
    /** Packages in their automatic open window right now. */
    val openPackages: Set<String>,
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
    // Only "closed during these hours" blocks, only inside its
    // window. "Open during these hours" never blocks: outside the
    // window it is silent and the app stays exactly as other rules
    // (or no rule) leave it.
    val blockingRules = enabled.filter { rule ->
        rule.appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE &&
            rule.id in activeIds
    }
    // Permit mode: inside an "open during these hours" window the
    // app is open by itself. Hide/disable from another schedule does
    // not close it during that window.
    val openPackages = enabled.asSequence()
        .filter {
            it.appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE &&
                it.id in activeIds
        }
        .flatMap { it.packages.asSequence() }
        .toSet()
    val suspended = blockingRules.asSequence()
        .filter { it.appAction == ScheduledAppAction.DISABLE }
        .flatMap { it.packages.asSequence() }
        .toSet() - openPackages
    // Overlapping schedules union their actions: an app can be both
    // hidden by one schedule and suspended by another, and each action
    // is released only when its own schedule stops blocking.
    val hidden = blockingRules.asSequence()
        .filter { it.appAction == ScheduledAppAction.HIDE }
        .flatMap { it.packages.asSequence() }
        .toSet() - openPackages
    val blocked = hidden + suspended
    val homeWindow = active.asSequence()
        .filter { it.rule.homeMode != null || it.rule.presetId != null }
        .sortedWith(
            compareBy<ScheduleWindow> { it.range.durationMinutes }
                .thenByDescending { it.rule.homeMode?.ordinal ?: -1 }
                .thenBy { it.rule.id },
        )
        .firstOrNull()
    // A permit is silent outside its window, so midnight of a
    // selected day is not a boundary; only real window edges are.
    val nextBoundary = windows.asSequence()
        .flatMap { sequenceOf(it.start, it.end) }
        .filter { it > now }
        .minOrNull()
    return WeeklyScheduleDecision(
        blockedPackages = blocked,
        hiddenPackages = hidden,
        suspendedPackages = suspended,
        // Governs only while its condition is met: inside a window
        // (which already implies a selected start day, including an
        // overnight window still running). Waiting governs nothing.
        governedPackages = enabled
            .filter { it.id in activeIds }
            .flatMapTo(mutableSetOf()) { it.packages },
        openPackages = openPackages,
        homeMode = homeWindow?.rule?.homeMode,
        activePresetIds = active.mapNotNullTo(mutableSetOf()) { it.rule.presetId },
        activeScheduleIds = active.mapTo(mutableSetOf()) { it.rule.id },
        homeScheduleId = homeWindow?.rule?.id,
        homeRangeDurationMinutes = homeWindow?.range?.durationMinutes,
        nextBoundary = nextBoundary,
    )
}
