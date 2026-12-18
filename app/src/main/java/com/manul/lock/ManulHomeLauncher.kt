package com.manul.lock

import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.manul.lock.launcher.ManulHomeActivity

internal fun planManulLockTaskEnable(
    currentPackages: Set<String>,
    previouslyOwnedPackages: Set<String>,
    requiredPackages: Set<String>,
): Pair<Set<String>, Set<String>> {
    // Keep ownership only for entries Manul already added and still needs. A required
    // package that already exists in Android's list is not claimed as Manul-owned.
    val ownedPackages = previouslyOwnedPackages.intersect(requiredPackages) +
        (requiredPackages - currentPackages)
    val desiredPackages = (currentPackages - previouslyOwnedPackages) + requiredPackages
    return desiredPackages to ownedPackages
}

internal fun planManulLockTaskDisable(
    currentPackages: Set<String>,
    ownedPackages: Set<String>,
): Set<String> = currentPackages - ownedPackages


internal object ManulHomeLauncher {
    const val SINGLE_KIOSK_ACTIVE = "stage9_single_kiosk_active"
    const val MULTI_KIOSK_ACTIVE = "stage9_multi_kiosk_active"
    const val CONSOLE_ENABLED = "stage9_console_enabled"
    const val SINGLE_KIOSK_TARGET = "stage9_single_kiosk_target"
    const val SINGLE_KIOSK_WEBSITE = "stage9_single_kiosk_website"
    const val SCHEDULED_HOME_MODE = "stage10_scheduled_home_mode"
    const val HOME_EXIT_OVERRIDE = "stage9_home_exit_override"
    private const val BOOT_PREFS = "home_boot_state"
    private const val BOOT_ACTIVE = "active"
    private const val LOCK_TASK_OWNED_PACKAGES = "stage9_lock_task_owned_packages"

    @Synchronized
    fun setMode(
        context: Context,
        preferences: SharedPreferences,
        mode: String,
        enabled: Boolean,
    ) {
        val key = when (mode) {
            SINGLE_KIOSK_ACTIVE -> SINGLE_KIOSK_ACTIVE
            MULTI_KIOSK_ACTIVE -> MULTI_KIOSK_ACTIVE
            CONSOLE_ENABLED -> CONSOLE_ENABLED
            else -> error("Unknown Manul home mode: $mode")
        }
        val editor = preferences.edit()
        editor.remove(SCHEDULED_HOME_MODE)
        if (!enabled) editor.putBoolean(HOME_EXIT_OVERRIDE, true)
        if (enabled) {
            editor.putBoolean(HOME_EXIT_OVERRIDE, false)
            listOf(SINGLE_KIOSK_ACTIVE, MULTI_KIOSK_ACTIVE, CONSOLE_ENABLED)
                .forEach { editor.putBoolean(it, it == key) }
        } else {
            editor.putBoolean(key, false)
        }
        check(editor.commit()) {
            "Could not save Manul home mode."
        }
        val active = reconcile(context, preferences)
        if (active) {
            activate(context)
        } else {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            if (context is Activity && activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
                context.stopLockTask()
            }
            context.startActivity(stockHomeIntent())
        }
    }

    @Synchronized
    fun exitAll(context: Context, preferences: SharedPreferences) {
        check(preferences.edit()
            .putBoolean(SINGLE_KIOSK_ACTIVE, false)
            .putBoolean(MULTI_KIOSK_ACTIVE, false)
            .putBoolean(CONSOLE_ENABLED, false)
            .putBoolean("stage9_auto_relaunch_kiosk", false)
            .putBoolean("stage9_strict_kiosk", false)
            .putBoolean(HOME_EXIT_OVERRIDE, true)
            .remove(SCHEDULED_HOME_MODE)
            .commit()) { "Could not disable Manul Home modes." }
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (context is Activity && manager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
            try {
                context.stopLockTask()
            } catch (failure: SecurityException) {
                android.util.Log.e("ManulHome", "Could not stop legacy lock task", failure)
            } catch (failure: IllegalStateException) {
                android.util.Log.w("ManulHome", "Legacy lock task was already stopped", failure)
            }
        }
        reconcile(context, preferences)
        context.startActivity(stockHomeIntent())
    }

    private fun homeFilter() = IntentFilter(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
        addCategory(Intent.CATEGORY_DEFAULT)
    }

    fun isDefaultHome(context: Context): Boolean {
        val resolved = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        return resolved?.activityInfo?.packageName == context.packageName
    }

    /** Makes Manul the Home app (silently as Device Owner, otherwise via the system chooser) and opens it. */
    fun activate(context: Context) {
        val home = ComponentName(context, ManulHomeActivity::class.java)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isDeviceOwnerApp(context.packageName)) {
            val admin = manulAdminComponent(context)
            dpm.addPersistentPreferredActivity(admin, homeFilter(), home)
            context.startActivity(launcherIntent(context))
            return
        }
        if (isDefaultHome(context)) return
        val prompt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(Context.ROLE_SERVICE) as RoleManager
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME)) roles.createRequestRoleIntent(RoleManager.ROLE_HOME) else null
        } else null
        val intent = (prompt ?: Intent(Settings.ACTION_HOME_SETTINGS)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (fallback: ActivityNotFoundException) {
                throw IllegalStateException(
                    "Android does not provide a Home app selection screen; Manul cannot become the default launcher.",
                    fallback,
                )
            }
        }
    }

    fun reconcile(context: Context, preferences: SharedPreferences): Boolean {
        val active = isActive(preferences)
        check(context.createDeviceProtectedStorageContext().getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(BOOT_ACTIVE, active).commit()) { "Could not save boot Home state." }
        applyHomeState(context, active)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isDeviceOwnerApp(context.packageName)) {
            try {
                reconcileLockTaskPackages(context, preferences, dpm, manulAdminComponent(context), active)
            } catch (failure: RuntimeException) {
                // A stale Lock Task allowlist must not prevent the normal Home/exit path.
                // Keep the ownership snapshot for a later retry and record the failure.
                android.util.Log.e("ManulHome", "Could not reconcile Manul Lock Task package ownership.", failure)
                (context.applicationContext as? ManulApplication)?.recordLog(
                    "ERROR",
                    "שחזור רשימת Lock Task נכשל; נשמר מצב הבעלות לניסיון חוזר: ${failure.localizedMessage}",
                )
            }
        }
        if (!active) {
            context.sendBroadcast(Intent(ManulHomeActivity.ACTION_STOP_LOCK_TASK).setPackage(context.packageName))
        }
        return active
    }

    /**
     * Manul removes only the Lock Task package entries it added itself. Existing or
     * subsequently-added entries owned by Android/another administrator are preserved.
     * Ownership is persisted before calling DevicePolicyManager so a failed call can retry.
     */
    private fun reconcileLockTaskPackages(
        context: Context,
        preferences: SharedPreferences,
        dpm: DevicePolicyManager,
        admin: ComponentName,
        homeActive: Boolean,
    ) {
        val currentPackages = dpm.getLockTaskPackages(admin).toSet()
        val previouslyOwned = preferences.getStringSet(LOCK_TASK_OWNED_PACKAGES, emptySet())
            ?.toSet().orEmpty()
        val singleKioskActive = homeActive && isSingleMode(preferences)

        if (singleKioskActive) {
            val targetPackage = preferences.getString(SINGLE_KIOSK_TARGET, null).orEmpty()
            val requiredPackages = buildSet {
                add(context.packageName)
                if (targetPackage.isNotBlank()) add(targetPackage)
            }
            val (desiredPackages, ownedPackages) = planManulLockTaskEnable(
                currentPackages = currentPackages,
                previouslyOwnedPackages = previouslyOwned,
                requiredPackages = requiredPackages,
            )
            check(preferences.edit()
                .putStringSet(LOCK_TASK_OWNED_PACKAGES, ownedPackages)
                .commit()) { "Could not persist Manul Lock Task ownership before applying policy." }

            if (desiredPackages != currentPackages) {
                dpm.setLockTaskPackages(admin, desiredPackages.toTypedArray())
            }
            check(dpm.getLockTaskPackages(admin).toSet() == desiredPackages) {
                "Android did not apply Manul Lock Task package policy."
            }
        } else {
            val desiredPackages = planManulLockTaskDisable(currentPackages, previouslyOwned)
            if (desiredPackages != currentPackages) {
                dpm.setLockTaskPackages(admin, desiredPackages.toTypedArray())
            }
            check(dpm.getLockTaskPackages(admin).toSet() == desiredPackages) {
                "Android did not restore the Lock Task package list."
            }
            if (preferences.contains(LOCK_TASK_OWNED_PACKAGES)) {
                check(preferences.edit()
                    .remove(LOCK_TASK_OWNED_PACKAGES)
                    .commit()) { "Could not clear Manul Lock Task ownership state." }
            }
        }
    }

    fun reconcileLockedBoot(context: Context) {
        val state = context.createDeviceProtectedStorageContext().getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE)
        val home = ComponentName(context, ManulHomeActivity::class.java)
        val active = if (state.contains(BOOT_ACTIVE)) state.getBoolean(BOOT_ACTIVE, false) else
            context.packageManager.getComponentEnabledSetting(home) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        applyHomeState(context, active)
    }

    private fun applyHomeState(context: Context, active: Boolean) {
        val home = ComponentName(context, ManulHomeActivity::class.java)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val owner = dpm.isDeviceOwnerApp(context.packageName)
        if (!active && owner) {
            dpm.clearPackagePersistentPreferredActivities(manulAdminComponent(context), context.packageName)
            // Restore the Home app that was default before Manul took over, if remembered.
            val prefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE)
            val original = prefs.getString("original_home_component", null)
            if (!original.isNullOrBlank()) {
                val component = ComponentName.unflattenFromString(original)
                if (component != null && component.packageName != context.packageName) {
                    runCatching {
                        dpm.addPersistentPreferredActivity(manulAdminComponent(context), homeFilter(), component)
                    }
                }
                prefs.edit().remove("original_home_component").apply()
            }
        }
        context.packageManager.setComponentEnabledSetting(
            home,
            if (active) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        if (active && owner) {
            val prefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE)
            if (!prefs.contains("original_home_component")) {
                val current = context.packageManager.resolveActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    PackageManager.MATCH_DEFAULT_ONLY,
                )?.activityInfo
                val original = current?.let { ComponentName(it.packageName, it.name).flattenToString() }
                if (!original.isNullOrBlank() && current.packageName != context.packageName) {
                    prefs.edit().putString("original_home_component", original).commit()
                }
            }
            dpm.addPersistentPreferredActivity(manulAdminComponent(context), homeFilter(), home)
        }
    }

    fun isActive(preferences: SharedPreferences): Boolean = homeModeActive(
        preferences.getBoolean(SINGLE_KIOSK_ACTIVE, false),
        preferences.getBoolean(MULTI_KIOSK_ACTIVE, false),
        preferences.getBoolean(CONSOLE_ENABLED, false),
        preferences.getString(SCHEDULED_HOME_MODE, null),
    )

    fun isSingleMode(preferences: SharedPreferences): Boolean =
        when (preferences.getString(SCHEDULED_HOME_MODE, null)) {
            "SINGLE_KIOSK" -> true
            "MULTI_KIOSK", "CONSOLE" -> false
            else -> preferences.getBoolean(SINGLE_KIOSK_ACTIVE, false)
        }

    fun launcherIntent(context: Context): Intent =
        Intent(context, ManulHomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    fun stockHomeIntent(): Intent =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    internal fun homeModeActive(single: Boolean, multi: Boolean, console: Boolean, scheduled: String?): Boolean =
        single || multi || console || scheduled in setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE")

    internal fun scheduledHomeAfterExit(scheduled: String?, exitOverride: Boolean): String? =
        if (exitOverride && scheduled != null && scheduled != "NORMAL") null else scheduled
}
