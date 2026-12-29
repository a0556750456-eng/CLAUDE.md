package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.util.Log

internal enum class RestrictionSource(val preferenceKey: String) {
    MANUAL("policy_manual_packages"),
    DISABLED("policy_disabled_packages"),
    REMOTE("policy_remote_packages"),
    AUTO_INSTALL("policy_auto_install_packages"),
    ACCESSIBILITY_WATCHDOG("policy_watchdog_packages"),
    PRESET("policy_preset_packages"),
    SCHEDULE("policy_schedule_packages"),
    QUOTA("policy_quota_packages"),
    SHABBAT("policy_shabbat_packages"),
    GEOFENCE("policy_geofence_packages"),
}

/**
 * Android exposes a single suspended bit per package. Keep each feature's desired set separately
 * and only release suspensions that this coordinator itself applied.
 */
/** Pure refusal policy: protected system packages are never suspended,
 *  and a package Android refused is not retried in a loop. */
internal object SuspensionRefusal {
    val protectedPackages = setOf(
        "android",
        "com.android.screenshot",
        "com.android.systemui",
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.providers.telephony",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
    )
    const val REFUSAL_TTL_MS = 24 * 60 * 60 * 1000L
    fun isProtected(packageName: String): Boolean = packageName in protectedPackages
    fun shouldAttempt(packageName: String, refusedAtMs: Long, nowMs: Long): Boolean =
        !isProtected(packageName) &&
            (refusedAtMs <= 0L || nowMs - refusedAtMs >= REFUSAL_TTL_MS)
}

internal object PolicyEnforcementManager {
    private const val OWNED_KEY = "policy_manager_owned_packages"
    private const val REFUSED_KEY = "policy_suspension_refused_packages"
    private const val TAG = "ManulPolicy"

    fun sourcePackages(preferences: SharedPreferences, source: RestrictionSource): Set<String> =
        preferences.getStringSet(source.preferenceKey, emptySet()).orEmpty().toSet()

    @Synchronized
    fun setSourcePackages(context: Context, source: RestrictionSource, packages: Set<String>) {
        require(packages.none(String::isBlank))
        // Essential apps can never enter a suspension source — manual,
        // remote, schedule, quota, location, preset or watchdog alike.
        val safePackages = packages.filterTo(mutableSetOf()) {
            !isEssentialPackage(context, it) && !SuspensionRefusal.isProtected(it)
        }
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        check(preferences.edit().putStringSet(source.preferenceKey, safePackages).commit()) {
            "Could not persist ${source.name} restrictions."
        }
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!isOwner(dpm, context)) {
            // The source ledger above is already persisted, so the
            // schedule still knows exactly which apps it must hide and
            // release later once ownership exists; nothing is applied
            // (or lost) in the meantime.
            if (safePackages.isNotEmpty()) app.recordLog("ERROR", "הפעלת חסימות אפליקציות דורשת הרשאת Device Owner.")
            return
        }
        reconcile(context, preferences)
    }

    /** Remove a package from every Manul suspension source and unsuspend. */
    @Synchronized
    fun clearPackageFromAllSources(context: Context, packageName: String) {
        val preferences = (context.applicationContext as ManulApplication).securePreferences
        RestrictionSource.values().forEach { source ->
            val current = sourcePackages(preferences, source)
            if (packageName in current) {
                check(preferences.edit().putStringSet(source.preferenceKey, current - packageName).commit()) {
                    "Could not clear $source for $packageName."
                }
            }
        }
        reconcile(context, preferences)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (isOwner(dpm, context) && isSuspended(dpm, manulAdminComponent(context), packageName)) {
            val rejected = dpm.setPackagesSuspended(manulAdminComponent(context), arrayOf(packageName), false)
            check(rejected.isEmpty() && !isSuspended(dpm, manulAdminComponent(context), packageName)) {
                "Android refused to unsuspend $packageName (another administrator may own it)."
            }
        }
    }

    @Synchronized
    fun reconcile(context: Context, preferences: SharedPreferences = (context.applicationContext as ManulApplication).securePreferences) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!isOwner(dpm, context)) return
        val admin = manulAdminComponent(context)
        // Inside a Manul launcher, regular-screen blocks (schedule,
        // quota, zone, preset) do not apply; the launcher has its own
        // allowed/blocked lists. Full app blocks (manual, disabled,
        // remote) still apply everywhere.
        val launcherActive = runCatching { ManulHomeLauncher.isActive(preferences) }.getOrDefault(false)
        val fullBlockSources = setOf(RestrictionSource.MANUAL, RestrictionSource.DISABLED, RestrictionSource.REMOTE)
        val sourceSets = RestrictionSource.values()
            .filter { !launcherActive || it in fullBlockSources }
            .map { sourcePackages(preferences, it) }
        val allDesired = sourceSets.flatten().toSet()
        // Essential apps are never suspended, even if an older version
        // or a restored selection put them in a source: they drop out of
        // desired here, so an owned legacy suspension is released below.
        // Automatic open mode truly does not disable: packages in
        // their open window drop out of every suspension source
        // until the window ends, without deleting any source.
        val openWindowPackages = preferences.getStringSet(
            "stage10_open_window_packages", emptySet(),
        ).orEmpty()
        val desired = allDesired.filterTo(mutableSetOf()) {
            !isEssentialPackage(context, it) && !SuspensionRefusal.isProtected(it) &&
                isInstalledPackage(context, it) &&
                it !in openWindowPackages
        }
        val owned = preferences.getStringSet(OWNED_KEY, emptySet()).orEmpty().toMutableSet()
        val currentlySuspended = (desired + owned).filterTo(mutableSetOf()) { isSuspended(dpm, admin, it) }
        val plan = resolvePolicyOwnership(listOf(desired), owned, currentlySuspended)

        val rejectedPackages = mutableListOf<String>()
        for (packageName in plan.release) {
            if (packageName in currentlySuspended) {
                val rejected = dpm.setPackagesSuspended(admin, arrayOf(packageName), false)
                if (rejected.isNotEmpty()) {
                    // Keep the ledger entry: the app is still suspended
                    // by us, so a later refresh must retry the release
                    // instead of forgetting it forever.
                    Log.e(TAG, "Android refused to release coordinator-owned suspension: $packageName")
                    rejectedPackages += packageName
                    continue
                }
            }
            owned.remove(packageName)
        }
        // Persist ownership intent BEFORE suspending. If the process
        // dies between Android applying a suspension and the final
        // commit, the ledger already knows the app is ours to release
        // at the schedule boundary; recording only afterwards could
        // leave it suspended with no source remembering why.
        val toSuspend = plan.suspend.filter { it !in owned }
        if (toSuspend.isNotEmpty()) {
            owned += toSuspend
            check(preferences.edit().putStringSet(OWNED_KEY, owned).commit()) {
                "Could not persist coordinator-owned suspensions."
            }
        }
        val refused = preferences.getStringSet(REFUSED_KEY, emptySet()).orEmpty()
            .mapNotNull { entry ->
                val at = entry.substringAfterLast('|').toLongOrNull() ?: return@mapNotNull null
                entry.substringBeforeLast('|') to at
            }.toMap().toMutableMap()
        val nowMs = System.currentTimeMillis()
        for (packageName in plan.suspend) {
            if (!SuspensionRefusal.shouldAttempt(packageName, refused[packageName] ?: 0L, nowMs)) {
                // Android already refused this package (or it is a
                // protected system package): skip quietly, no retry
                // loop, no technical error shown to the user.
                owned.remove(packageName)
                continue
            }
            val rejected = dpm.setPackagesSuspended(admin, arrayOf(packageName), true)
            if (rejected.isNotEmpty()) {
                refused[packageName] = nowMs
                Log.e(TAG, "Android refused to suspend $packageName")
                rejectedPackages += packageName
                // Not actually suspended: drop the intent entry so the
                // ledger never claims an app Android refused. The
                // source set still wants it, so the retry below (the
                // automation refresh re-arms in minutes on failure)
                // tries again instead of waiting for the next boundary.
                owned.remove(packageName)
            }
        }
        check(
            preferences.edit()
                .putStringSet(OWNED_KEY, owned)
                .putStringSet(
                    REFUSED_KEY,
                    refused.filterValues { nowMs - it < SuspensionRefusal.REFUSAL_TTL_MS }
                        .mapTo(mutableSetOf()) { "${it.key}|${it.value}" },
                )
                .commit(),
        ) {
            "Could not persist coordinator-owned suspensions."
        }
        // Refused suspensions are an internal device limit, not a
        // user error: log only, never surface English technical text
        // or a "will retry" message with no chance of success.
        if (rejectedPackages.isNotEmpty()) {
            Log.w(TAG, "Suspension refused, skipped quietly: ${rejectedPackages.joinToString()}")
        }
    }

    // setPackagesSuspended is available to a Device Owner and to the
    // Profile Owner of a managed profile; gating on Device Owner only
    // silently disabled every scheduled hide/release on profile-owner
    // devices even though the source ledger was recorded.
    private fun isOwner(dpm: DevicePolicyManager, context: Context): Boolean =
        dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName)

    private fun isSuspended(dpm: DevicePolicyManager, admin: android.content.ComponentName, packageName: String): Boolean =
        try {
            dpm.isPackageSuspended(admin, packageName)
        } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
            Log.w(TAG, "Package no longer installed: $packageName", error)
            false
        }

}
