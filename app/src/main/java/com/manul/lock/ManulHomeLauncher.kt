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
        val modeBefore = currentMode(preferences)
        // A manual choice replaces a scheduled overlay that is active right
        // now. Only then must automation be told not to re-impose that same
        // scheduled mode on its next refresh (HOME_EXIT_OVERRIDE). When no
        // schedule is active the override stays off, so a future scheduled
        // window still applies normally. Previously enabling a mode cleared
        // the override, so a scheduled single-app kiosk silently took over
        // again after the user had switched to another launcher.
        val scheduledWasActive =
            preferences.getString(SCHEDULED_HOME_MODE, null) in
                setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE")
        val editor = preferences.edit()
        editor.remove(SCHEDULED_HOME_MODE)
        editor.putBoolean(HOME_EXIT_OVERRIDE, scheduledWasActive)
        if (enabled) {
            // Exactly one manual mode at a time: enabling one launcher turns
            // the other two off in the same commit.
            listOf(SINGLE_KIOSK_ACTIVE, MULTI_KIOSK_ACTIVE, CONSOLE_ENABLED)
                .forEach { editor.putBoolean(it, it == key) }
        } else {
            editor.putBoolean(key, false)
        }
        check(editor.commit()) {
            "Could not save Manul home mode."
        }
        val active = reconcile(context, preferences)
        val modeAfter = currentMode(preferences)
        if (active) {
            // An explicit start always brings that launcher forward (also
            // when re-starting single-app mode with a different app).
            // Turning off a mode that a scheduled overlay was covering
            // falls back to the manual mode underneath instead of leaving
            // every launcher; turning off an inactive mode changes nothing
            // on screen.
            if (enabled || modeAfter != modeBefore) activate(context)
        } else if (modeBefore != null) {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            if (context is Activity && activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
                context.stopLockTask()
            }
            context.startActivity(stockHomeIntent())
        }
    }

    @Synchronized
    fun exitAll(context: Context, preferences: SharedPreferences) {
        // Only the active mode is turned off. Kiosk configuration such as
        // auto-relaunch is kept, so re-enabling a launcher restores it
        // exactly as it was. The scheduled-mode override is set only when a
        // scheduled mode is active now and would otherwise be re-imposed.
        val scheduledWasActive =
            preferences.getString(SCHEDULED_HOME_MODE, null) in
                setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE")
        check(preferences.edit()
            .putBoolean(SINGLE_KIOSK_ACTIVE, false)
            .putBoolean(MULTI_KIOSK_ACTIVE, false)
            .putBoolean(CONSOLE_ENABLED, false)
            .putBoolean(HOME_EXIT_OVERRIDE, scheduledWasActive)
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
        normalizeManualModeFlags(preferences)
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
        if (currentMode(preferences) != MODE_SINGLE) {
            // Leaving single-app mode for the console/minimal launcher must
            // release any Lock Task pinning too, not only a full exit;
            // otherwise the other launchers stay trapped on the kiosk app.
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

    const val MODE_SINGLE = "single"
    const val MODE_MULTI = "multi_home"
    const val MODE_CONSOLE = "console"

    /**
     * The one resolved Home mode, or null when no Manul launcher is active.
     * A scheduled mode overlays the manual mode underneath it; the manual
     * flags themselves are mutually exclusive (see [setMode] and
     * [normalizeManualModeFlags]). There is deliberately no default mode:
     * falling back to the console hid which launcher was really active and
     * made every entry point open the same screen.
     */
    fun currentMode(preferences: SharedPreferences): String? = resolveHomeMode(
        preferences.getBoolean(SINGLE_KIOSK_ACTIVE, false),
        preferences.getBoolean(MULTI_KIOSK_ACTIVE, false),
        preferences.getBoolean(CONSOLE_ENABLED, false),
        preferences.getString(SCHEDULED_HOME_MODE, null),
    )

    internal fun resolveHomeMode(
        single: Boolean,
        multi: Boolean,
        console: Boolean,
        scheduled: String?,
    ): String? = when (scheduled) {
        "SINGLE_KIOSK" -> MODE_SINGLE
        "MULTI_KIOSK" -> MODE_MULTI
        "CONSOLE" -> MODE_CONSOLE
        else -> when {
            single -> MODE_SINGLE
            multi -> MODE_MULTI
            console -> MODE_CONSOLE
            else -> null
        }
    }

    /**
     * Repairs state written before the modes were mutually exclusive (or
     * restored from a backup): if several manual flags are on, keep only
     * the one that used to win and turn the rest off, so the switches in
     * Settings and the launcher that actually opens always agree.
     */
    private fun normalizeManualModeFlags(preferences: SharedPreferences) {
        val enabledKeys = listOf(SINGLE_KIOSK_ACTIVE, MULTI_KIOSK_ACTIVE, CONSOLE_ENABLED)
            .filter { preferences.getBoolean(it, false) }
        if (enabledKeys.size <= 1) return
        val editor = preferences.edit()
        enabledKeys.drop(1).forEach { editor.putBoolean(it, false) }
        check(editor.commit()) { "Could not normalize Manul home modes." }
    }

    fun isActive(preferences: SharedPreferences): Boolean = currentMode(preferences) != null

    fun isSingleMode(preferences: SharedPreferences): Boolean =
        currentMode(preferences) == MODE_SINGLE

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
