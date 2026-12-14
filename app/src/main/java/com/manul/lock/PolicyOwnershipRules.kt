package com.manul.lock

import android.content.pm.ApplicationInfo

internal fun isUserAppFlags(flags: Int?): Boolean =
    flags != null && flags and ApplicationInfo.FLAG_SYSTEM == 0

internal data class PolicyOwnershipPlan(
    val desired: Set<String>,
    val suspend: Set<String>,
    val release: Set<String>,
)

internal fun resolveMostRestrictiveRestrictions(sources: Collection<Set<String>>): Set<String> =
    sources.flatten().toSet()

internal fun resolvePolicyOwnership(
    sources: Collection<Set<String>>,
    owned: Set<String>,
    alreadySuspended: Set<String>,
): PolicyOwnershipPlan {
    val desired = sources.flatten().toSet()
    return PolicyOwnershipPlan(
        desired = desired,
        suspend = desired - alreadySuspended,
        release = owned - desired,
    )
}
