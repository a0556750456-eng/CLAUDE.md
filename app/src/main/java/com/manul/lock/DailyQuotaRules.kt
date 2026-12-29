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
    val exhaustedQuotaIds: Set<Long> = emptySet(),
)

/**
 * Counts the union of foreground time for each group. The caller must supply the actual state at
 * the start of the day, including activities resumed before midnight.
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
    val enabled = rules.filter { it.enabled }
    require(enabled.map { it.id }.distinct().size == enabled.size) { "Quota IDs must be unique." }
    require(enabled.all { it.allowanceMillis > 0 && it.packages.isNotEmpty() && it.packages.none(String::isBlank) }) {
        "Enabled quotas require apps and a positive allowance."
    }
    require(initialActivities.all { it.key.isNotBlank() && it.value.isNotBlank() })
    val used = enabled.associate { it.id to 0L }.toMutableMap()
    val activities = initialActivities.toMutableMap()
    var interactive = initiallyInteractive
    var previous = dayStart

    fun active(rule: DailyQuotaRule): Boolean =
        interactive && activities.values.any { it in rule.packages }

    fun account(until: Instant) {
        val elapsed = Duration.between(previous, until).toMillis()
        enabled.filter(::active).forEach { rule ->
            used[rule.id] = Math.addExact(used.getValue(rule.id), elapsed)
        }
        previous = until
    }

    events.forEach { event ->
        require(event.at >= previous && event.at <= now) { "Usage events must be ordered within the day." }
        account(event.at)
        when (event) {
            is QuotaUsageEvent.Resumed -> {
                require(event.activityId.isNotBlank() && event.packageName.isNotBlank())
                val oldPackage = activities.put(event.activityId, event.packageName)
                require(oldPackage == null || oldPackage == event.packageName) { "Activity identity changed package." }
            }
            is QuotaUsageEvent.Paused -> {
                require(event.activityId.isNotBlank())
                activities.remove(event.activityId)
            }
            is QuotaUsageEvent.Screen -> interactive = event.interactive
        }
    }
    account(now)

    val exhausted = enabled.filter { used.getValue(it.id) >= it.allowanceMillis }
    val blocked = exhausted.asSequence()
        .flatMap { it.packages.asSequence() }
        .toSet()
    val deadline = enabled.asSequence()
        .filter { active(it) && used.getValue(it.id) < it.allowanceMillis }
        .map { now.plusMillis(it.allowanceMillis - used.getValue(it.id)) }
        .filter { it < nextDayStart }
        .minOrNull()
    return QuotaDecision(used.toMap(), blocked, deadline, exhausted.mapTo(mutableSetOf()) { it.id })
}
