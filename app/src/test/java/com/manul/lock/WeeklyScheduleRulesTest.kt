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
    fun disabledRulesDoNothingAndOpenInHoursIsSilentOutsideAllRanges() {
        val rule = WeeklyScheduleRule(
            id = 1,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "10:00"), range("12:00", "13:00")),
            packages = setOf("app"),
            appPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
        )
        val now = Instant.parse("2024-01-01T11:00:00Z")
        // Open in these hours, outside them: silent, blocks nothing.
        val outside = resolveWeeklySchedules(listOf(rule), now, zone)
        assertEquals(emptySet<String>(), outside.blockedPackages)
        assertEquals(emptySet<String>(), outside.governedPackages)
        assertEquals(emptySet<String>(), outside.openPackages)
        val disabled = resolveWeeklySchedules(listOf(rule.copy(enabled = false)), now, zone)
        assertEquals(emptySet<String>(), disabled.blockedPackages)
        assertNull(disabled.nextBoundary)
    }

    @Test
    fun enabledOpenInHoursIsOpenDuringEitherRange() {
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
    fun enabledOpenInHoursRequiresAValidSchedule() {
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
    fun openInHoursInsideWindowIsActiveNowNotWaiting() {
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
    fun silentRuleBadgeWaitsWhateverTheOtherSideDoes() {
        // Schedule outside its window: waiting, even if a speaking
        // zone is acting on the same app.
        assertEquals(false, isScheduleDecisionActiveNow(
            priority = TimeLocationPriority.LOCATION_STRONGER,
            packages = setOf("shared.app"),
            scheduleWindowActive = false,
            scheduleBlockingNow = false,
            zoneGovernedPackages = setOf("shared.app"),
            zoneActivePackages = setOf("shared.app"),
        ))
        // Zone outside / unverified: waiting, even if a speaking
        // schedule is acting on the same app, and even if another
        // zone blocks the same package.
        assertEquals(false, isZoneDecisionActiveNow(zoneSpeaking = false))
        // This zone itself speaking: active.
        assertEquals(true, isZoneDecisionActiveNow(zoneSpeaking = true))
        // Quota badge only when its own allowance is exhausted.
        assertEquals(false, isQuotaDecisionActiveNow(quotaExhausted = false))
        assertEquals(true, isQuotaDecisionActiveNow(quotaExhausted = true))
        // Hidden by another rule stays visible in the picker.
        assertEquals(true, isVisibleInTimeManagementPicker(
            packageName = "hidden.app",
            permanentlyDisabledPackages = emptySet(),
            otherSchedulePackages = emptySet(),
            selectedPackages = emptySet(),
            hasLaunchIntent = false,
            hiddenPackages = setOf("hidden.app"),
        ))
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
    fun openInHoursDoesNothingOutsideWindowOrUnselectedDay() {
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
        // Monday outside the window: silent too. Monday inside opens.
        val mondayOutside = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T11:00:00Z"), zone)
        assertEquals(emptySet<String>(), mondayOutside.blockedPackages)
        assertEquals(emptySet<String>(), mondayOutside.governedPackages)
        assertEquals(false, rule.isBlockingNow(activeWindow = false, daySelected = true))
        val mondayInside = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T09:30:00Z"), zone)
        assertEquals(emptySet<String>(), mondayInside.blockedPackages)
        assertEquals(setOf("app"), mondayInside.openPackages)
    }

    // ---- Speak-only-when-true model (time + location) ----

    private fun zoneDecision(
        policy: ScheduledAppPolicy,
        inside: Boolean,
        known: Boolean = true,
        activeHours: Boolean = true,
    ) = resolveZoneRule(policy, ScheduledAppAction.DISABLE, inside, activeHours, known, setOf("app"))

    @Test
    fun openInZoneOutsideOrUnknownIsSilent() {
        for (d in listOf(
            zoneDecision(ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE, inside = false),
            zoneDecision(ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE, inside = false, known = false),
            zoneDecision(ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE, inside = true, activeHours = false),
        )) {
            assertEquals(emptySet<String>(), d.governedPackages)
            assertEquals(emptySet<String>(), d.hiddenPackages + d.suspendedPackages)
            assertEquals(emptySet<String>(), d.openPackages)
        }
        val inside = zoneDecision(ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE, inside = true)
        assertEquals(setOf("app"), inside.openPackages)
        assertEquals(setOf("app"), inside.governedPackages)
        assertEquals(emptySet<String>(), inside.hiddenPackages + inside.suspendedPackages)
    }

    @Test
    fun closedInZoneUnknownOrOutsideDoesNotBlock() {
        assertEquals(emptySet<String>(), zoneDecision(ScheduledAppPolicy.BLOCK_DURING_RANGE, inside = false).suspendedPackages)
        assertEquals(emptySet<String>(), zoneDecision(ScheduledAppPolicy.BLOCK_DURING_RANGE, inside = false, known = false).governedPackages)
        assertEquals(setOf("app"), zoneDecision(ScheduledAppPolicy.BLOCK_DURING_RANGE, inside = true).suspendedPackages)
    }

    @Test
    fun closedInHoursOutsideDoesNotBlockAndOpenInHoursInsideOpens() {
        val closed = WeeklyScheduleRule(71, true, monday, listOf(range("09:00", "10:00")), setOf("app"))
        assertEquals(emptySet<String>(), resolveWeeklySchedules(listOf(closed), Instant.parse("2024-01-01T11:00:00Z"), zone).blockedPackages)
        assertEquals(setOf("app"), resolveWeeklySchedules(listOf(closed), Instant.parse("2024-01-01T09:30:00Z"), zone).blockedPackages)
        val open = closed.copy(id = 72, appPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE)
        val inside = resolveWeeklySchedules(listOf(open), Instant.parse("2024-01-01T09:30:00Z"), zone)
        assertEquals(setOf("app"), inside.openPackages)
        assertEquals(emptySet<String>(), inside.blockedPackages)
    }

    @Test
    fun timeLocationConflictMatrixLocationStronger() {
        // time closed now + place open here (inside) = open
        var d = resolveTimeLocationPriority(TimeLocationPriority.LOCATION_STRONGER,
            setOf("app"), emptySet(), setOf("app"), emptySet(), emptySet(), setOf("app"))
        assertEquals(emptySet<String>(), d.scheduleHiddenPackages)
        // time open now + place closed here = closed (zone block stays,
        // clock open override is removed by effectiveOpenWindowPackages)
        d = resolveTimeLocationPriority(TimeLocationPriority.LOCATION_STRONGER,
            emptySet(), emptySet(), setOf("app"), emptySet(), setOf("app"), setOf("app"))
        assertEquals(setOf("app"), d.zoneSuspendedPackages)
        assertEquals(emptySet<String>(), effectiveOpenWindowPackages(
            TimeLocationPriority.LOCATION_STRONGER, setOf("app"), setOf("app")))
        // time closed now + place open there but not there/no GPS:
        // zone silent (governs nothing) = closed by time
        val silentOpenZone = zoneDecision(ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE, inside = false, known = false)
        d = resolveTimeLocationPriority(TimeLocationPriority.LOCATION_STRONGER,
            setOf("app"), emptySet(), setOf("app"), emptySet(), emptySet(), silentOpenZone.governedPackages)
        assertEquals(setOf("app"), d.scheduleHiddenPackages)
        // time open now + place closed there but not there/no GPS:
        // zone silent = open by time
        val silentClosedZone = zoneDecision(ScheduledAppPolicy.BLOCK_DURING_RANGE, inside = false, known = false)
        assertEquals(setOf("app"), effectiveOpenWindowPackages(
            TimeLocationPriority.LOCATION_STRONGER, setOf("app"), silentClosedZone.governedPackages))
    }

    @Test
    fun timeLocationConflictMatrixTimeStrongerReverses() {
        // time closed now + place open here, time stronger = closed
        var d = resolveTimeLocationPriority(TimeLocationPriority.TIME_STRONGER,
            setOf("app"), emptySet(), setOf("app"), emptySet(), emptySet(), setOf("app"))
        assertEquals(setOf("app"), d.scheduleHiddenPackages)
        // time open now + place closed here, time stronger = open
        d = resolveTimeLocationPriority(TimeLocationPriority.TIME_STRONGER,
            emptySet(), emptySet(), setOf("app"), emptySet(), setOf("app"), setOf("app"))
        assertEquals(emptySet<String>(), d.zoneSuspendedPackages)
        assertEquals(setOf("app"), effectiveOpenWindowPackages(
            TimeLocationPriority.TIME_STRONGER, setOf("app"), setOf("app")))
    }

    @Test
    fun allDayOpenWindowSpeaksAllSelectedDayOnly() {
        val rule = WeeklyScheduleRule(73, true, monday, listOf(range("00:00", "00:00")),
            setOf("app"), ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE)
        assertEquals(setOf("app"), resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T23:59:00Z"), zone).openPackages)
        val tue = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-02T00:00:00Z"), zone)
        assertEquals(emptySet<String>(), tue.openPackages + tue.blockedPackages + tue.governedPackages)
    }

    @Test
    fun cellularNeverEntersAndExitReleasesImmediately() {
        // No GPS: unknown/waiting. Cellular alone never speaks.
        assertEquals(ZonePresence.UNKNOWN, decideZonePresence(null))
        assertEquals(ZonePresence.UNKNOWN, decideZonePresence(null, drasticExit = false))
        assertEquals(ZonePresence.DRASTIC_EXIT, decideZonePresence(null, drasticExit = true))
        assertEquals(ZonePresence.GPS_OUTSIDE, decideZonePresence(false))
        assertEquals(ZonePresence.GPS_INSIDE, decideZonePresence(true))
        // Open-in-zone without GPS entry: silent, never blocks first.
        val openUnknown = resolveZoneRule(
            ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE, ScheduledAppAction.DISABLE,
            insideVerified = false, inActiveHours = true, placeKnown = true,
            packages = setOf("app"), presence = ZonePresence.UNKNOWN,
        )
        assertEquals(emptySet<String>(), openUnknown.openPackages)
        assertEquals(emptySet<String>(), openUnknown.suspendedPackages)
        assertEquals(emptySet<String>(), openUnknown.governedPackages)
        // Closed-in-zone after hard entry blocks; GPS exit releases.
        val closedInside = resolveZoneRule(
            ScheduledAppPolicy.BLOCK_DURING_RANGE, ScheduledAppAction.DISABLE,
            insideVerified = true, inActiveHours = true, placeKnown = true,
            packages = setOf("app"), presence = ZonePresence.GPS_INSIDE,
        )
        assertEquals(setOf("app"), closedInside.suspendedPackages)
        val released = resolveZoneRule(
            ScheduledAppPolicy.BLOCK_DURING_RANGE, ScheduledAppAction.DISABLE,
            insideVerified = false, inActiveHours = true, placeKnown = true,
            packages = setOf("app"), presence = ZonePresence.GPS_OUTSIDE,
        )
        assertEquals(emptySet<String>(), released.governedPackages + released.suspendedPackages)
        val drasticReleased = resolveZoneRule(
            ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE, ScheduledAppAction.DISABLE,
            insideVerified = false, inActiveHours = true, placeKnown = true,
            packages = setOf("app"), presence = ZonePresence.DRASTIC_EXIT,
        )
        assertEquals(emptySet<String>(),
            drasticReleased.governedPackages + drasticReleased.openPackages)
        // Open-in-zone overriding closed time, then GPS exit: time
        // closes again immediately (zone governs nothing).
        val d = resolveTimeLocationPriority(
            TimeLocationPriority.LOCATION_STRONGER,
            setOf("app"), emptySet(), setOf("app"),
            emptySet(), emptySet(), released.governedPackages,
        )
        assertEquals(setOf("app"), d.scheduleHiddenPackages)
    }

}
