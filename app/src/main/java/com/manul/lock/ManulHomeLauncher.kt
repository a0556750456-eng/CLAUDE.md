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

internal object ManulHomeLauncher {
    const val SINGLE_KIOSK_ACTIVE = "stage9_single_kiosk_active"
    const val MULTI_KIOSK_ACTIVE = "stage9_multi_kiosk_active"
    const val CONSOLE_ENABLED = "stage9_console_enabled"
    const val SINGLE_KIOSK_TARGET = "stage9_single_kiosk_target"
    const val SINGLE_KIOSK_WEBSITE = "stage9_single_kiosk_website"
    const val SINGLE_ORIENTATION = "stage9_single_orientation"
    const val SINGLE_KEEP_SCREEN_ON = "stage9_single_keep_screen_on"
    const val SCHEDULED_HOME_MODE = "stage10_scheduled_home_mode"
    const val HOME_EXIT_OVERRIDE = "stage9_home_exit_override"
    private const val BOOT_PREFS = "home_boot_state"
    private const val BOOT_ACTIVE = "active"
    private const val LOCK_TASK_ORIGINAL_PACKAGES = "stage9_lock_task_original_packages"
    private const val LOCK_TASK_OWNED_PACKAGES = "stage9_lock_task_owned_packages"
    private const val STATUS_BAR_DISABLED = "stage9_status_bar_disabled"
    private const val STATUS_BAR_ORIGINAL = "stage9_status_bar_original"
    private const val STATUS_BAR_OWNED = "stage9_status_bar_owned"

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
        if (active && isConsoleMode(preferences)) {
            GlobalLandscapePolicy.apply(context, preferences)
        } else {
            GlobalLandscapePolicy.restore(context, preferences)
        }
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isDeviceOwnerApp(context.packageName)) {
            val admin = manulAdminComponent(context)
            reconcileLockTaskPolicy(context, preferences, dpm, admin, active)
            reconcileStatusBarPolicy(preferences, dpm, admin, active)
        }
        if (!active) {
            context.sendBroadcast(Intent(ManulHomeActivity.ACTION_STOP_LOCK_TASK).setPackage(context.packageName))
        }
        return active
    }

    private fun reconcileLockTaskPolicy(
        context: Context,
        preferences: SharedPreferences,
        dpm: DevicePolicyManager,
        admin: ComponentName,
        homeActive: Boolean,
    ) {
        val singleKioskActive = homeActive && isSingleMode(preferences)
        val currentPackages = dpm.getLockTaskPackages(admin).toSet()
        if (singleKioskActive) {
            val originalPackages = preferences.getStringSet(LOCK_TASK_ORIGINAL_PACKAGES, null)
                ?.toSet() ?: currentPackages
            val previouslyOwned = preferences.getStringSet(LOCK_TASK_OWNED_PACKAGES, emptySet()).orEmpty()
            val target = preferences.getString(SINGLE_KIOSK_TARGET, null).orEmpty()
            val requiredPackages = buildSet {
                add(context.packageName)
                if (target.isNotBlank()) add(target)
            }
            val ownedPackages = requiredPackages - originalPackages
            val desiredPackages = (currentPackages - previouslyOwned) + requiredPackages
            val editor = preferences.edit()
                .putStringSet(LOCK_TASK_ORIGINAL_PACKAGES, originalPackages)
                .putStringSet(LOCK_TASK_OWNED_PACKAGES, ownedPackages)
            check(editor.commit()) { "Could not persist Lock Task ownership before applying policy." }
            if (desiredPackages != currentPackages) {
                dpm.setLockTaskPackages(admin, desiredPackages.toTypedArray())
            }
        } else {
            val ownedPackages = preferences.getStringSet(LOCK_TASK_OWNED_PACKAGES, emptySet()).orEmpty()
            val desiredPackages = currentPackages - ownedPackages
            if (desiredPackages != currentPackages) {
                dpm.setLockTaskPackages(admin, desiredPackages.toTypedArray())
            }
            if (preferences.contains(LOCK_TASK_ORIGINAL_PACKAGES) ||
                preferences.contains(LOCK_TASK_OWNED_PACKAGES)
            ) {
                check(preferences.edit()
                    .remove(LOCK_TASK_ORIGINAL_PACKAGES)
                    .remove(LOCK_TASK_OWNED_PACKAGES)
                    .commit()) { "Could not clear Manul Lock Task ownership state." }
            }
        }
    }

    private fun reconcileStatusBarPolicy(
        preferences: SharedPreferences,
        dpm: DevicePolicyManager,
        admin: ComponentName,
        homeActive: Boolean,
    ) {
        val shouldDisable = homeActive && preferences.getBoolean(STATUS_BAR_DISABLED, false)
        val currentlyDisabled = dpm.getStatusBarDisabled(admin)
        if (shouldDisable) {
            if (currentlyDisabled) return
            if (!preferences.getBoolean(STATUS_BAR_OWNED, false)) {
                check(preferences.edit()
                    .putBoolean(STATUS_BAR_ORIGINAL, currentlyDisabled)
                    .putBoolean(STATUS_BAR_OWNED, true)
                    .commit()) { "Could not persist status-bar policy ownership." }
            }
            dpm.setStatusBarDisabled(admin, true)
            check(dpm.getStatusBarDisabled(admin)) { "Android did not apply the status-bar policy." }
        } else if (preferences.getBoolean(STATUS_BAR_OWNED, false)) {
            val original = preferences.getBoolean(STATUS_BAR_ORIGINAL, false)
            if (currentlyDisabled != original) dpm.setStatusBarDisabled(admin, original)
            if (dpm.getStatusBarDisabled(admin) == original) {
                check(preferences.edit()
                    .remove(STATUS_BAR_ORIGINAL)
                    .remove(STATUS_BAR_OWNED)
                    .commit()) { "Could not clear status-bar policy ownership." }
            } else {
                throw IllegalStateException("Android did not restore the original status-bar policy.")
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
        }
        context.packageManager.setComponentEnabledSetting(
            home,
            if (active) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        if (active && owner) {
            dpm.addPersistentPreferredActivity(manulAdminComponent(context), homeFilter(), home)
        }
    }

    fun isActive(preferences: SharedPreferences): Boolean = homeModeActive(
        preferences.getBoolean(SINGLE_KIOSK_ACTIVE, false),
        preferences.getBoolean(MULTI_KIOSK_ACTIVE, false),
        preferences.getBoolean(CONSOLE_ENABLED, false),
        preferences.getString(SCHEDULED_HOME_MODE, null),
    )

    fun isConsoleMode(preferences: SharedPreferences): Boolean {
        val scheduled = preferences.getString(SCHEDULED_HOME_MODE, null)
        return if (scheduled != null) {
            scheduled == "CONSOLE"
        } else {
            preferences.getBoolean(CONSOLE_ENABLED, false)
        }
    }

    fun isSingleMode(preferences: SharedPreferences): Boolean {
        val scheduled = preferences.getString(SCHEDULED_HOME_MODE, null)
        return if (scheduled != null) {
            scheduled == "SINGLE_KIOSK"
        } else {
            preferences.getBoolean(SINGLE_KIOSK_ACTIVE, false)
        }
    }

    fun launcherIntent(context: Context): Intent =
        Intent(context, ManulHomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    fun stockHomeIntent(): Intent =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    internal fun homeModeActive(single: Boolean, multi: Boolean, console: Boolean, scheduled: String?): Boolean =
        if (scheduled != null) {
            scheduled in setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE")
        } else {
            single || multi || console
        }

    internal fun scheduledHomeAfterExit(scheduled: String?, exitOverride: Boolean): String? =
        if (exitOverride && scheduled != null && scheduled != "NORMAL") null else scheduled
}
