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
        // Waiting governs nothing, even on a selected day.
        assertEquals(emptySet<String>(), before.governedPackages)
        assertEquals(Instant.parse("2024-01-01T14:00:00Z"), before.nextBoundary)

        val atStart = resolveWeeklySchedules(
            listOf(rule),
            Instant.parse("2024-01-01T14:00:00Z"),
            zone,
        )
        assertEquals(setOf("selected.app"), atStart.blockedPackages)
        assertEquals(setOf("selected.app"), atStart.governedPackages)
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
    fun disabledRulesDoNothingAndOpenPermitIsSilentOutsideAllRanges() {
        val rule = WeeklyScheduleRule(
            id = 1,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "10:00"), range("12:00", "13:00")),
            packages = setOf("app"),
            appPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
        )
        // Between the windows on a selected day the permit is silent:
        // no block, no open, no governing -- waiting only.
        val now = Instant.parse("2024-01-01T11:00:00Z")
        val outside = resolveWeeklySchedules(listOf(rule), now, zone)
        assertEquals(emptySet<String>(), outside.blockedPackages)
        assertEquals(emptySet<String>(), outside.openPackages)
        assertEquals(emptySet<String>(), outside.governedPackages)
        assertEquals(Instant.parse("2024-01-01T12:00:00Z"), outside.nextBoundary)
        assertEquals(false, rule.isBlockingNow(activeWindow = false, daySelected = true))
        assertEquals(false, rule.isBlockingNow(activeWindow = true, daySelected = true))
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
        // Schedule hides both apps; a met zone permit governs only
        // "shared.app". Location stronger: shared.app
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
        // Zone disables both apps; a met schedule permit governs only
        // "shared.app". Time stronger:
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
    fun openPermitDoesNotOverrideStrongerBlockingSide() {
        // Clock permit met, location stronger and a met blocking zone
        // governs the shared app: the zone alone decides, the clock
        // permit must not reopen it. An app no met zone governs still
        // opens immediately in its window.
        assertEquals(
            setOf("time.only"),
            resolveOpenPermitPackages(
                priority = TimeLocationPriority.LOCATION_STRONGER,
                scheduleOpenPackages = setOf("shared.app", "time.only"),
                zoneOpenPackages = emptySet(),
                scheduleGovernedPackages = setOf("shared.app", "time.only"),
                zoneGovernedPackages = setOf("shared.app"),
            ),
        )
        // Zone permit met and location stronger: it opens even while
        // a met schedule governs the same app.
        assertEquals(
            setOf("shared.app"),
            resolveOpenPermitPackages(
                priority = TimeLocationPriority.LOCATION_STRONGER,
                scheduleOpenPackages = emptySet(),
                zoneOpenPackages = setOf("shared.app"),
                scheduleGovernedPackages = setOf("shared.app"),
                zoneGovernedPackages = setOf("shared.app"),
            ),
        )
        // Time stronger and a met schedule governs the app: the zone
        // permit does not override the clock; the clock permit does.
        assertEquals(
            emptySet<String>(),
            resolveOpenPermitPackages(
                priority = TimeLocationPriority.TIME_STRONGER,
                scheduleOpenPackages = emptySet(),
                zoneOpenPackages = setOf("shared.app"),
                scheduleGovernedPackages = setOf("shared.app"),
                zoneGovernedPackages = setOf("shared.app"),
            ),
        )
        assertEquals(
            setOf("shared.app"),
            resolveOpenPermitPackages(
                priority = TimeLocationPriority.TIME_STRONGER,
                scheduleOpenPackages = setOf("shared.app"),
                zoneOpenPackages = emptySet(),
                scheduleGovernedPackages = setOf("shared.app"),
                zoneGovernedPackages = setOf("shared.app"),
            ),
        )
        // Other side waiting (governs nothing): either permit opens.
        assertEquals(
            setOf("app"),
            resolveOpenPermitPackages(
                priority = TimeLocationPriority.TIME_STRONGER,
                scheduleOpenPackages = emptySet(),
                zoneOpenPackages = setOf("app"),
                scheduleGovernedPackages = emptySet(),
                zoneGovernedPackages = setOf("app"),
            ),
        )
    }

    @Test
    fun zonePermitIsSilentOutsideAndGovernsOnlyWhenConditionMet() {
        val outside = resolveZoneGroups(
            listOf(
                ZoneGroupInput(
                    setOf("permit.app"),
                    ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
                    conditionMet = false,
                ),
                ZoneGroupInput(
                    setOf("block.app"),
                    ScheduledAppPolicy.BLOCK_DURING_RANGE,
                    conditionMet = false,
                ),
            ),
        )
        assertEquals(emptySet<String>(), outside.governedPackages)
        assertEquals(emptySet<String>(), outside.blockingPackages)
        assertEquals(emptySet<String>(), outside.openPackages)

        val inside = resolveZoneGroups(
            listOf(
                ZoneGroupInput(
                    setOf("permit.app"),
                    ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
                    conditionMet = true,
                ),
                ZoneGroupInput(
                    setOf("block.app"),
                    ScheduledAppPolicy.BLOCK_DURING_RANGE,
                    conditionMet = true,
                ),
            ),
        )
        assertEquals(setOf("permit.app", "block.app"), inside.governedPackages)
        assertEquals(setOf("block.app"), inside.blockingPackages)
        assertEquals(setOf("permit.app"), inside.openPackages)
    }

    @Test
    fun zoneRadiusFloorIs500AndOnlyEnlargedAboveIt() {
        assertEquals(500f, ZoneRadiusPolicy.normalize(100f))
        assertEquals(500f, ZoneRadiusPolicy.normalize(499f))
        assertEquals(500f, ZoneRadiusPolicy.normalize(500f))
        assertEquals(750f, ZoneRadiusPolicy.normalize(750f))
        assertEquals(500f, ZoneRadiusPolicy.normalize(Float.NaN))
        assertEquals(100_000f, ZoneRadiusPolicy.normalize(1_000_000f))
    }

    @Test
    fun statusFollowsOwnConditionOnly() {
        // Inside its window a schedule is acting (blocking or open
        // now); outside it is waiting, whatever location does.
        assertEquals(true, isScheduleDecisionActiveNow(scheduleWindowActive = true))
        assertEquals(false, isScheduleDecisionActiveNow(scheduleWindowActive = false))
        // Inside its zone a zone is acting; outside waiting, whatever
        // the clock does.
        assertEquals(true, isZoneDecisionActiveNow(zoneConditionMet = true))
        assertEquals(false, isZoneDecisionActiveNow(zoneConditionMet = false))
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
        // Monday outside the window is silent too -- permit only,
        // waiting, governing nothing; midnight is not a boundary.
        val mondayOutside = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T11:00:00Z"), zone)
        assertEquals(emptySet<String>(), mondayOutside.blockedPackages)
        assertEquals(emptySet<String>(), mondayOutside.openPackages)
        assertEquals(emptySet<String>(), mondayOutside.governedPackages)
        assertEquals(Instant.parse("2024-01-08T09:00:00Z"), mondayOutside.nextBoundary)
        // Monday inside opens and governs.
        val mondayInside = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T09:30:00Z"), zone)
        assertEquals(emptySet<String>(), mondayInside.blockedPackages)
        assertEquals(setOf("app"), mondayInside.openPackages)
        assertEquals(setOf("app"), mondayInside.governedPackages)
    }
}
