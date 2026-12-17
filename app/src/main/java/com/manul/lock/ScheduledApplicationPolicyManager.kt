package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.util.Log

/**
 * Owns only temporary application-hidden state applied by a currently active weekly schedule.
 * Manual App Center state and external administrators are never adopted or cleared.
 */
internal object ScheduledApplicationPolicyManager {
    private const val TAG = "ManulScheduleApps"
    private const val OWNED_KEY = "stage10_schedule_owned_hidden_packages"

    @Synchronized
    fun apply(context: Context, desired: Set<String>) {
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            if (desired.isNotEmpty()) {
                app.recordLog("ERROR", "הסתרת אפליקציות לפי לוח זמנים דורשת הרשאת Device Owner.")
            }
            return
        }

        val admin = manulAdminComponent(context)
        val owned = preferences.getStringSet(OWNED_KEY, emptySet()).orEmpty().toMutableSet()
        val observed = (desired + owned).filterTo(mutableSetOf()) { packageName ->
            runCatching { dpm.isApplicationHidden(admin, packageName) }
                .onFailure { Log.w(TAG, "Could not read hidden state for $packageName", it) }
                .getOrDefault(false)
        }
        val permanent = observed.filterTo(mutableSetOf()) { packageName ->
            AppStateMemory.read(preferences, packageName)?.hidden == true
        }
        val plan = resolveScheduledHiddenOwnership(desired, owned, observed, permanent)
        val updatedOwned = owned.toMutableSet()

        for (packageName in (owned - desired) + (owned intersect permanent)) {
            if (packageName in permanent) {
                // A permanent user-selected hide takes precedence over the temporary schedule.
                updatedOwned.remove(packageName)
                continue
            }
            if (packageName !in observed) {
                updatedOwned.remove(packageName)
                continue
            }
            try {
                check(dpm.setApplicationHidden(admin, packageName, false)) {
                    "Android rejected releasing scheduled hide for $packageName."
                }
                updatedOwned.remove(packageName)
            } catch (error: Exception) {
                Log.e(TAG, "Could not release scheduled hide for $packageName", error)
                app.recordLog("ERROR", "לא ניתן היה לשחזר את האפליקציה $packageName לאחר סיום לוח הזמנים.")
            }
        }

        for (packageName in plan.hide) {
            if (!isUserAppPackage(context, packageName) || isEssentialPackage(context, packageName)) {
                app.recordLog("WARNING", "הסתרה מתוזמנת דולגה עבור אפליקציית מערכת או אפליקציה חיונית: $packageName")
                continue
            }
            try {
                check(dpm.setApplicationHidden(admin, packageName, true)) {
                    "Android rejected scheduled hide for $packageName."
                }
                updatedOwned += packageName
            } catch (error: Exception) {
                Log.e(TAG, "Could not apply scheduled hide for $packageName", error)
                app.recordLog("ERROR", "לא ניתן היה להסתיר את האפליקציה $packageName לפי לוח הזמנים.")
            }
        }

        check(preferences.edit().putStringSet(OWNED_KEY, updatedOwned).commit()) {
            "Could not save scheduled hidden-app ownership."
        }
    }
}
