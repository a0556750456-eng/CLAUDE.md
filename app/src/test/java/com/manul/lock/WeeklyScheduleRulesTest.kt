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
    fun priorityWinnerControlsTheEntireActiveRule() {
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
        assertEquals(setOf("app"), decision.blockedPackages)
        assertEquals(ScheduledHomeMode.SINGLE_KIOSK, decision.homeMode)
        assertEquals(setOf(8L), decision.activePresetIds)
        assertEquals(2L, decision.homeScheduleId)
        assertEquals(60L, decision.homeRangeDurationMinutes)
        assertEquals(Instant.parse("2024-01-01T10:00:00Z"), decision.nextBoundary)
    }

    @Test
    fun disabledRulesAndRulesOutsideTheirRangesHaveNoEffect() {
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

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAmbiguousEqualEndpoints() {
        range("09:00", "09:00")
    }
    @Test
    fun higherPriorityWinsEvenWhenItsTimeRangeIsLonger() {
        val broadHighPriority = WeeklyScheduleRule(
            id = 10,
            enabled = true,
            days = monday,
            ranges = listOf(range("08:00", "18:00")),
            packages = setOf("high-priority-app"),
            homeMode = ScheduledHomeMode.CONSOLE,
            priority = 9,
            updatedAtMillis = 100,
        )
        val narrowLowPriority = WeeklyScheduleRule(
            id = 11,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "10:00")),
            packages = setOf("low-priority-app"),
            homeMode = ScheduledHomeMode.MULTI_KIOSK,
            priority = 2,
            updatedAtMillis = 900,
        )
        val decision = resolveWeeklySchedules(
            listOf(broadHighPriority, narrowLowPriority),
            Instant.parse("2024-01-01T09:30:00Z"),
            zone,
        )
        assertEquals(10L, decision.activeRuleId)
        assertEquals(9, decision.activePriority)
        assertEquals(ScheduledHomeMode.CONSOLE, decision.homeMode)
        assertEquals(setOf("high-priority-app"), decision.blockedPackages)
        assertEquals(setOf(10L), decision.activeScheduleIds)
        assertEquals(Instant.parse("2024-01-01T10:00:00Z"), decision.nextBoundary)
    }

    @Test
    fun equalPriorityUsesTheMostRecentlyUpdatedRule() {
        val older = WeeklyScheduleRule(
            id = 5,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "12:00")),
            packages = setOf("older"),
            homeMode = ScheduledHomeMode.CONSOLE,
            priority = 4,
            updatedAtMillis = 100,
        )
        val newer = WeeklyScheduleRule(
            id = 3,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "12:00")),
            packages = setOf("newer"),
            homeMode = ScheduledHomeMode.MULTI_KIOSK,
            priority = 4,
            updatedAtMillis = 200,
        )
        val decision = resolveWeeklySchedules(
            listOf(older, newer),
            Instant.parse("2024-01-01T10:00:00Z"),
            zone,
        )
        assertEquals(3L, decision.activeRuleId)
        assertEquals(setOf("newer"), decision.blockedPackages)
        assertEquals(ScheduledHomeMode.MULTI_KIOSK, decision.homeMode)
    }

    @Test
    fun activeRuleAppliesPerAppActionsAndCombinedControls() {
        val rule = WeeklyScheduleRule(
            id = 8,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "12:00")),
            packages = setOf("regular", "hidden", "suspended"),
            appActions = mapOf(
                "regular" to ScheduledAppAction.NORMAL,
                "hidden" to ScheduledAppAction.HIDE,
                "suspended" to ScheduledAppAction.SUSPEND,
            ),
            homeMode = ScheduledHomeMode.MULTI_KIOSK,
            quickControls = setOf("MEDIA", "VOLUME", "WIFI"),
        )
        val decision = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T10:00:00Z"), zone)
        assertEquals(setOf("suspended"), decision.blockedPackages)
        assertEquals(setOf("hidden"), decision.hiddenPackages)
        assertEquals(setOf("regular", "hidden", "suspended"), decision.launcherPackages)
        assertEquals(setOf("MEDIA", "VOLUME", "WIFI"), decision.quickControls)
    }

    @Test
    fun noActiveRuleProducesNoTemporaryScheduleEffects() {
        val rule = WeeklyScheduleRule(
            id = 8,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "10:00")),
            packages = setOf("app"),
            appActions = mapOf("app" to ScheduledAppAction.HIDE),
            homeMode = ScheduledHomeMode.CONSOLE,
            quickControls = setOf("MEDIA"),
        )
        val decision = resolveWeeklySchedules(listOf(rule), Instant.parse("2024-01-01T11:00:00Z"), zone)
        assertEquals(emptySet<String>(), decision.blockedPackages)
        assertEquals(emptySet<String>(), decision.hiddenPackages)
        assertEquals(emptySet<String>(), decision.launcherPackages)
        assertEquals(emptySet<String>(), decision.quickControls)
        assertNull(decision.activeRuleId)
        assertNull(decision.homeMode)
    }

    @Test
    fun legacyAllowOnlyDoesNotOverrideAHigherPriorityActiveRule() {
        val legacy = WeeklyScheduleRule(
            id = 1,
            enabled = true,
            days = monday,
            ranges = listOf(range("10:00", "11:00")),
            packages = setOf("legacy-app"),
            appPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
            priority = 3,
        )
        val active = WeeklyScheduleRule(
            id = 2,
            enabled = true,
            days = monday,
            ranges = listOf(range("09:00", "12:00")),
            packages = setOf("active-app"),
            priority = 5,
        )
        val decision = resolveWeeklySchedules(
            listOf(legacy, active),
            Instant.parse("2024-01-01T09:30:00Z"),
            zone,
        )
        assertEquals(2L, decision.activeRuleId)
        assertEquals(setOf("active-app"), decision.blockedPackages)
    }

}
