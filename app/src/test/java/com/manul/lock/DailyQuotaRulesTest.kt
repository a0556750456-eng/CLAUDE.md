package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class DailyQuotaRulesTest {
    private val start = Instant.parse("2024-01-01T00:00:00Z")
    private val end = Instant.parse("2024-01-02T00:00:00Z")
    private val rule = DailyQuotaRule(1, enabled = true, packages = setOf("a", "b"), allowanceMillis = 45 * 60_000L)

    @Test
    fun groupCountsOverlappingActivitiesOnlyOnceAndPausesWhenScreenIsOff() {
        val events = listOf(
            QuotaUsageEvent.Resumed(start.plusSeconds(600), "a1", "a"),
            QuotaUsageEvent.Resumed(start.plusSeconds(900), "b1", "b"),
            QuotaUsageEvent.Screen(start.plusSeconds(1200), false),
            QuotaUsageEvent.Screen(start.plusSeconds(1800), true),
            QuotaUsageEvent.Paused(start.plusSeconds(2400), "a1"),
            QuotaUsageEvent.Paused(start.plusSeconds(2700), "b1"),
        )
        val result = resolveDailyQuotas(listOf(rule), start, start.plusSeconds(3600), end, emptyMap(), true, events)
        assertEquals(25 * 60_000L, result.usedMillis[1])
        assertEquals(emptySet<String>(), result.blockedPackages)
        assertNull(result.nextDeadline)
    }

    @Test
    fun carriesActivityAcrossMidnightAndCalculatesDeadline() {
        val now = start.plusSeconds(1200)
        val result = resolveDailyQuotas(listOf(rule), start, now, end, mapOf("a1" to "a"), true, emptyList())
        assertEquals(20 * 60_000L, result.usedMillis[1])
        assertEquals(now.plusSeconds(25 * 60), result.nextDeadline)
    }

    @Test
    fun blocksAllGroupAppsAtLimitAndIgnoresDisabledQuotas() {
        val disabled = rule.copy(id = 2, enabled = false, allowanceMillis = 1, packages = setOf("other"))
        val result = resolveDailyQuotas(
            listOf(rule, disabled), start, start.plusSeconds(45 * 60L), end, mapOf("a1" to "a"), true, emptyList(),
        )
        assertEquals(setOf("a", "b"), result.blockedPackages)
        assertNull(result.nextDeadline)
        assertEquals(setOf(1L), result.usedMillis.keys)
    }

    @Test
    fun outOfOrderAndMalformedEventsDoNotKillQuotas() {
        val result = resolveDailyQuotas(
            listOf(rule), start, start.plusSeconds(120), end, mapOf("a1" to "a", "" to "x"), true,
            listOf(
                QuotaUsageEvent.Screen(start.plusSeconds(100), false),
                QuotaUsageEvent.Screen(start.plusSeconds(20), true),
                QuotaUsageEvent.Resumed(start.plusSeconds(30), "", "a"),
                QuotaUsageEvent.Paused(start.plusSeconds(40), ""),
                QuotaUsageEvent.Screen(end.plusSeconds(60), true),
            ),
        )
        // Screen off only from +100s; a was foreground until then.
        assertEquals(100_000L, result.usedMillis[1])
    }

    @Test
    fun oneMalformedQuotaDoesNotDisableTheOthers() {
        val badAllowance = DailyQuotaRule(2, enabled = true, packages = setOf("a"), allowanceMillis = 0)
        val badPackages = DailyQuotaRule(3, enabled = true, packages = setOf("", " "), allowanceMillis = 60_000)
        val duplicate = rule.copy(allowanceMillis = 1)
        val result = resolveDailyQuotas(
            listOf(badAllowance, rule, badPackages, duplicate),
            start, start.plusSeconds(45 * 60L), end, mapOf("a1" to "a"), true, emptyList(),
        )
        assertEquals(setOf(2L, 3L), result.invalidRuleIds)
        // The valid quota still blocks at its limit.
        assertEquals(setOf("a", "b"), result.blockedPackages)
        assertEquals(setOf(1L), result.usedMillis.keys)
    }
}
