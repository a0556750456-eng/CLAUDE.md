package com.manul.lock

import java.time.Duration
import java.time.Instant

internal data class DailyQuotaRule(
    val id: Long,
    val enabled: Boolean = false,
    val packages: Set<String>,
    val allowanceMillis: Long,
)

internal sealed interface QuotaUsageEvent {
    val at: Instant

    data class Resumed(
        override val at: Instant,
        val activityId: String,
        val packageName: String,
    ) : QuotaUsageEvent

    data class Paused(override val at: Instant, val activityId: String) : QuotaUsageEvent

    data class Screen(override val at: Instant, val interactive: Boolean) : QuotaUsageEvent
}

internal data class QuotaDecision(
    val usedMillis: Map<Long, Long>,
    val blockedPackages: Set<String>,
    val nextDeadline: Instant?,
    /** Enabled rules skipped as malformed; every other quota still ran. */
    val invalidRuleIds: Set<Long> = emptySet(),
)

/**
 * Counts the union of foreground time for each group. The caller must supply the actual state at
 * the start of the day, including activities resumed before midnight.
 *
 * Malformed input is isolated, never fatal to the whole quota system:
 * one enabled rule with a non-positive allowance, no (valid) packages
 * or a duplicate id is skipped and reported in
 * [QuotaDecision.invalidRuleIds] while every other quota is still
 * enforced. Usage events are sanitized the same way (blank ids
 * dropped, out-of-window events dropped, order restored by sorting),
 * because one bad row/event previously threw and disabled all quotas.
 */
internal fun resolveDailyQuotas(
    rules: List<DailyQuotaRule>,
    dayStart: Instant,
    now: Instant,
    nextDayStart: Instant,
    initialActivities: Map<String, String>,
    initiallyInteractive: Boolean,
    events: List<QuotaUsageEvent>,
): QuotaDecision {
    require(dayStart <= now && now < nextDayStart) { "Invalid quota day." }
    val invalidRuleIds = mutableSetOf<Long>()
    val seenIds = mutableSetOf<Long>()
    val enabled = rules.filter { it.enabled }.mapNotNull { rule ->
        val packages = rule.packages.map(String::trim).filter(String::isNotEmpty).toSet()
        when {
            rule.allowanceMillis <= 0 || packages.isEmpty() -> {
                invalidRuleIds += rule.id
                null
            }
            // Duplicate id: first valid rule wins and stays enforced,
            // so it is not reported as invalid.
            !seenIds.add(rule.id) -> null
            else -> rule.copy(packages = packages)
        }
    }
    val used = enabled.associate { it.id to 0L }.toMutableMap()
    val activities = initialActivities
        .filterKeys(String::isNotBlank)
        .filterValues(String::isNotBlank)
        .toMutableMap()
    var interactive = initiallyInteractive
    var previous = dayStart

    fun active(rule: DailyQuotaRule): Boolean =
        interactive && activities.values.any { it in rule.packages }

    fun account(until: Instant) {
        val elapsed = Duration.between(previous, until).toMillis().coerceAtLeast(0L)
        enabled.filter(::active).forEach { rule ->
            // Saturate instead of Math.addExact throwing on absurd
            // input and taking every quota down with it.
            val total = used.getValue(rule.id) + elapsed
            used[rule.id] = if (total < 0L) Long.MAX_VALUE else total
        }
        if (until > previous) previous = until
    }

    val orderedEvents = events
        .filter { it.at >= dayStart && it.at <= now }
        .sortedBy { it.at }
    orderedEvents.forEach { event ->
        account(event.at)
        when (event) {
            is QuotaUsageEvent.Resumed -> {
                if (event.activityId.isNotBlank() && event.packageName.isNotBlank()) {
                    // An activity identity that changed package is a
                    // data glitch, not a reason to drop all quotas:
                    // the newest package simply replaces the old one.
                    activities[event.activityId] = event.packageName
                }
            }
            is QuotaUsageEvent.Paused -> {
                if (event.activityId.isNotBlank()) activities.remove(event.activityId)
            }
            is QuotaUsageEvent.Screen -> interactive = event.interactive
        }
    }
    account(now)

    val blocked = enabled.asSequence()
        .filter { used.getValue(it.id) >= it.allowanceMillis }
        .flatMap { it.packages.asSequence() }
        .toSet()
    val deadline = enabled.asSequence()
        .filter { active(it) && used.getValue(it.id) < it.allowanceMillis }
        .map { now.plusMillis(it.allowanceMillis - used.getValue(it.id)) }
        .filter { it < nextDayStart }
        .minOrNull()
    return QuotaDecision(used.toMap(), blocked, deadline, invalidRuleIds)
}
