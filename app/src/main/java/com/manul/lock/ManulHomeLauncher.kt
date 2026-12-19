package com.manul.lock

import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.manul.lock.launcher.ManulHomeActivity
import com.manul.lock.security.PasswordManager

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
    // The scheduled window the exit override belongs to (its mode name).
    // A bare boolean also blocked the NEXT, different scheduled window
    // when windows ran back to back with no gap between them.
    const val HOME_EXIT_OVERRIDE_MODE = "stage9_home_exit_override_mode"
    // Snapshot taken before a Home-role request that Android may refuse.
    // While present the mode is "pending": it is only confirmed once
    // Manul really is the default Home app, otherwise it rolls back.
    private const val PENDING_HOME_SNAPSHOT = "stage9_pending_home_snapshot"
    // True only once the system dialog/settings was actually launched for
    // the pending request, so a later resume can safely confirm/roll back
    // instead of cancelling a background-enabled mode before its prompt.
    private const val PENDING_HOME_LAUNCHED = "stage9_pending_home_launched"
    private const val BOOT_PREFS = "home_boot_state"
    private const val BOOT_ACTIVE = "active"
    private const val ORIGINAL_HOME_COMPONENT = "original_home_component"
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
        if (enabled) {
            val passwordManager = PasswordManager(EncryptedPasswordStore(preferences))
            check(passwordManager.hasMasterPassword) {
                "יש להגדיר סיסמת מנהל לפני הפעלת לאונצ'ר או קיוסק, כדי שתמיד אפשר יהיה לצאת. / " +
                    "Set a master password before enabling a launcher or kiosk, so exit is always possible."
            }
            // Remember the normal Home app before Manul can replace it,
            // so leaving any kiosk/console mode returns there directly
            // instead of asking the user to choose a Home app again.
            rememberNormalHome(context)
        }
        val modeBefore = currentMode(preferences)
        // A manual choice replaces a scheduled overlay that is active right
        // now. Only then must automation be told not to re-impose that same
        // scheduled mode on its next refresh (HOME_EXIT_OVERRIDE). When no
        // schedule is active the override stays off, so a future scheduled
        // window still applies normally. Previously enabling a mode cleared
        // the override, so a scheduled single-app kiosk silently took over
        // again after the user had switched to another launcher.
        val scheduledBefore = preferences.getString(SCHEDULED_HOME_MODE, null)
        val scheduledWasActive =
            scheduledBefore in setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE")
        val snapshotBefore = homeSnapshot(preferences)
        val editor = preferences.edit()
        editor.remove(SCHEDULED_HOME_MODE)
        editor.putBoolean(HOME_EXIT_OVERRIDE, scheduledWasActive)
        if (scheduledWasActive) {
            editor.putString(HOME_EXIT_OVERRIDE_MODE, scheduledBefore)
        } else {
            editor.remove(HOME_EXIT_OVERRIDE_MODE)
        }
        // Enabling without Device Owner needs the system Home-role
        // dialog, which the user may refuse. Record the pre-change
        // snapshot as pending so a refusal rolls the mode back instead
        // of leaving a launcher "on" that never became Home.
        val needsHomeRole = enabled && !isDeviceOwner(context) && !isDefaultHome(context)
        if (needsHomeRole) {
            editor.putString(PENDING_HOME_SNAPSHOT, snapshotBefore)
            editor.remove(PENDING_HOME_LAUNCHED)
        } else {
            editor.remove(PENDING_HOME_SNAPSHOT)
            editor.remove(PENDING_HOME_LAUNCHED)
        }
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
            if (enabled || modeAfter != modeBefore) {
                try {
                    activate(context)
                } catch (failure: RuntimeException) {
                    // The Home request could not even be shown: roll the
                    // mode change back so Settings never claims a
                    // launcher is on when Android refused it.
                    restoreHomeSnapshot(preferences, snapshotBefore)
                    reconcile(context, preferences)
                    throw failure
                }
            }
        } else if (modeBefore != null) {
            stopLockTaskVerified(context)
            goHomeAfterExit(context)
        }
    }

    @Synchronized
    fun exitAll(context: Context, preferences: SharedPreferences) {
        // Only the active mode is turned off. Kiosk configuration such as
        // auto-relaunch is kept, so re-enabling a launcher restores it
        // exactly as it was. The scheduled-mode override is set only when a
        // scheduled mode is active now and would otherwise be re-imposed.
        val scheduledBefore = preferences.getString(SCHEDULED_HOME_MODE, null)
        val scheduledWasActive =
            scheduledBefore in setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE")
        val editor = preferences.edit()
            .putBoolean(SINGLE_KIOSK_ACTIVE, false)
            .putBoolean(MULTI_KIOSK_ACTIVE, false)
            .putBoolean(CONSOLE_ENABLED, false)
            .putBoolean(HOME_EXIT_OVERRIDE, scheduledWasActive)
            .remove(SCHEDULED_HOME_MODE)
            .remove(PENDING_HOME_SNAPSHOT)
            .remove(PENDING_HOME_LAUNCHED)
        if (scheduledWasActive) {
            editor.putString(HOME_EXIT_OVERRIDE_MODE, scheduledBefore)
        } else {
            editor.remove(HOME_EXIT_OVERRIDE_MODE)
        }
        check(editor.commit()) { "Could not disable Manul Home modes." }
        stopLockTaskVerified(context)
        reconcile(context, preferences)
        goHomeAfterExit(context)
    }

    /**
     * After turning every launcher off, go straight to the normal Home
     * app with no question in between. [stockHomeIntent] names that
     * launcher explicitly, so this also works while Manul is still the
     * default Home app (without Device Owner Android does not let an
     * app hand the role back silently, and a generic HOME intent would
     * resolve to Manul and ask the user to choose). Pressing Home
     * afterwards reaches ManulHomeActivity with no mode on, which
     * forwards to the same normal Home automatically.
     */
    fun goHomeAfterExit(context: Context) {
        context.startActivity(stockHomeIntent(context))
    }

    /**
     * The HOME activity must stay enabled even while no launcher mode
     * is on: a disabled HOME activity does not qualify for ROLE_HOME
     * and does not appear in Android's Home settings list, so the
     * user could never grant Manul the Home role -- enabling the
     * console then always rolled back with "not approved as Home"
     * and the setting was nowhere to be found. Mode-off is handled
     * inside ManulHomeActivity instead of by disabling the component.
     */
    fun ensureHomeComponentEnabled(context: Context) {
        val home = ComponentName(context, ManulHomeActivity::class.java)
        if (context.packageManager.getComponentEnabledSetting(home) !=
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        ) {
            context.packageManager.setComponentEnabledSetting(
                home,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }

    /**
     * Asks Android to make Manul the Home app: silently as Device
     * Owner, otherwise the system ROLE_HOME dialog (Android 10+,
     * launched for a result from the foreground Activity as the
     * RoleManager contract requires) or Home settings on older
     * versions. Returns true only when Manul is verified as the
     * default Home app already; false means the system screen was
     * shown and the user still has to approve there.
     */
    fun requestHomeRole(context: Context): Boolean {
        rememberNormalHome(context)
        ensureHomeComponentEnabled(context)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isDeviceOwnerApp(context.packageName)) {
            dpm.addPersistentPreferredActivity(
                manulAdminComponent(context), homeFilter(),
                ComponentName(context, ManulHomeActivity::class.java),
            )
            return isDefaultHome(context)
        }
        if (isDefaultHome(context)) return true
        val prompt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(Context.ROLE_SERVICE) as RoleManager
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME) &&
                !roles.isRoleHeld(RoleManager.ROLE_HOME)
            ) roles.createRequestRoleIntent(RoleManager.ROLE_HOME) else null
        } else null
        val intent = prompt ?: Intent(Settings.ACTION_HOME_SETTINGS)
        try {
            // Compose LocalContext can be a ContextWrapper around the
            // foreground Activity. Checking only `context is Activity`
            // then fell back to a plain NEW_TASK start, which is not a
            // valid RoleManager request: the dialog could silently do
            // nothing and the mode stayed on without Manul ever becoming
            // the default Home app (Home/Back returned to stock Home).
            val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                .filterIsInstance<Activity>()
                .firstOrNull()
            if (activity != null) {
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, REQUEST_HOME_ROLE)
            } else {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (fallback: ActivityNotFoundException) {
                throw IllegalStateException(
                    "Android does not provide a Home app selection screen; Manul cannot become the default launcher.",
                    fallback,
                )
            }
        }
        // The system screen really was shown for a pending mode change:
        // the next resume may confirm it or roll it back on refusal.
        (context.applicationContext as? ManulApplication)?.securePreferences?.let { preferences ->
            if (preferences.contains(PENDING_HOME_SNAPSHOT)) {
                preferences.edit().putBoolean(PENDING_HOME_LAUNCHED, true).commit()
            }
        }
        return false
    }

    private const val REQUEST_HOME_ROLE = 0x4D48

    private fun homeFilter() = IntentFilter(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
        addCategory(Intent.CATEGORY_DEFAULT)
    }

    fun isDefaultHome(context: Context): Boolean {
        // ROLE_HOME is authoritative on Android 10+; the resolved HOME
        // activity covers Device Owner persistent-preferred setups and
        // older versions. Either one means Home really returns to Manul.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager
            if (roles?.isRoleHeld(RoleManager.ROLE_HOME) == true) return true
        }
        val resolved = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        return resolved?.activityInfo?.packageName == context.packageName
    }

    private fun isDeviceOwner(context: Context): Boolean =
        (context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
            .isDeviceOwnerApp(context.packageName)

    /**
     * Makes Manul the Home app (silently as Device Owner, otherwise via
     * the system chooser) and opens it. Returns true only when Manul is
     * verified as the default Home app; false means the system role
     * dialog / Home settings were shown and the change is still pending
     * the user's decision (see [resolvePendingHome]).
     */
    fun activate(context: Context): Boolean {
        ensureHomeComponentEnabled(context)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isDeviceOwnerApp(context.packageName)) {
            requestHomeRole(context)
            context.startActivity(launcherIntent(context))
            return isDefaultHome(context)
        }
        if (isDefaultHome(context)) {
            // Already the default Home app: enabling a mode must still open
            // that launcher, not silently do nothing.
            context.startActivity(launcherIntent(context))
            return true
        }
        // Without Device Owner Android never lets an app silently take the
        // Home role: the user must approve the system role dialog (Q+) or
        // pick Manul in Home settings (older). Pending until they decide
        // (see [resolvePendingHome]).
        return requestHomeRole(context)
    }

    private fun homeSnapshot(preferences: SharedPreferences): String = listOf(
        preferences.getBoolean(SINGLE_KIOSK_ACTIVE, false),
        preferences.getBoolean(MULTI_KIOSK_ACTIVE, false),
        preferences.getBoolean(CONSOLE_ENABLED, false),
    ).joinToString(",") { if (it) "1" else "0" } +
        "|" + preferences.getString(SCHEDULED_HOME_MODE, null).orEmpty() +
        "|" + if (preferences.getBoolean(HOME_EXIT_OVERRIDE, false)) "1" else "0" +
        "|" + preferences.getString(HOME_EXIT_OVERRIDE_MODE, null).orEmpty()

    private fun restoreHomeSnapshot(preferences: SharedPreferences, snapshot: String) {
        val parts = snapshot.split("|")
        val flags = parts.getOrNull(0)?.split(",").orEmpty()
        val editor = preferences.edit()
            .putBoolean(SINGLE_KIOSK_ACTIVE, flags.getOrNull(0) == "1")
            .putBoolean(MULTI_KIOSK_ACTIVE, flags.getOrNull(1) == "1")
            .putBoolean(CONSOLE_ENABLED, flags.getOrNull(2) == "1")
            .putBoolean(HOME_EXIT_OVERRIDE, parts.getOrNull(2) == "1")
            .remove(PENDING_HOME_SNAPSHOT)
            .remove(PENDING_HOME_LAUNCHED)
        val scheduled = parts.getOrNull(1).orEmpty()
        if (scheduled.isBlank()) editor.remove(SCHEDULED_HOME_MODE)
        else editor.putString(SCHEDULED_HOME_MODE, scheduled)
        val overrideMode = parts.getOrNull(3).orEmpty()
        if (overrideMode.isBlank()) editor.remove(HOME_EXIT_OVERRIDE_MODE)
        else editor.putString(HOME_EXIT_OVERRIDE_MODE, overrideMode)
        check(editor.commit()) { "Could not roll back the Manul Home mode change." }
    }

    fun hasPendingHome(preferences: SharedPreferences): Boolean =
        preferences.contains(PENDING_HOME_SNAPSHOT)

    fun hasLaunchedPendingHome(preferences: SharedPreferences): Boolean =
        hasPendingHome(preferences) && preferences.getBoolean(PENDING_HOME_LAUNCHED, false)

    /**
     * Settles a pending Home-role request after the user returns from
     * the system dialog. Returns true when a refusal was rolled back.
     * Callers must invoke this only after the dialog had a chance to
     * show (e.g. on the next ON_RESUME), never immediately after
     * [setMode], or the still-undecided request would roll back.
     */
    @Synchronized
    fun resolvePendingHome(context: Context, preferences: SharedPreferences): Boolean {
        val snapshot = preferences.getString(PENDING_HOME_SNAPSHOT, null) ?: return false
        if (isDefaultHome(context)) {
            check(preferences.edit().remove(PENDING_HOME_SNAPSHOT).remove(PENDING_HOME_LAUNCHED).commit()) {
                "Could not confirm the Manul Home role."
            }
            reconcile(context, preferences)
            if (isActive(preferences)) activate(context)
            return false
        }
        restoreHomeSnapshot(preferences, snapshot)
        reconcile(context, preferences)
        return true
    }

    /**
     * Starts Lock Task and verifies Android really entered it. Screen
     * pinning without an allowlist shows a system confirmation first,
     * so a false result there means "not confirmed yet", not success.
     */
    fun startLockTaskVerified(activity: Activity): Boolean {
        val manager = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (manager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) return true
        return try {
            activity.startLockTask()
            manager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        } catch (failure: SecurityException) {
            android.util.Log.e("ManulHome", "Could not start lock task", failure)
            false
        } catch (failure: IllegalStateException) {
            android.util.Log.e("ManulHome", "Could not start lock task", failure)
            false
        }
    }

    /** Stops Lock Task if running; true when verified stopped (or never on). */
    fun stopLockTaskVerified(context: Context): Boolean {
        if (context !is Activity) return true
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (manager.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) return true
        return try {
            context.stopLockTask()
            manager.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE
        } catch (failure: SecurityException) {
            android.util.Log.e("ManulHome", "Could not stop lock task", failure)
            false
        } catch (failure: IllegalStateException) {
            android.util.Log.w("ManulHome", "Lock task was already stopped", failure)
            manager.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE
        }
    }

    fun reconcile(context: Context, preferences: SharedPreferences): Boolean {
        normalizeManualModeFlags(preferences)
        val active = isActive(preferences)
        check(context.createDeviceProtectedStorageContext().getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(BOOT_ACTIVE, active).commit()) { "Could not save boot Home state." }
        applyHomeState(context, active)
        // Launcher settings are a separate profile: entering a mode
        // applies its overrides, leaving every mode restores the
        // regular settings (see LauncherSettingsProfile).
        LauncherSettingsProfile.applyForMode(context, preferences, active)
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
            SingleKioskOverlayService.stop(context)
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
            val original = prefs.getString(ORIGINAL_HOME_COMPONENT, null)
            if (!original.isNullOrBlank()) {
                val component = ComponentName.unflattenFromString(original)
                var restored = false
                if (component != null && component.packageName != context.packageName) {
                    restored = runCatching {
                        dpm.addPersistentPreferredActivity(manulAdminComponent(context), homeFilter(), component)
                        // Verify Android really resolved Home back to the
                        // original app before dropping the only record of
                        // it; a failed restore keeps the record for retry.
                        context.packageManager.resolveActivity(
                            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                            PackageManager.MATCH_DEFAULT_ONLY,
                        )?.activityInfo?.packageName == component.packageName
                    }.getOrDefault(false)
                }
                if (restored || component == null) {
                    prefs.edit().remove(ORIGINAL_HOME_COMPONENT).commit()
                } else {
                    android.util.Log.e(
                        "ManulHome",
                        "Original Home app was not restored yet; keeping its record for retry.",
                    )
                }
            }
        }
        // Never disable the HOME component (see
        // ensureHomeComponentEnabled): disabled, Manul cannot be
        // granted the Home role or found in Home settings at all.
        ensureHomeComponentEnabled(context)
        if (active) {
            // For every ownership level, not only Device Owner: exit
            // needs to know which normal Home to return to.
            rememberNormalHome(context)
            if (owner) {
                dpm.addPersistentPreferredActivity(manulAdminComponent(context), homeFilter(), home)
            }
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

    private fun bootPrefs(context: Context): SharedPreferences =
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE)

    private fun isUsableNormalHome(context: Context, component: ComponentName?): Boolean {
        if (component == null || component.packageName == context.packageName) return false
        if (component.packageName == "com.android.settings") return false
        if (component.className.contains("FallbackHome", ignoreCase = true)) return false
        return runCatching {
            val info = context.packageManager.getActivityInfo(component, 0)
            info.enabled && info.applicationInfo.enabled
        }.getOrDefault(false)
    }

    /**
     * Records the Home app that is default while Manul is not, so exit
     * can return to exactly that normal launcher. Called before a mode
     * is enabled / the Home role is requested; a later change of the
     * normal launcher is picked up the next time Manul is not default.
     */
    fun rememberNormalHome(context: Context) {
        val current = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo ?: return
        val component = ComponentName(current.packageName, current.name)
        if (!isUsableNormalHome(context, component)) return
        bootPrefs(context).edit()
            .putString(ORIGINAL_HOME_COMPONENT, component.flattenToString())
            .commit()
    }

    /**
     * The normal (non-Manul) Home component to return to: the launcher
     * remembered from before Manul took over, otherwise the best other
     * HOME activity (system launcher preferred). Null only when the
     * device has no other Home app at all.
     */
    fun normalHomeComponent(context: Context): ComponentName? {
        val remembered = bootPrefs(context)
            .getString(ORIGINAL_HOME_COMPONENT, null)
            ?.let { ComponentName.unflattenFromString(it) }
        if (isUsableNormalHome(context, remembered)) return remembered
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager
            .queryIntentActivities(homeIntent, PackageManager.MATCH_ALL)
            .mapNotNull { resolved ->
                val info = resolved.activityInfo ?: return@mapNotNull null
                val component = ComponentName(info.packageName, info.name)
                if (!isUsableNormalHome(context, component)) return@mapNotNull null
                val system = info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
                val launcherNamed = info.packageName.contains("launcher", ignoreCase = true) ||
                    info.name.contains("launcher", ignoreCase = true)
                Triple(component, system, launcherNamed) to resolved.priority
            }
            .sortedWith(
                compareByDescending<Pair<Triple<ComponentName, Boolean, Boolean>, Int>> { it.first.second }
                    .thenByDescending { it.first.third }
                    .thenByDescending { it.second },
            )
            .firstOrNull()?.first?.first
    }

    /**
     * Intent for the normal Home app, naming its component explicitly
     * so Android opens it directly instead of resolving HOME back to
     * Manul or showing a chooser question on kiosk exit.
     */
    fun stockHomeIntent(context: Context): Intent =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .apply { normalHomeComponent(context)?.let { component = it } }

    internal fun homeModeActive(single: Boolean, multi: Boolean, console: Boolean, scheduled: String?): Boolean =
        single || multi || console || scheduled in setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE")

    internal fun scheduledHomeAfterExit(scheduled: String?, exitOverride: Boolean): String? =
        if (exitOverride && scheduled != null && scheduled != "NORMAL") null else scheduled

    /**
     * The exit override belongs to one scheduled window (identified by
     * its mode). A different scheduled mode is a new window and applies
     * normally instead of inheriting the previous window's override.
     */
    internal fun scheduledHomeAfterExit(
        scheduled: String?,
        exitOverride: Boolean,
        overrideMode: String?,
    ): String? = if (exitOverride && scheduled != null && scheduled != "NORMAL" &&
        (overrideMode.isNullOrBlank() || overrideMode == scheduled)
    ) null else scheduled
}
