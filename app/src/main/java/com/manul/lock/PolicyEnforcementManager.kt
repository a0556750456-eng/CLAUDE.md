package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log

internal enum class RestrictionSource(val preferenceKey: String) {
    MANUAL("policy_manual_packages"),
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
internal object PolicyEnforcementManager {
    private const val OWNED_KEY = "policy_manager_owned_packages"
    private const val TAG = "ManulPolicy"

    fun sourcePackages(preferences: SharedPreferences, source: RestrictionSource): Set<String> =
        preferences.getStringSet(source.preferenceKey, emptySet()).orEmpty().toSet()

    @Synchronized
    fun setSourcePackages(context: Context, source: RestrictionSource, packages: Set<String>) {
        require(packages.none(String::isBlank))
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        check(preferences.edit().putStringSet(source.preferenceKey, packages.toSet()).commit()) {
            "Could not persist ${source.name} restrictions."
        }
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!isOwner(dpm, context)) {
            // The source ledger above is already persisted, so the
            // schedule still knows exactly which apps it must hide and
            // release later once ownership exists; nothing is applied
            // (or lost) in the meantime.
            if (packages.isNotEmpty()) app.recordLog("ERROR", "הפעלת חסימות אפליקציות דורשת הרשאת Device Owner.")
            return
        }
        reconcile(context, preferences)
    }

    @Synchronized
    fun reconcile(context: Context, preferences: SharedPreferences = (context.applicationContext as ManulApplication).securePreferences) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!isOwner(dpm, context)) return
        val admin = manulAdminComponent(context)
        val sourceSets = RestrictionSource.values().map { sourcePackages(preferences, it) }
        val allDesired = sourceSets.flatten().toSet()
        val desired = allDesired.filterTo(mutableSetOf()) {
            isUserAppPackage(context, it) && !isEssentialPackage(context, it) && it != context.packageName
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
        for (packageName in plan.suspend) {
            val rejected = dpm.setPackagesSuspended(admin, arrayOf(packageName), true)
            if (rejected.isNotEmpty()) {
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
        check(preferences.edit().putStringSet(OWNED_KEY, owned).commit()) {
            "Could not persist coordinator-owned suspensions."
        }
        check(rejectedPackages.isEmpty()) {
            "Android refused suspension change for: ${rejectedPackages.joinToString()}"
        }
    }

    @Synchronized
    fun releaseOwnedSystemSuspensions(context: Context) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!isOwner(dpm, context)) return
        val admin = manulAdminComponent(context)
        val preferences = (context.applicationContext as ManulApplication).securePreferences
        val owned = preferences.getStringSet(OWNED_KEY, emptySet()).orEmpty().toMutableSet()
        val systemPackages = owned.filter { packageName ->
            try {
                context.packageManager.getApplicationInfo(packageName, PackageManager.MATCH_ALL).flags and ApplicationInfo.FLAG_SYSTEM != 0
            } catch (error: PackageManager.NameNotFoundException) {
                Log.w(TAG, "Cannot classify previously suspended package: $packageName", error)
                false
            }
        }
        systemPackages.forEach { packageName ->
            if (isSuspended(dpm, admin, packageName)) {
                check(dpm.setPackagesSuspended(admin, arrayOf(packageName), false).isEmpty()) {
                    "Android refused to release system-app suspension: $packageName"
                }
            }
            owned.remove(packageName)
        }
        check(preferences.edit().putStringSet(OWNED_KEY, owned).commit()) {
            "Could not persist coordinator-owned suspensions."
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
