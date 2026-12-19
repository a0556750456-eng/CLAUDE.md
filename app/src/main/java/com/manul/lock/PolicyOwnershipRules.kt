package com.manul.lock

import android.content.pm.ApplicationInfo
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

internal fun isUserAppFlags(flags: Int?): Boolean =
    flags != null && flags and ApplicationInfo.FLAG_SYSTEM == 0

internal fun isUserAppPackage(context: Context, packageName: String): Boolean =
    try {
        // MATCH_ALL: a Device-Owner-hidden app must still classify.
        // With flags=0 it looks uninstalled, the schedule ledger would
        // drop it from the desired set and release its suspension, and
        // unhiding it mid-window would leave it open until the boundary.
        isUserAppFlags(
            context.packageManager.getApplicationInfo(packageName, PackageManager.MATCH_ALL).flags,
        )
    } catch (error: PackageManager.NameNotFoundException) {
        Log.w("ManulPolicy", "Cannot classify package: $packageName", error)
        false
    } catch (error: SecurityException) {
        Log.e("ManulPolicy", "Cannot classify package: $packageName", error)
        false
    }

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

internal data class SettingRestrictionOwnershipPlan(
    val add: Set<String>,
    val clear: Set<String>,
    val keep: Set<String>,
)

internal fun resolveSettingRestrictionOwnership(
    desired: Set<String>,
    owned: Set<String>,
    currentlyEnabled: Set<String>,
): SettingRestrictionOwnershipPlan = SettingRestrictionOwnershipPlan(
    // Never claim an already-enabled restriction that is absent from our ownership ledger.
    add = desired - currentlyEnabled,
    // Only clear restrictions recorded as owned by Manul.
    clear = owned - desired,
    keep = owned intersect desired,
)
