package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

class WeeklyScheduleRulesTest {
    private val zone = ZoneId.of("UTC")
    private val monday = setOf(DayOfWeek.MONDAY)

    private fun range(start: String, end: String) =
        WeeklyTimeRange(LocalTime.parse(start), LocalTime.parse(end))

    @Test
    fun overnightRangeUsesStartDayAndEndsExclusively() {
        val rule = WeeklyScheduleRule(
            id = 1,
            enabled = true,
            days = monday,
            ranges = listOf(range("22:00", "06:00")),
            packages = setOf("app"),
        )
        val active = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-02T05:59:00Z"), zone)
        assertEquals(setOf("app"), active.blockedPackages)
        assertEquals(Instant.parse("2024-01-02T06:00:00Z"), active.nextBoundary)
        val ended = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-02T06:00:00Z"), zone)
        assertEquals(emptySet<String>(), ended.blockedPackages)
        assertEquals(Instant.parse("2024-01-08T22:00:00Z"), ended.nextBoundary)
    }

    @Test
    fun blockDuringRangeIsNeverActiveAllDayAndReleasesAtTheExactEnd() {
        val rule = WeeklyScheduleRule(
            id = 41,
            enabled = true,
            days = monday,
            ranges = listOf(range("14:00", "16:00")),
            packages = setOf("selected.app"),
            appPolicy = ScheduledAppPolicy.BLOCK_DURING_RANGE,
        )

        val before = resolveWeeklySchedules(
            listOf(rule),
            Instant.parse("2024-01-01T13:59:00Z"),
            zone,
        )
        assertEquals(emptySet<String>(), before.blockedPackages)
        assertEquals(Instant.parse("2024-01-01T14:00:00Z"), before.nextBoundary)

        val atStart = resolveWeeklySchedules(
            listOf(rule),
            Instant.parse("2024-01-01T14:00:00Z"),
            zone,
        )
        assertEquals(setOf("selected.app"), atStart.blockedPackages)
        assertEquals(Instant.parse("2024-01-01T16:00:00Z"), atStart.nextBoundary)

        val atEnd = resolveWeeklySchedules(
            listOf(rule),
            Instant.parse("2024-01-01T16:00:00Z"),
            zone,
        )
        assertEquals(emptySet<String>(), atEnd.blockedPackages)
        assertEquals(Instant.parse("2024-01-08T14:00:00Z"), atEnd.nextBoundary)
    }

    @Test
    fun automaticOpenWinsOverBlockingAndShortestHomeRangeWins() {
        val general = WeeklyScheduleRule(
            id = 1,
            enabled = true,
            days = monday,
            ranges = listOf(range("08:00", "18:00")),
            packages = setOf("app"),
            appPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
            homeMode = ScheduledHomeMode.CONSOLE,
            presetId = 7,
        )
        val specific = WeeklyScheduleRule(
            id = 2,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "10:00")),
            packages = setOf("app"),
            homeMode = ScheduledHomeMode.SINGLE_KIOSK,
            presetId = 8,
        )
        val decision = resolveWeeklySchedules(
            listOf(general, specific),
            Instant.parse("2024-01-01T09:30:00Z"),
            zone,
        )
        // Automatic open mode: inside the open window the app is open
        // by itself, even though another schedule blocks it then.
        assertEquals(emptySet<String>(), decision.blockedPackages)
        assertEquals(setOf("app"), decision.openPackages)
        assertEquals(ScheduledHomeMode.SINGLE_KIOSK, decision.homeMode)
        assertEquals(setOf(7L, 8L), decision.activePresetIds)
        assertEquals(2L, decision.homeScheduleId)
        assertEquals(60L, decision.homeRangeDurationMinutes)
        assertEquals(Instant.parse("2024-01-01T10:00:00Z"), decision.nextBoundary)
    }

    @Test
    fun disabledRulesDoNothingAndAllowOnlyBlocksOutsideAllRanges() {
        val rule = WeeklyScheduleRule(
            id = 1,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "10:00"), range("12:00", "13:00")),
            packages = setOf("app"),
            appPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
        )
        val now = Instant.parse("2024-01-01T11:00:00Z")
        assertEquals(setOf("app"), resolveWeeklySchedules(listOf(rule), now, zone).blockedPackages)
        val disabled = resolveWeeklySchedules(listOf(rule.copy(enabled = false)), now, zone)
        assertEquals(emptySet<String>(), disabled.blockedPackages)
        assertNull(disabled.nextBoundary)
    }

    @Test
    fun enabledAllowOnlyIsOpenDuringEitherRange() {
        val rule = WeeklyScheduleRule(
            id = 1,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "10:00"), range("12:00", "13:00")),
            packages = setOf("app"),
            appPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
        )
        val decision = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T12:15:00Z"), zone)
        assertEquals(emptySet<String>(), decision.blockedPackages)
        assertEquals(Instant.parse("2024-01-01T13:00:00Z"), decision.nextBoundary)
    }

    @Test(expected = IllegalArgumentException::class)
    fun enabledAllowOnlyRequiresAValidSchedule() {
        resolveWeeklySchedules(
            listOf(
                WeeklyScheduleRule(
                    id = 1,
                    enabled = true,
                    days = emptySet(),
                    ranges = emptyList(),
                    packages = setOf("app"),
                    appPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
                ),
            ),
            Instant.parse("2024-01-01T09:00:00Z"),
            zone,
        )
    }

    @Test
    fun overlappingRangesDoNotReleaseARestrictionAtFirstEnd() {
        val rule = WeeklyScheduleRule(
            id = 1,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "12:00"), range("11:00", "13:00")),
            packages = setOf("app"),
        )
        val decision = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T12:00:00Z"), zone)
        assertEquals(setOf("app"), decision.blockedPackages)
        assertEquals(Instant.parse("2024-01-01T13:00:00Z"), decision.nextBoundary)
    }

    @Test
    fun boundariesFollowLocalTimeAcrossDaylightSavingChanges() {
        val localZone = ZoneId.of("America/New_York")
        val rule = WeeklyScheduleRule(
            id = 1,
            enabled = true,
            days = setOf(DayOfWeek.SUNDAY),
            ranges = listOf(range("01:00", "04:00")),
            packages = setOf("app"),
        )
        val decision = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-03-10T07:15:00Z"), localZone)
        assertEquals(setOf("app"), decision.blockedPackages)
        assertEquals(Instant.parse("2024-03-10T08:00:00Z"), decision.nextBoundary)
    }

    @Test
    fun disableActionUsesSuspensionOnlyInsideTheSelectedWindow() {
        val rule = WeeklyScheduleRule(
            id = 52,
            enabled = true,
            days = monday,
            ranges = listOf(range("14:00", "16:00")),
            packages = setOf("selected.app"),
            appAction = ScheduledAppAction.DISABLE,
        )
        val atStart = resolveWeeklySchedules(
            listOf(rule),
            Instant.parse("2024-01-01T14:00:00Z"),
            zone,
        )
        assertEquals(setOf("selected.app"), atStart.suspendedPackages)
        assertEquals(emptySet<String>(), atStart.hiddenPackages)

        val atEnd = resolveWeeklySchedules(
            listOf(rule),
            Instant.parse("2024-01-01T16:00:00Z"),
            zone,
        )
        assertEquals(emptySet<String>(), atEnd.suspendedPackages)
        assertEquals(emptySet<String>(), atEnd.hiddenPackages)
    }

    @Test
    fun hideActionUsesHiddenPackagesAndDoesNotSuspend() {
        val rule = WeeklyScheduleRule(
            id = 53,
            enabled = true,
            days = monday,
            ranges = listOf(range("14:00", "16:00")),
            packages = setOf("selected.app"),
            appAction = ScheduledAppAction.HIDE,
        )
        val active = resolveWeeklySchedules(
            listOf(rule),
            Instant.parse("2024-01-01T15:00:00Z"),
            zone,
        )
        assertEquals(setOf("selected.app"), active.hiddenPackages)
        assertEquals(emptySet<String>(), active.suspendedPackages)
    }

    @Test
    fun overlappingDisableAndHideBothApplyToTheSamePackage() {
        val hide = WeeklyScheduleRule(
            id = 54,
            enabled = true,
            days = monday,
            ranges = listOf(range("14:00", "16:00")),
            packages = setOf("selected.app"),
            appAction = ScheduledAppAction.HIDE,
        )
        val disable = hide.copy(id = 55, ranges = listOf(range("14:00", "15:30")), appAction = ScheduledAppAction.DISABLE)
        val active = resolveWeeklySchedules(
            listOf(hide, disable),
            Instant.parse("2024-01-01T15:00:00Z"),
            zone,
        )
        assertEquals(setOf("selected.app"), active.suspendedPackages)
        assertEquals(setOf("selected.app"), active.hiddenPackages)
        assertEquals(setOf("selected.app"), active.blockedPackages)
        // When the disabling schedule ends, the hiding one still holds.
        val later = resolveWeeklySchedules(listOf(hide, disable), Instant.parse("2024-01-01T15:45:00Z"), zone)
        assertEquals(emptySet<String>(), later.suspendedPackages)
        assertEquals(setOf("selected.app"), later.hiddenPackages)
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateEnabledIdsAreRejected() {
        val rule = WeeklyScheduleRule(
            id = 1,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "10:00")),
        )
        resolveWeeklySchedules(listOf(rule, rule), Instant.parse("2024-01-01T09:30:00Z"), zone)
    }

    @Test
    fun midnightToMidnightMeansAllSelectedDay() {
        val rule = WeeklyScheduleRule(
            id = 60,
            enabled = true,
            days = monday,
            ranges = listOf(range("00:00", "00:00")),
            packages = setOf("app"),
        )
        assertEquals(true, rule.ranges.single().isAllDay)
        assertEquals(24L * 60, rule.ranges.single().durationMinutes)
        val noon = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T12:00:00Z"), zone)
        assertEquals(setOf("app"), noon.blockedPackages)
        assertEquals(Instant.parse("2024-01-02T00:00:00Z"), noon.nextBoundary)
        val tuesday = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-02T00:00:00Z"), zone)
        assertEquals(emptySet<String>(), tuesday.blockedPackages)
    }

    @Test
    fun rejectsAmbiguousEqualEndpointsWithHebrewMessage() {
        val error = runCatching { range("09:00", "09:00") }.exceptionOrNull()
        assertEquals(true, error is IllegalArgumentException)
        assertEquals(true, error?.message?.contains("00:00–00:00") == true)
        assertEquals(true, error?.message?.contains("כל היום") == true)
    }

    @Test
    fun locationStrongerReleasesScheduleBlockForSharedPackageOnly() {
        // Schedule hides both apps; the zone governs only "shared.app"
        // and currently leaves it open. Location stronger: shared.app
        // opens, schedule-only app stays hidden.
        val decision = resolveTimeLocationPriority(
            priority = TimeLocationPriority.LOCATION_STRONGER,
            scheduleHiddenPackages = setOf("shared.app", "time.only"),
            scheduleSuspendedPackages = setOf("shared.app"),
            scheduleGovernedPackages = setOf("shared.app", "time.only"),
            zoneHiddenPackages = emptySet(),
            zoneSuspendedPackages = emptySet(),
            zoneGovernedPackages = setOf("shared.app", "place.only"),
        )
        assertEquals(setOf("time.only"), decision.scheduleHiddenPackages)
        assertEquals(emptySet<String>(), decision.scheduleSuspendedPackages)
        assertEquals(emptySet<String>(), decision.zoneHiddenPackages)
    }

    @Test
    fun timeStrongerReleasesZoneBlockForSharedPackageOnly() {
        // Zone disables both apps; the schedule governs only
        // "shared.app" and currently leaves it open. Time stronger:
        // shared.app opens, zone-only app stays disabled.
        val decision = resolveTimeLocationPriority(
            priority = TimeLocationPriority.TIME_STRONGER,
            scheduleHiddenPackages = emptySet(),
            scheduleSuspendedPackages = emptySet(),
            scheduleGovernedPackages = setOf("shared.app"),
            zoneHiddenPackages = setOf("shared.app"),
            zoneSuspendedPackages = setOf("shared.app", "place.only"),
            zoneGovernedPackages = setOf("shared.app", "place.only"),
        )
        assertEquals(emptySet<String>(), decision.zoneHiddenPackages)
        assertEquals(setOf("place.only"), decision.zoneSuspendedPackages)
        assertEquals(emptySet<String>(), decision.scheduleHiddenPackages)
    }

    @Test
    fun strongerSideActionAloneAppliesWhenItBlocks() {
        // Both block the shared app, schedule by hiding and zone by
        // disabling. Location stronger: only disabling applies.
        val decision = resolveTimeLocationPriority(
            priority = TimeLocationPriority.LOCATION_STRONGER,
            scheduleHiddenPackages = setOf("shared.app"),
            scheduleSuspendedPackages = emptySet(),
            scheduleGovernedPackages = setOf("shared.app"),
            zoneHiddenPackages = emptySet(),
            zoneSuspendedPackages = setOf("shared.app"),
            zoneGovernedPackages = setOf("shared.app"),
        )
        assertEquals(emptySet<String>(), decision.scheduleHiddenPackages)
        assertEquals(setOf("shared.app"), decision.zoneSuspendedPackages)
    }

    @Test
    fun openWindowDoesNotOverrideStrongerLocation() {
        // Clock window is open now, but location is stronger and an
        // in-force zone governs the shared app: the zone alone decides
        // open or closed, so the clock override must not reopen it.
        // An app no zone governs still opens immediately in its window.
        assertEquals(
            setOf("time.only"),
            effectiveOpenWindowPackages(
                priority = TimeLocationPriority.LOCATION_STRONGER,
                openPackages = setOf("shared.app", "time.only"),
                zoneGovernedPackages = setOf("shared.app"),
            ),
        )
        // Time stronger: the open clock window opens now, zone or not.
        assertEquals(
            setOf("shared.app"),
            effectiveOpenWindowPackages(
                priority = TimeLocationPriority.TIME_STRONGER,
                openPackages = setOf("shared.app"),
                zoneGovernedPackages = setOf("shared.app"),
            ),
        )
    }

    @Test
    fun openOnlyDuringHoursInsideWindowIsActiveNowNotWaiting() {
        // "Open only during these hours" and the clock is inside the
        // window right now: open now, badge active, not waiting.
        assertEquals(
            true,
            isScheduleDecisionActiveNow(
                priority = TimeLocationPriority.LOCATION_STRONGER,
                packages = setOf("app"),
                scheduleWindowActive = true,
                scheduleBlockingNow = false,
                zoneGovernedPackages = emptySet(),
                zoneActivePackages = emptySet(),
            ),
        )
        // "Closed during these hours" outside the window still waits.
        assertEquals(
            false,
            isScheduleDecisionActiveNow(
                priority = TimeLocationPriority.LOCATION_STRONGER,
                packages = setOf("app"),
                scheduleWindowActive = false,
                scheduleBlockingNow = false,
                zoneGovernedPackages = emptySet(),
                zoneActivePackages = emptySet(),
            ),
        )
    }

    @Test
    fun strongerLocationDecisionIsWhatScheduleBadgeShows() {
        // Location stronger, zone governs the app and is acting for it
        // now (closing it, or opening it in an open-only stay): active
        // even though the clock window itself is not.
        assertEquals(
            true,
            isScheduleDecisionActiveNow(
                priority = TimeLocationPriority.LOCATION_STRONGER,
                packages = setOf("shared.app"),
                scheduleWindowActive = false,
                scheduleBlockingNow = true,
                zoneGovernedPackages = setOf("shared.app"),
                zoneActivePackages = setOf("shared.app"),
            ),
        )
        // Zone governs it but is not acting (open normally, outside a
        // closed-in-zone area): the clock must not show it disabled.
        assertEquals(
            false,
            isScheduleDecisionActiveNow(
                priority = TimeLocationPriority.LOCATION_STRONGER,
                packages = setOf("shared.app"),
                scheduleWindowActive = false,
                scheduleBlockingNow = true,
                zoneGovernedPackages = setOf("shared.app"),
                zoneActivePackages = emptySet(),
            ),
        )
        // Mixed list: the schedule-only app still acts by the clock.
        assertEquals(
            true,
            isScheduleDecisionActiveNow(
                priority = TimeLocationPriority.LOCATION_STRONGER,
                packages = setOf("shared.app", "time.only"),
                scheduleWindowActive = false,
                scheduleBlockingNow = true,
                zoneGovernedPackages = setOf("shared.app"),
                zoneActivePackages = emptySet(),
            ),
        )
    }

    @Test
    fun strongerTimeDecisionIsWhatZoneBadgeShows() {
        // Time stronger and the clock is acting for the shared app
        // (blocking, or open now in its window): zone badge active.
        assertEquals(
            true,
            isZoneDecisionActiveNow(
                priority = TimeLocationPriority.TIME_STRONGER,
                packages = setOf("shared.app"),
                zoneActivePackages = emptySet(),
                scheduleGovernedPackages = setOf("shared.app"),
                scheduleActivePackages = setOf("shared.app"),
            ),
        )
        // Clock governs it but is waiting: zone must not show disabled.
        assertEquals(
            false,
            isZoneDecisionActiveNow(
                priority = TimeLocationPriority.TIME_STRONGER,
                packages = setOf("shared.app"),
                zoneActivePackages = setOf("shared.app"),
                scheduleGovernedPackages = setOf("shared.app"),
                scheduleActivePackages = emptySet(),
            ),
        )
        // Location stronger: the zone's own acting state decides.
        assertEquals(
            true,
            isZoneDecisionActiveNow(
                priority = TimeLocationPriority.LOCATION_STRONGER,
                packages = setOf("shared.app"),
                zoneActivePackages = setOf("shared.app"),
                scheduleGovernedPackages = setOf("shared.app"),
                scheduleActivePackages = emptySet(),
            ),
        )
    }

    @Test
    fun scheduledLauncherAppsAreSeparateFromRestrictionList() {
        // Manual launcher list only: what is marked for the launcher
        // appears inside it, nothing else is added by a block/open rule.
        assertEquals(
            setOf("inside.app"),
            resolveScheduledLauncherApps(
                autoHomeApps = false,
                homeApps = setOf("home.app"),
                launcherApps = setOf("inside.app"),
            ),
        )
        // Auto: Home apps move in by themselves; the manual list and
        // any restriction/open list stay out of this decision.
        assertEquals(
            setOf("home.app"),
            resolveScheduledLauncherApps(
                autoHomeApps = true,
                homeApps = setOf("home.app"),
                launcherApps = setOf("manual.app"),
            ),
        )
    }

    @Test
    fun scheduledSingleKioskKeepsOnlyItsOneChosenApp() {
        assertEquals("one.app", resolveScheduledSingleKioskApp(setOf("one.app")))
        assertEquals(null, resolveScheduledSingleKioskApp(emptySet()))
        assertEquals(null, resolveScheduledSingleKioskApp(setOf("")))
    }

    @Test
    fun timePickerHidesPermanentButKeepsOtherScheduleApps() {
        // Permanently disabled: never offered, even if selected elsewhere.
        assertEquals(
            false,
            isVisibleInTimeManagementPicker(
                "perm.app", setOf("perm.app"), setOf("perm.app"), setOf("perm.app"), true,
            ),
        )
        // Managed by another schedule and currently suspended (no launch
        // intent): still visible so it can be added to this schedule.
        assertEquals(
            true,
            isVisibleInTimeManagementPicker(
                "sched.app", emptySet(), setOf("sched.app"), emptySet(), false,
            ),
        )
        // Ordinary app without a launcher icon stays out.
        assertEquals(
            false,
            isVisibleInTimeManagementPicker(
                "plain.app", emptySet(), emptySet(), emptySet(), false,
            ),
        )
    }

    @Test
    fun openOnlyDoesNothingOnUnselectedDay() {
        val rule = WeeklyScheduleRule(
            id = 61,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "10:00")),
            packages = setOf("app"),
            appPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
        )
        // Tuesday: not a selected day -- no block, no governing, not active.
        val tuesday = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-02T11:00:00Z"), zone)
        assertEquals(emptySet<String>(), tuesday.blockedPackages)
        assertEquals(emptySet<String>(), tuesday.governedPackages)
        assertEquals(false, rule.isBlockingNow(activeWindow = false, daySelected = false))
        // Monday outside the window still closes, Monday inside opens.
        val mondayOutside = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T11:00:00Z"), zone)
        assertEquals(setOf("app"), mondayOutside.blockedPackages)
        assertEquals(Instant.parse("2024-01-02T00:00:00Z"), mondayOutside.nextBoundary)
        val mondayInside = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T09:30:00Z"), zone)
        assertEquals(emptySet<String>(), mondayInside.blockedPackages)
        assertEquals(setOf("app"), mondayInside.openPackages)
    }
}
