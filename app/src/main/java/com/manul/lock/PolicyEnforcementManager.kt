package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log

internal enum class RestrictionSource(val preferenceKey: String) {
    MANUAL("policy_manual_packages"),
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
    private const val SCHEDULE_HIDDEN_OWNED = "policy_schedule_hidden_owned"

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
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            if (packages.isNotEmpty()) app.recordLog("ERROR", "הפעלת חסימות אפליקציות דורשת הרשאת Device Owner.")
            return
        }
        reconcile(context, preferences)
    }

    @Synchronized
    fun reconcile(context: Context, preferences: SharedPreferences = (context.applicationContext as ManulApplication).securePreferences) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        val admin = manulAdminComponent(context)
        val sourceSets = RestrictionSource.values().map { sourcePackages(preferences, it) }
        val allDesired = sourceSets.flatten().toSet()
        val desired = allDesired.filterTo(mutableSetOf()) {
            isUserAppPackage(context, it) && !isEssentialPackage(context, it) && it != context.packageName
        }
        val owned = preferences.getStringSet(OWNED_KEY, emptySet()).orEmpty().toMutableSet()
        val currentlySuspended = (desired + owned).filterTo(mutableSetOf()) { isSuspended(dpm, admin, it) }
        val plan = resolvePolicyOwnership(listOf(desired), owned, currentlySuspended)

        for (packageName in plan.release) {
            if (packageName in currentlySuspended) {
                val rejected = dpm.setPackagesSuspended(admin, arrayOf(packageName), false)
                if (rejected.isNotEmpty()) {
                    Log.e(TAG, "Android refused to release coordinator-owned suspension: $packageName")
                    continue
                }
            }
            owned.remove(packageName)
        }
        for (packageName in plan.suspend) {
            val rejected = dpm.setPackagesSuspended(admin, arrayOf(packageName), true)
            if (rejected.isEmpty()) {
                owned += packageName
            } else {
                Log.e(TAG, "Android refused to suspend $packageName")
            }
        }
        check(preferences.edit().putStringSet(OWNED_KEY, owned).commit()) {
            "Could not persist coordinator-owned suspensions."
        }
    }

    @Synchronized
    fun setScheduledHiddenPackages(context: Context, packages: Set<String>) {
        require(packages.none(String::isBlank))
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            if (packages.isNotEmpty()) app.recordLog("ERROR", "העלמת אפליקציות לפי לוח זמנים דורשת Device Owner.")
            return
        }
        val admin = manulAdminComponent(context)
        val owned = preferences.getStringSet(SCHEDULE_HIDDEN_OWNED, emptySet()).orEmpty().toMutableSet()
        val desired = packages.filterTo(mutableSetOf()) {
            it != context.packageName && !isEssentialPackage(context, it) && isUserAppPackage(context, it)
        }
        (owned - desired).forEach { packageName ->
            try {
                if (dpm.isApplicationHidden(admin, packageName)) {
                    check(dpm.setApplicationHidden(admin, packageName, false)) {
                        "Android refused to restore scheduled hidden app: $packageName"
                    }
                }
                owned.remove(packageName)
            } catch (error: PackageManager.NameNotFoundException) {
                owned.remove(packageName)
            }
        }
        (desired - owned).forEach { packageName ->
            try {
                if (!dpm.isApplicationHidden(admin, packageName)) {
                    check(dpm.setApplicationHidden(admin, packageName, true)) {
                        "Android refused to hide scheduled app: $packageName"
                    }
                    owned += packageName
                }
            } catch (error: PackageManager.NameNotFoundException) {
                Log.w(TAG, "Scheduled app is no longer installed: $packageName", error)
            }
        }
        check(preferences.edit().putStringSet(SCHEDULE_HIDDEN_OWNED, owned).commit()) {
            "Could not persist scheduled hidden-app ownership."
        }
    }

    @Synchronized
    fun releaseOwnedSystemSuspensions(context: Context) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        val admin = manulAdminComponent(context)
        val preferences = (context.applicationContext as ManulApplication).securePreferences
        val owned = preferences.getStringSet(OWNED_KEY, emptySet()).orEmpty().toMutableSet()
        val systemPackages = owned.filter { packageName ->
            try {
                context.packageManager.getApplicationInfo(packageName, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0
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

    @Synchronized
    fun releaseSystemUninstallBlocks(context: Context) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        val admin = manulAdminComponent(context)
        @Suppress("DEPRECATION")
        val systemApps = context.packageManager.getInstalledApplications(0)
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
        systemApps.forEach { app ->
            if (dpm.isUninstallBlocked(admin, app.packageName)) {
                dpm.setUninstallBlocked(admin, app.packageName, false)
                check(!dpm.isUninstallBlocked(admin, app.packageName)) {
                    "Android did not release uninstall protection for ${app.packageName}."
                }
            }
        }
    }

    private fun isSuspended(dpm: DevicePolicyManager, admin: android.content.ComponentName, packageName: String): Boolean =
        try {
            dpm.isPackageSuspended(admin, packageName)
        } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
            Log.w(TAG, "Package no longer installed: $packageName", error)
            false
        }

}
