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
    hiddenPackages: Set<String> = emptySet(),
): Boolean =
    packageName !in permanentlyDisabledPackages &&
        (hasLaunchIntent || packageName in otherSchedulePackages ||
            packageName in selectedPackages || packageName in hiddenPackages)

/**
 * True only when this rule is restricting its apps right now.
 * "Open in these hours" is an allow, never the reverse block:
 * outside its window (or on an unselected day) it is silent and
 * restricts nothing. [daySelected] is kept for call-site clarity;
 * [activeWindow] already implies the window's start day was selected.
 */
internal fun WeeklyScheduleRule.isBlockingNow(
    activeWindow: Boolean,
    daySelected: Boolean,
): Boolean =
    enabled && appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE && activeWindow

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
 * both an enabled schedule and a speaking location zone: if the stronger
 * side leaves it open, the weaker side must not block it, and if the
 * stronger side blocks it, only its action (hide/disable) applies.
 * Packages governed by only one side are untouched, as are manual,
 * quota, preset and remote restrictions.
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
 * The automatic "open in these hours" override that may
 * actually open apps right now. Inside its clock window it opens
 * immediately, but when location is stronger and a speaking zone
 * governs the same app, the zone alone decides open or closed: a
 * zone that leaves it open needs no schedule override, and a zone
 * that closes it must not be undone by the clock, whatever the hour.
 */
internal fun effectiveOpenWindowPackages(
    priority: TimeLocationPriority,
    openPackages: Set<String>,
    zoneGovernedPackages: Set<String>,
): Set<String> = when (priority) {
    TimeLocationPriority.LOCATION_STRONGER -> openPackages - zoneGovernedPackages
    TimeLocationPriority.TIME_STRONGER -> openPackages
}

/**
 * A rule speaks only while its condition holds now: inside its
 * window on the selected day it is active (open or closed as
 * chosen); outside it is silent and its badge is waiting, whatever
 * the other side (time/location) is doing.
 */
internal fun isScheduleDecisionActiveNow(
    priority: TimeLocationPriority,
    packages: Set<String>,
    scheduleWindowActive: Boolean,
    scheduleBlockingNow: Boolean,
    zoneGovernedPackages: Set<String>,
    zoneActivePackages: Set<String>,
): Boolean = scheduleWindowActive

/**
 * Mirror of [isScheduleDecisionActiveNow]: a zone speaks only
 * inside a verified zone in its active days/hours. Outside, or
 * with no verified GPS, it is silent and waiting.
 */
internal fun isZoneDecisionActiveNow(
    // This zone group itself is speaking: proven inside, in its
    // active days/hours, lease valid. Package overlap with another
    // active zone or schedule must never light this badge.
    zoneSpeaking: Boolean,
): Boolean = zoneSpeaking

/** A quota is running only when its own allowance is exhausted. */
internal fun isQuotaDecisionActiveNow(quotaExhausted: Boolean): Boolean = quotaExhausted


internal data class ZoneRuleDecision(
    val governedPackages: Set<String>,
    val hiddenPackages: Set<String>,
    val suspendedPackages: Set<String>,
    val openPackages: Set<String>,
)

/**
 * One location rule under the speak-only-when-true model: it speaks
 * only after a hard satellite-GPS entry ([insideVerified]) during
 * its active days/hours. Cellular data never enters a zone.
 * Closed-in-zone then blocks, open-in-zone then opens; outside, or
 * with place unknown, it is silent: no block, no governing, no
 * suppression of the time side.
 */
/** How presence in a zone is known right now. */
internal enum class ZonePresence {
    /** Hard GPS entry proved inside; lease may still be valid indoors. */
    GPS_INSIDE,
    /** Easy GPS exit proved outside; cellular data cannot revive it. */
    GPS_OUTSIDE,
    /** Drastic serving-cell change proved a far exit without GPS. */
    DRASTIC_EXIT,
    /** No proof either way: silent, waiting. Cellular never enters. */
    UNKNOWN,
}

/**
 * GPS entry is the only way in. A drastic cellular change is only a
 * way out after that entry; same-city or same-cell data never speaks.
 */
internal fun decideZonePresence(
    gpsInside: Boolean?,
    drasticExit: Boolean = false,
): ZonePresence = when {
    gpsInside == true -> ZonePresence.GPS_INSIDE
    gpsInside == false -> ZonePresence.GPS_OUTSIDE
    drasticExit -> ZonePresence.DRASTIC_EXIT
    else -> ZonePresence.UNKNOWN
}

internal fun resolveZoneRule(
    policy: ScheduledAppPolicy,
    action: ScheduledAppAction,
    insideVerified: Boolean,
    inActiveHours: Boolean,
    placeKnown: Boolean,
    packages: Set<String>,
    presence: ZonePresence = if (insideVerified) ZonePresence.GPS_INSIDE else ZonePresence.UNKNOWN,
): ZoneRuleDecision {
    val speaking = presence == ZonePresence.GPS_INSIDE
    if (!speaking || !inActiveHours || !placeKnown) {
        return ZoneRuleDecision(emptySet(), emptySet(), emptySet(), emptySet())
    }
    return when (policy) {
        ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE ->
            ZoneRuleDecision(packages, emptySet(), emptySet(), packages)
        ScheduledAppPolicy.BLOCK_DURING_RANGE -> when (action) {
            ScheduledAppAction.HIDE -> ZoneRuleDecision(packages, packages, emptySet(), emptySet())
            ScheduledAppAction.DISABLE -> ZoneRuleDecision(packages, emptySet(), packages, emptySet())
        }
    }
}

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
    /** Packages of schedules speaking now (inside their window). */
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
    // A rule speaks only inside its window: closed-in-hours blocks
    // there, open-in-hours opens there, and outside the window (or
    // on an unselected day) both are silent -- open never turns
    // into a block outside.
    val blockingRules = enabled.filter { rule ->
        rule.appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE && rule.id in activeIds
    }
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
    val nextBoundary = windows.asSequence()
        .flatMap { sequenceOf(it.start, it.end) }
        .filter { it > now }
        .minOrNull()
    return WeeklyScheduleDecision(
        blockedPackages = blocked,
        hiddenPackages = hidden,
        suspendedPackages = suspended,
        // Governs only while speaking: inside its window now
        // (an overnight window belongs to its start day). Outside,
        // it neither blocks nor suppresses the location side.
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
