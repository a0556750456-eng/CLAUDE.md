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
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import androidx.core.app.NotificationCompat
import android.os.Build
import android.os.UserManager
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
    const val REGULAR_LAUNCHER_ACTIVE = "stage9_regular_launcher_active"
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
    private const val PENDING_HOME_MODE = "stage9_pending_home_mode"
    private const val BOOT_PREFS = "home_boot_state"
    private const val BOOT_ACTIVE = "active"
    private const val BOOT_MODE = "mode"
    private const val BOOT_MANUAL_MODE = "manual_mode"
    private const val BOOT_VALID_UNTIL = "valid_until"
    private const val BOOT_HEBREW = "hebrew"
    // Owner-enforcement ledger (device-protected, direct-boot safe):
    // true only when the launcher mode itself added the restriction /
    // uninstall block, so a legal exit releases exactly those and never
    // a protection another Manul switch or administrator owns.
    private const val ENFORCED_APPS_CONTROL = "launcher_enforced_apps_control"
    private const val ENFORCED_UNINSTALL_BLOCK = "launcher_enforced_uninstall_block"
    private const val HOME_PROMPT_NOTIFICATION_ID = 0x484F4D45
    private const val HOME_PROMPT_CHANNEL_ID = "manul_home_selection"
    private const val ORIGINAL_HOME_COMPONENT = "original_home_component"
    private const val SEPARATE_HOME_DESIRED = "separate_home_desired"
    // Boot-safe mirror of the regular-launcher switch only. The regular
    // switch and the separate Home app's own desired flag are two
    // independent switches for the same Home surface: either one on
    // keeps Manul Home underneath the internal modes, and turning one
    // off never cancels the other. Original Home returns only when
    // both are off and no internal/scheduled layer is on.
    private const val BOOT_REGULAR_DESIRED = "regular_home_desired"
    // Set when the user explicitly turned the last Home layer off but
    // Android still needs a manual Home choice (no ownership). While
    // pending, reconcile must not re-adopt Manul Home as a "manual
    // choice" and undo the explicit off.
    private const val HOME_RESTORE_PENDING = "home_restore_pending"
    const val SEPARATE_HOME_PACKAGE = "com.manul.home"
    private const val LOCK_TASK_OWNED_PACKAGES = "stage9_lock_task_owned_packages"
    // Manual modes are independent switches, not one exclusive choice:
    // enabling one never turns another (or the regular launcher) off.
    // This stack records enable order; the last still-enabled manual
    // mode is foreground, and turning it off returns to the mode
    // underneath instead of cancelling it.
    private const val MANUAL_MODE_STACK = "stage9_manual_mode_stack"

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
        // Layer model (one owner, no competition): a scheduled mode is
        // a layer ABOVE the manual modes, manual modes stack in enable
        // order, and the regular/separate Home layer sits underneath
        // all of them. Toggling a manual switch therefore never
        // touches the scheduled layer or its exit override: enabling
        // a manual mode during a scheduled window puts it underneath
        // (it takes over when the window ends), and turning a manual
        // mode off during a window leaves the scheduled foreground
        // exactly as it was. The one exception is turning off a mode
        // whose manual switch is already off while that same mode is
        // running from time management: that is an explicit exit of
        // the scheduled layer itself, so only that window is
        // overridden and whatever is underneath returns.
        val scheduledBefore = preferences.getString(SCHEDULED_HOME_MODE, null)
        val scheduledNameForKey = when (key) {
            SINGLE_KIOSK_ACTIVE -> "SINGLE_KIOSK"
            MULTI_KIOSK_ACTIVE -> "MULTI_KIOSK"
            else -> "CONSOLE"
        }
        if (!enabled && !preferences.getBoolean(key, false) &&
            scheduledBefore == scheduledNameForKey
        ) {
            exitScheduledLayer(context, preferences)
            return
        }
        val snapshotBefore = homeSnapshot(preferences)
        // Manual/remote enable without a verified default Home must not
        // turn the mode flag on first: that was the half-on kiosk that
        // Home/Back escaped from to the stock launcher. Save only the
        // desired mode, request ROLE_HOME from the foreground (or open
        // Manul's gate screen), and activate after approval. Owner
        // silent persistent-Home is tried first and verified strictly.
        if (enabled && !isDefaultHome(context) &&
            !(isOwner(context) && applyOwnerHomeState(context, active = true))
        ) {
            check(
                preferences.edit()
                    .putString(PENDING_HOME_SNAPSHOT, snapshotBefore)
                    .putString(PENDING_HOME_MODE, key)
                    .remove(PENDING_HOME_LAUNCHED)
                    .commit(),
            ) { "Could not save the pending Manul Home request." }
            try {
                if (requestHomeRole(context)) {
                    resolvePendingHome(context, preferences)
                }
            } catch (failure: RuntimeException) {
                preferences.edit()
                    .remove(PENDING_HOME_SNAPSHOT)
                    .remove(PENDING_HOME_MODE)
                    .remove(PENDING_HOME_LAUNCHED)
                    .commit()
                throw failure
            }
            return
        }
        val editor = preferences.edit()
        // Enabling without Device Owner needs the system Home-role
        // dialog, which the user may refuse. Record the pre-change
        // snapshot as pending so a refusal rolls the mode back instead
        // of leaving a launcher "on" that never became Home.
        val needsHomeRole = enabled && !isDefaultHome(context)
        if (needsHomeRole) {
            editor.putString(PENDING_HOME_SNAPSHOT, snapshotBefore)
            editor.putString(PENDING_HOME_MODE, key)
            editor.remove(PENDING_HOME_LAUNCHED)
        } else {
            editor.remove(PENDING_HOME_SNAPSHOT)
            editor.remove(PENDING_HOME_LAUNCHED)
            editor.remove(PENDING_HOME_MODE)
        }
        // Each mode is separate: enabling this one leaves the other
        // manual modes and the regular launcher exactly as they are.
        // It becomes foreground (top of stack); turning it off later
        // returns to whatever is underneath.
        editor.putBoolean(key, enabled)
        val stack = manualModeStack(preferences).toMutableList()
        stack.remove(key)
        if (enabled) stack.add(key)
        editor.putString(MANUAL_MODE_STACK, stack.joinToString(","))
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
            if ((enabled && preferences.getString(SCHEDULED_HOME_MODE, null) == null) ||
                modeAfter != modeBefore
            ) {
                try {
                    activate(context)
                    if (isDefaultHome(context) && hasPendingHome(preferences)) {
                        resolvePendingHome(context, preferences)
                    }
                } catch (failure: RuntimeException) {
                    // The Home request could not even be shown: roll the
                    // mode change back so Settings never claims a
                    // launcher is on when Android refused it.
                    restoreHomeSnapshot(preferences, snapshotBefore, key)
                    reconcile(context, preferences)
                    throw failure
                }
            }
        } else if (modeBefore != null) {
            stopLockTaskVerified(context)
            if (!applyRegularHomeIfDesired(context, preferences)) {
                goHomeAfterExit(context, preferences)
            }
        }
    }

    /**
     * Safe admin exit of the FOREGROUND layer only. A scheduled
     * foreground is overridden for its own window and the manual
     * mode underneath returns; a manual foreground turns only itself
     * off and the next manual mode (or the regular/separate Home, or
     * the original Home) returns. No other switch is cancelled.
     * Turning everything off at once exists only in full restore.
     */
    @Synchronized
    fun exitForeground(context: Context, preferences: SharedPreferences) {
        val scheduled = preferences.getString(SCHEDULED_HOME_MODE, null)
        if (scheduled in setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE")) {
            exitScheduledLayer(context, preferences)
            return
        }
        val topManual = manualModeStack(preferences).lastOrNull {
            preferences.getBoolean(it, false)
        } ?: listOf(SINGLE_KIOSK_ACTIVE, MULTI_KIOSK_ACTIVE, CONSOLE_ENABLED)
            .firstOrNull { preferences.getBoolean(it, false) }
        if (topManual != null) {
            setMode(context, preferences, topManual, false)
            return
        }
        // No internal layer: the regular/separate Home (or original)
        // is already the foreground; just align Home with the switches.
        reconcile(context, preferences)
        if (!applyRegularHomeIfDesired(context, preferences)) {
            goHomeAfterExit(context, preferences)
        }
    }

    /** Exits only the scheduled layer; layers underneath return. */
    @Synchronized
    private fun exitScheduledLayer(context: Context, preferences: SharedPreferences) {
        val scheduledBefore = preferences.getString(SCHEDULED_HOME_MODE, null)
        check(
            preferences.edit()
                .putBoolean(HOME_EXIT_OVERRIDE, true)
                .putString(HOME_EXIT_OVERRIDE_MODE, scheduledBefore)
                .remove(SCHEDULED_HOME_MODE)
                .remove(PENDING_HOME_SNAPSHOT)
                .remove(PENDING_HOME_LAUNCHED)
                .remove(PENDING_HOME_MODE)
                .commit(),
        ) { "Could not exit the scheduled Home mode." }
        val active = reconcile(context, preferences)
        if (active) {
            // Manual mode underneath is foreground again.
            activate(context)
        } else {
            stopLockTaskVerified(context)
            if (!applyRegularHomeIfDesired(context, preferences)) {
                goHomeAfterExit(context, preferences)
            }
        }
    }

    /**
     * Full-restore only: every launcher layer off at once, including
     * the regular switch and the separate Home desired flag, so
     * reconcile restores the original Home and asserts nothing back.
     * Never used by a normal exit or switch.
     */
    @Synchronized
    fun clearAllLauncherLayers(context: Context, preferences: SharedPreferences) {
        check(
            preferences.edit()
                .putBoolean(SINGLE_KIOSK_ACTIVE, false)
                .putBoolean(MULTI_KIOSK_ACTIVE, false)
                .putBoolean(CONSOLE_ENABLED, false)
                .putBoolean(REGULAR_LAUNCHER_ACTIVE, false)
                .putBoolean(HOME_EXIT_OVERRIDE, false)
                .remove(HOME_EXIT_OVERRIDE_MODE)
                .remove(SCHEDULED_HOME_MODE)
                .remove(MANUAL_MODE_STACK)
                .remove(PENDING_HOME_SNAPSHOT)
                .remove(PENDING_HOME_LAUNCHED)
                .remove(PENDING_HOME_MODE)
                .putBoolean("stage9_status_bar_disabled", false)
                .commit(),
        ) { "Could not clear Manul Home modes." }
        bootPrefs(context).edit()
            .remove(SEPARATE_HOME_DESIRED)
            .remove(BOOT_REGULAR_DESIRED)
            .putBoolean(HOME_RESTORE_PENDING, true)
            .commit()
        cacheBootState(context, preferences)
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
    fun goHomeAfterExit(
        context: Context,
        preferences: SharedPreferences? = null,
    ): Boolean {
        // Original Home only when every layer is off: if the regular
        // or separate Home layer is still on underneath, it returns
        // instead of the vendor launcher.
        if (preferences != null && !isActive(preferences) &&
            applyRegularHomeIfDesired(context, preferences)
        ) {
            return true
        }
        if (preferences == null && separateHomeDesired(context) &&
            currentHomePackage(context) == SEPARATE_HOME_PACKAGE
        ) {
            return true
        }
        // Owner: restore the remembered normal Home silently and verify.
        // No owner but Manul is still default: Android cannot hand the role
        // back silently, so open the exact Home selection screen now
        // instead of quietly leaving Manul as the default.
        if (isDefaultHome(context) && !openNormalHomeSelection(context)) {
            return false
        }
        context.startActivity(stockHomeIntent(context))
        return true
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
        if (isDefaultHome(context)) {
            cancelHomeSelectionPrompt(context)
            return true
        }
        // Device/Profile Owner: set persistent preferred HOME silently
        // and verify it. Never show a Home chooser to an owner device;
        // if Android rejects the policy, report pending/failure so the
        // caller keeps the gate instead of asking the user to pick.
        if (isOwner(context)) {
            val applied = applyOwnerHomeState(context, active = true)
            if (applied) cancelHomeSelectionPrompt(context)
            return applied
        }
        // Without ownership on Android 10+, ask only for Manul's own
        // ROLE_HOME approval. Never fall back to the general Home-app
        // chooser: the user tapped a Manul launcher, so the only system
        // question allowed is approving Manul itself. If Manul already
        // holds the role, isDefaultHome() above returned true and no
        // request is shown again.
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(Context.ROLE_SERVICE) as RoleManager
            if (!roles.isRoleAvailable(RoleManager.ROLE_HOME)) {
                throw IllegalStateException(
                    "Android does not provide the Home role on this device; Manul cannot become the default launcher.",
                )
            }
            if (roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                cancelHomeSelectionPrompt(context)
                return true
            }
            roles.createRequestRoleIntent(RoleManager.ROLE_HOME)
        } else {
            // Android 8/9 has no ROLE_HOME request API at all; the
            // system Home settings screen is the only way an ordinary
            // app can become default there.
            Intent(Settings.ACTION_HOME_SETTINGS)
        }
        val activity = foregroundActivity(context)
        if (activity == null) {
            // A ROLE_HOME request is only valid for-result from a foreground
            // Activity. Starting it with NEW_TASK from a schedule/remote/boot
            // context can silently do nothing, which is exactly how a mode
            // stayed on while Home still went to the stock launcher. Open
            // Manul Home instead; its foreground ensureDefaultHome() issues
            // the valid request and shows a persistent notice on refusal.
            context.startActivity(launcherIntent(context))
            return false
        }
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQUEST_HOME_ROLE)
        } catch (failure: ActivityNotFoundException) {
            // Do not fall back to the general Home chooser on Android
            // 10+: that asks the user to pick a launcher again instead
            // of approving Manul directly.
            throw IllegalStateException(
                "Android could not show Manul's Home approval; Manul cannot become the default launcher yet.",
                failure,
            )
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

    private fun foregroundActivity(context: Context): Activity? =
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()

    fun isOwner(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        return dpm.isDeviceOwnerApp(context.packageName) ||
            dpm.isProfileOwnerApp(context.packageName)
    }

    /**
     * Opens the exact Android Home-app selection screen. Used when a mode
     * is turned off without ownership: Android does not let an ordinary app
     * hand the Home role back silently, so leaving Manul as default while
     * merely opening the stock launcher would be a silent half-exit.
     * Returns true only when Manul is verified not to be Home any more.
     */
    fun openNormalHomeSelection(context: Context): Boolean {
        ensureHomeComponentEnabled(context)
        if (!isDefaultHome(context)) {
            cancelHomeSelectionPrompt(context)
            return true
        }
        if (isOwner(context) && applyOwnerHomeState(context, active = false)) {
            cancelHomeSelectionPrompt(context)
            return true
        }
        val intent = Intent(Settings.ACTION_HOME_SETTINGS)
        val activity = foregroundActivity(context)
        try {
            if (activity != null) {
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, REQUEST_HOME_ROLE)
            } else {
                // Background transitions (schedule end / remote off / boot)
                // may be blocked by Android background-start rules. Try the
                // direct start and also post a full-screen prompt whose tap
                // opens the same exact settings screen, so the leftover
                // default is never silent.
                postHomeSelectionPrompt(context)
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } catch (_: ActivityNotFoundException) {
            postHomeSelectionPrompt(context)
            throw IllegalStateException(
                "Android does not provide a Home app selection screen; choose another Home app in Android Settings.",
            )
        } catch (_: SecurityException) {
            postHomeSelectionPrompt(context)
        }
        return false
    }

    private fun postHomeSelectionPrompt(context: Context) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        HOME_PROMPT_CHANNEL_ID,
                        "בחירת מסך בית",
                        NotificationManager.IMPORTANCE_HIGH,
                    ).apply { description = "בחירת מסך הבית הרגיל אחרי כיבוי לאונצ'ר מנעול" },
                )
            }
            val pending = PendingIntent.getActivity(
                context,
                HOME_PROMPT_NOTIFICATION_ID,
                Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, HOME_PROMPT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_manul)
                .setContentTitle("מנעול")
                .setContentText("בחרו את מסך הבית הרגיל כדי לסיים את כיבוי הלאונצ'ר.")
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setFullScreenIntent(pending, true)
                .build()
            manager.notify(HOME_PROMPT_NOTIFICATION_ID, notification)
        }
    }

    private fun cancelHomeSelectionPrompt(context: Context) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(HOME_PROMPT_NOTIFICATION_ID)
        }
    }

    private const val REQUEST_HOME_ROLE = 0x4D48

    private fun homeFilter() = IntentFilter(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
        addCategory(Intent.CATEGORY_DEFAULT)
    }

    fun isDefaultHome(context: Context): Boolean {
        val resolved = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        val resolvesToManul = resolved?.activityInfo?.packageName == context.packageName
        // Owner persistent-preferred HOME is the authority on a managed
        // device: it can make Manul the resolved default even when the
        // ROLE_HOME holder record still names the previous launcher.
        // Requiring both made owner activation fall through to a
        // chooser dialog that should never appear.
        if (runCatching { isOwner(context) }.getOrDefault(false)) {
            return resolvesToManul
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)) {
                // The role holder is where Home actually goes. A stale
                // persistent preference resolving elsewhere does not
                // undo an approval the user already gave Manul, and a
                // preference resolving to Manul without the role does
                // not make Manul default either.
                return roles.isRoleHeld(RoleManager.ROLE_HOME)
            }
        }
        return resolvesToManul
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
    /** Close the separate Home window/task: one foreground only. */
    fun finishSeparateHomeTask(context: Context) {
        runCatching {
            context.sendBroadcast(
                Intent("com.manul.home.action.FINISH_HOME")
                    .setPackage(SEPARATE_HOME_PACKAGE),
            )
        }
    }

    fun activate(context: Context): Boolean {
        ensureHomeComponentEnabled(context)
        rememberNormalHome(context)
        if (isOwner(context)) {
            // Silent as Device/Profile Owner, then open the launcher. If
            // Android did not actually make Manul Home, requestHomeRole
            // falls through to the explicit system approval from the
            // foreground instead of pretending the mode is fully on.
            if (applyOwnerHomeState(context, active = true)) {
                finishSeparateHomeTask(context)
                context.startActivity(launcherIntent(context))
                return true
            }
            return requestHomeRole(context)
        }
        if (isDefaultHome(context)) {
            finishSeparateHomeTask(context)
            context.startActivity(launcherIntent(context))
            return true
        }
        return requestHomeRole(context)
    }

    private fun homeSnapshot(preferences: SharedPreferences): String = listOf(
        preferences.getBoolean(SINGLE_KIOSK_ACTIVE, false),
        preferences.getBoolean(MULTI_KIOSK_ACTIVE, false),
        preferences.getBoolean(CONSOLE_ENABLED, false),
    ).joinToString(",") { if (it) "1" else "0" } +
        "|" + preferences.getString(SCHEDULED_HOME_MODE, null).orEmpty() +
        "|" + if (preferences.getBoolean(HOME_EXIT_OVERRIDE, false)) "1" else "0" +
        "|" + preferences.getString(HOME_EXIT_OVERRIDE_MODE, null).orEmpty() +
        "|" + preferences.getString(MANUAL_MODE_STACK, null).orEmpty() +
        "|" + if (preferences.getBoolean(REGULAR_LAUNCHER_ACTIVE, false)) "1" else "0"

    private fun restoreHomeSnapshot(
        preferences: SharedPreferences,
        snapshot: String,
        pendingModeOverride: String? = null,
    ) {
        // Roll back ONLY the mode whose Home approval was refused.
        // Restoring the whole snapshot also rewound the scheduled
        // layer, the exit override and the regular switch to whatever
        // they were when the request started, cancelling changes made
        // meanwhile by time management or another switch.
        val parts = snapshot.split("|")
        val flags = parts.getOrNull(0)?.split(",").orEmpty()
        val pendingMode = pendingModeOverride ?: preferences.getString(PENDING_HOME_MODE, null)
        val editor = preferences.edit()
            .remove(PENDING_HOME_SNAPSHOT)
            .remove(PENDING_HOME_LAUNCHED)
            .remove(PENDING_HOME_MODE)
        val keys = listOf(SINGLE_KIOSK_ACTIVE, MULTI_KIOSK_ACTIVE, CONSOLE_ENABLED)
        val index = keys.indexOf(pendingMode)
        if (index >= 0) {
            val wasOn = flags.getOrNull(index) == "1"
            editor.putBoolean(keys[index], wasOn)
            val stack = manualModeStack(preferences).toMutableList()
            if (!wasOn) stack.remove(keys[index])
            editor.putString(MANUAL_MODE_STACK, stack.joinToString(","))
        }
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
            val pendingMode = preferences.getString(PENDING_HOME_MODE, null)
            check(
                preferences.edit()
                    .remove(PENDING_HOME_SNAPSHOT)
                    .remove(PENDING_HOME_LAUNCHED)
                    .remove(PENDING_HOME_MODE)
                    .commit(),
            ) { "Could not confirm the Manul Home role." }
            if (pendingMode != null) {
                // Approval arrived: only now does the desired mode turn on.
                setMode(context, preferences, pendingMode, true)
            } else {
                reconcile(context, preferences)
                if (isActive(preferences)) activate(context)
            }
            return false
        }
        restoreHomeSnapshot(preferences, snapshot)
        val active = reconcile(context, preferences)
        if (!active && !applyRegularHomeIfDesired(context, preferences) &&
            isDefaultHome(context)
        ) {
            goHomeAfterExit(context, preferences)
        }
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

    @Synchronized
    fun reconcile(context: Context, preferences: SharedPreferences): Boolean {
        normalizeManualModeFlags(preferences)
        val active = isActive(preferences)
        cacheBootState(context, preferences)
        if (!active && runCatching {
                SettingPolicyEnforcementManager.isRestrictionRequested(
                    context, UserManager.DISALLOW_APPS_CONTROL,
                )
            }.getOrDefault(false)
        ) {
            // Another Manul source wants app-control blocked too: transfer
            // ownership so leaving the launcher does not clear it.
            bootPrefs(context).edit().putBoolean(ENFORCED_APPS_CONTROL, false).commit()
        }
        applyHomeState(context, active)
        if ((active && isDefaultHome(context)) || (!active && !isDefaultHome(context))) {
            cancelHomeSelectionPrompt(context)
        }
        // Launcher mode neither blocks nor opens anything: reconcile
        // only migrates legacy launcher-only overrides back to the
        // regular settings and applies status-bar chrome.
        try {
            LauncherSettingsProfile.applyForMode(context, preferences, active)
        } catch (failure: RuntimeException) {
            android.util.Log.e("ManulHome", "Launcher profile apply failed", failure)
            (context.applicationContext as? ManulApplication)?.recordLog(
                "ERROR",
                "יישום הגדרות הלאונצ'ר נכשל: ${failure.localizedMessage}",
            )
        }
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (isOwner(context)) {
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
        }
        if (!active) {
            // Full exit releases Lock Task in the Home activity; switching
            // between Manul modes keeps the owner Lock Task session and
            // only swaps its allowlist above.
            context.sendBroadcast(
                Intent(ManulHomeActivity.ACTION_STOP_LOCK_TASK).setPackage(context.packageName),
            )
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
        if (homeActive) {
            val requiredPackages = buildSet {
                add(context.packageName)
                when (currentMode(preferences)) {
                    MODE_SINGLE -> effectiveSingleKioskTarget(preferences)
                        .takeIf(String::isNotBlank)?.let(::add)
                    MODE_MULTI -> {
                        // Scheduled list only while scheduled; otherwise
                        // the permanent multi list only.
                        if (preferences.getString(SCHEDULED_HOME_MODE, null) ==
                            ScheduledHomeMode.MULTI_KIOSK.name &&
                            preferences.getString(
                                StageTenAutomation.PREF_SCHEDULED_LAUNCHER_MODE, null,
                            ) == ScheduledHomeMode.MULTI_KIOSK.name
                        ) {
                            addAll(
                                preferences.getStringSet(
                                    StageTenAutomation.PREF_SCHEDULED_LAUNCHER_APPS, emptySet(),
                                ).orEmpty(),
                            )
                        } else {
                            addAll(
                                preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty(),
                            )
                        }
                    }
                    MODE_CONSOLE -> {
                        if (preferences.getString(SCHEDULED_HOME_MODE, null) ==
                            ScheduledHomeMode.CONSOLE.name &&
                            preferences.getString(
                                StageTenAutomation.PREF_SCHEDULED_LAUNCHER_MODE, null,
                            ) == ScheduledHomeMode.CONSOLE.name
                        ) {
                            addAll(
                                preferences.getStringSet(
                                    StageTenAutomation.PREF_SCHEDULED_LAUNCHER_APPS, emptySet(),
                                ).orEmpty(),
                            )
                        } else {
                            val assignments = preferences
                                .getStringSet("stage9_launcher_app_categories", emptySet())
                                .orEmpty()
                                .mapNotNull { entry ->
                                    val value = entry.substringBefore('|')
                                    val packageName = entry.substringAfter('|', "")
                                    if (packageName.isBlank()) null else packageName to value
                                }
                                .toMap()
                            val pinned = preferences
                                .getStringSet("stage9_pinned_apps", emptySet()).orEmpty()
                            addAll(pinned)
                            // Only apps chosen for the console Home row
                            // and assigned to All/Games (not "none").
                            addAll(
                                launcherApps(context)
                                    .filter {
                                        !it.hidden && it.packageName in pinned &&
                                            assignments[it.packageName] != "none"
                                    }
                                    .map { it.packageName },
                            )
                        }
                    }
                }
                removeAll(manulHiddenPackages(context))
                add(context.packageName)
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                // No status-bar info/notifications, Home/Overview or
                // other configurable SystemUI features in Lock Task.
                dpm.setLockTaskFeatures(
                    admin,
                    DevicePolicyManager.LOCK_TASK_FEATURE_NONE,
                )
            }
        } else {
            // Leaving kiosk/launcher must give Recents back:
            // LOCK_TASK_FEATURE_NONE was set on entry and never
            // restored, so Overview/Recents stayed disabled.
            restoreRecentsFeatures(context)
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

    /**
     * Device-protected boot cache: the resolved mode (and the manual mode
     * underneath a scheduled overlay) can be read before first unlock and
     * without opening encrypted preferences or the schedule database, so
     * BOOT_COMPLETED can show the right screen immediately. StageTen
     * refreshes [BOOT_VALID_UNTIL] to the next schedule boundary; after it
     * expires the manual mode is the safe immediate screen and the async
     * schedule refresh corrects a window that started/ended while off.
     */
    fun cacheBootState(
        context: Context,
        preferences: SharedPreferences,
        validUntilMillis: Long? = null,
    ) {
        val scheduled = preferences.getString(SCHEDULED_HOME_MODE, null)
        val editor = bootPrefs(context).edit()
            .putBoolean(BOOT_ACTIVE, isActive(preferences))
            .putString(BOOT_MODE, currentMode(preferences))
            .putString(
                BOOT_MANUAL_MODE,
                resolveHomeMode(
                    preferences.getBoolean(SINGLE_KIOSK_ACTIVE, false),
                    preferences.getBoolean(MULTI_KIOSK_ACTIVE, false),
                    preferences.getBoolean(CONSOLE_ENABLED, false),
                    null,
                    manualModeStack(preferences),
                ),
            )
            .putBoolean(
                BOOT_REGULAR_DESIRED,
                preferences.getBoolean(REGULAR_LAUNCHER_ACTIVE, false),
            )
            .putBoolean(BOOT_HEBREW, preferences.getBoolean("hebrew", true))
        when {
            validUntilMillis != null -> editor.putLong(BOOT_VALID_UNTIL, validUntilMillis)
            scheduled.isNullOrBlank() -> editor.putLong(BOOT_VALID_UNTIL, Long.MAX_VALUE)
            // Scheduled overlay with no fresh boundary supplied: keep the
            // previous validity instead of claiming it lasts forever.
            else -> Unit
        }
        check(editor.commit()) { "Could not save boot Home state." }
    }

    /** Cached resolved mode for the fast boot path; no encrypted data. */
    fun bootCachedMode(context: Context): String? {
        val prefs = bootPrefs(context)
        val validUntil = prefs.getLong(BOOT_VALID_UNTIL, 0L)
        return if (System.currentTimeMillis() < validUntil) {
            prefs.getString(BOOT_MODE, null)
        } else {
            prefs.getString(BOOT_MANUAL_MODE, null)
                ?: prefs.getString(BOOT_MODE, null)?.takeIf {
                    prefs.getBoolean(BOOT_ACTIVE, false)
                }
        }
    }

    fun bootCachedHebrew(context: Context): Boolean =
        bootPrefs(context).getBoolean(BOOT_HEBREW, true)

    fun reconcileLockedBoot(context: Context) {
        // Direct-boot safe: device-protected cache only. No encrypted
        // preferences, database, network or activity launch before the
        // first unlock; only the silent owner Home policy is aligned so
        // the correct Home app is already default at unlock.
        applyHomeState(context, bootCachedMode(context) != null)
    }

    /** True when the separate Manul Home app was explicitly set persistent. */
    fun separateHomeDesired(context: Context): Boolean =
        bootPrefs(context).getBoolean(SEPARATE_HOME_DESIRED, false)

    /** Boot-safe regular-switch mirror (see [BOOT_REGULAR_DESIRED]). */
    fun regularHomeDesired(context: Context): Boolean =
        bootPrefs(context).getBoolean(BOOT_REGULAR_DESIRED, false)

    /** Either independent Home switch on = Manul Home layer on. */
    fun homeLayerDesired(context: Context): Boolean =
        separateHomeDesired(context) || regularHomeDesired(context)

    /**
     * Manul (Device Owner) sets the separate com.manul.home as persistent
     * HOME. The separate app itself is not Device Owner and cannot do
     * this. Competing persistent preferences are cleared first: vendor
     * launcher AND Manul's own internal launcher/kiosk HOME, which
     * otherwise keep winning and made the setting report failure.
     * Returns (competing internal mode or null, verified success).
     * An active internal kiosk/launcher mode is never overridden here:
     * it must be turned off in Manul first, so admin exit stays safe.
     */
    @Synchronized
    fun applySeparateHomeAsOwner(context: Context): Pair<String?, Boolean> {
        if (!isOwner(context)) return null to false
        val competing = bootCachedMode(context)
        if (competing != null) {
            // Internal kiosk/console is foreground and is not cancelled;
            // remember the regular launcher underneath it.
            bootPrefs(context).edit().putBoolean(SEPARATE_HOME_DESIRED, true).commit()
            return competing to false
        }
        // Capture the vendor/original Home before taking over, on
        // every entry path (Manul toggle and Home settings button),
        // so turning off can restore exactly it.
        rememberNormalHome(context)
        restoreRecentsFeatures(context)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = manulAdminComponent(context)
        val ok = runCatching {
            context.packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_ALL,
            ).map { it.activityInfo.packageName }.distinct()
                .filter { it != SEPARATE_HOME_PACKAGE }
                .forEach { pkg ->
                    runCatching { dpm.clearPackagePersistentPreferredActivities(admin, pkg) }
                }
            runCatching {
                dpm.clearPackagePersistentPreferredActivities(admin, SEPARATE_HOME_PACKAGE)
            }
            dpm.addPersistentPreferredActivity(
                admin, homeFilter(),
                ComponentName(SEPARATE_HOME_PACKAGE, "com.manul.home.HomeActivity"),
            )
            val resolved = context.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY,
            )?.activityInfo?.packageName
            resolved == SEPARATE_HOME_PACKAGE
        }.onFailure {
            android.util.Log.e("ManulHome", "Separate Home policy failed", it)
        }.getOrDefault(false)
        if (ok) {
            bootPrefs(context).edit()
                .putBoolean(SEPARATE_HOME_DESIRED, true)
                .remove(HOME_RESTORE_PENDING)
                .commit()
        }
        return null to ok
    }

    /** Real current HOME package, for honest status messages. */
    fun currentHomePackage(context: Context): String? =
        context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName

    /**
     * "Regular launcher" mode inside Manul: feels like part of Manul,
     * but the Home screen itself is the separate com.manul.home app,
     * with no full internal launcher division inside Manul. Enabling
     * turns any internal kiosk/console mode off first (safe admin
     * exit stays), then Manul as Device Owner sets the separate Home
     * persistent; without ownership the system Home selection opens.
     * Disabling restores the previous normal Home app.
     */
    @Synchronized
    fun setRegularLauncher(context: Context, preferences: SharedPreferences, enabled: Boolean) {
        if (enabled) {
            val installed = runCatching {
                context.packageManager.getPackageInfo(SEPARATE_HOME_PACKAGE, 0)
            }.isSuccess
            check(installed) {
                "מסך הבית של מנעול (אפליקציה נפרדת) לא מותקן. התקן אותו קודם. / " +
                    "Manul Home (separate app) is not installed. Install it first."
            }
            rememberNormalHome(context)
            // Regular launcher is its own switch: turning it on never
            // cancels a kiosk/console mode. While an internal mode is
            // active it stays foreground and the regular launcher is
            // remembered underneath, taking over when that mode ends.
            check(preferences.edit().putBoolean(REGULAR_LAUNCHER_ACTIVE, true).commit()) {
                "Could not save regular launcher mode."
            }
            // Only this switch turns on; the separate Home app's own
            // desired flag is a different switch and stays as set.
            bootPrefs(context).edit()
                .putBoolean(BOOT_REGULAR_DESIRED, true)
                .remove(HOME_RESTORE_PENDING)
                .commit()
            if (isActive(preferences)) {
                return
            }
            if (isOwner(context)) {
                val (_, ok) = applySeparateHomeAsOwner(context)
                check(ok) {
                    "קביעת מסך הבית הנפרד נכשלה. מסך הבית הנוכחי: " +
                        (currentHomePackage(context) ?: "לא ידוע")
                }
                context.packageManager.getLaunchIntentForPackage(SEPARATE_HOME_PACKAGE)
                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ?.let { context.startActivity(it) }
            } else {
                context.startActivity(
                    Intent(Settings.ACTION_HOME_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        } else {
            check(preferences.edit().putBoolean(REGULAR_LAUNCHER_ACTIVE, false).commit()) {
                "Could not save regular launcher mode."
            }
            bootPrefs(context).edit().remove(BOOT_REGULAR_DESIRED).commit()
            if (isActive(preferences)) {
                // Kiosk/console stays foreground and untouched; the
                // regular launcher simply will not take over after it.
                return
            }
            if (separateHomeDesired(context)) {
                // The separate Home app was set as Home independently:
                // turning the regular switch off does not cancel it,
                // so Manul Home stays the Home screen.
                applyRegularHomeIfDesired(context, preferences)
                return
            }
            bootPrefs(context).edit().putBoolean(HOME_RESTORE_PENDING, true).commit()
            if (isOwner(context)) {
                // Restore previous normal Home (vendor) exactly and go
                // straight there, automatically. Verify Android really
                // resolved HOME to the original; never report success
                // while Manul Home is still default.
                restoreRecentsFeatures(context)
                val restored = applyOwnerHomeState(context, active = false, explicitRestore = true)
                val restoredPackage = currentHomePackage(context)
                check(restored && restoredPackage != null &&
                    restoredPackage != SEPARATE_HOME_PACKAGE &&
                    restoredPackage != context.packageName) {
                    "החזרה למסך הבית המקורי נכשלה. מסך הבית הנוכחי: " +
                        (restoredPackage ?: "לא ידוע") +
                        ". היצרן חוסם את ההחלפה האוטומטית."
                }
                // Close the Manul Home window/task itself: the
                // original may already be default underneath while
                // our Home task stays on top covering it.
                runCatching {
                    context.sendBroadcast(
                        Intent("com.manul.home.action.FINISH_HOME")
                            .setPackage(SEPARATE_HOME_PACKAGE),
                    )
                }
                bootPrefs(context).edit().remove(HOME_RESTORE_PENDING).commit()
                runCatching {
                    context.startActivity(
                        stockHomeIntent(context).addFlags(
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP,
                        ),
                    )
                }
            } else if (currentHomePackage(context) == SEPARATE_HOME_PACKAGE) {
                context.startActivity(
                    Intent(Settings.ACTION_HOME_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    /**
     * Remove only the separate Manul Home app, from inside Manul:
     * restore the original Home, release its uninstall block and
     * persistent HOME, then the system uninstall confirmation.
     * Manul itself and its protections are untouched.
     */
    @Synchronized
    fun uninstallSeparateHome(context: Context, preferences: SharedPreferences) {
        val installed = runCatching {
            context.packageManager.getPackageInfo(SEPARATE_HOME_PACKAGE, 0)
        }.isSuccess
        check(installed) { "מסך הבית של מנעול לא מותקן. / Manul Home is not installed." }
        if (regularLauncherActive(context, preferences)) {
            runCatching { setRegularLauncher(context, preferences, false) }
        }
        bootPrefs(context).edit()
            .remove(SEPARATE_HOME_DESIRED)
            .remove(BOOT_REGULAR_DESIRED)
            .putBoolean(HOME_RESTORE_PENDING, true)
            .commit()
        preferences.edit().putBoolean(REGULAR_LAUNCHER_ACTIVE, false).commit()
        if (isOwner(context)) {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = manulAdminComponent(context)
            runCatching { dpm.setUninstallBlocked(admin, SEPARATE_HOME_PACKAGE, false) }
            runCatching { dpm.clearPackagePersistentPreferredActivities(admin, SEPARATE_HOME_PACKAGE) }
            runCatching { dpm.setApplicationHidden(admin, SEPARATE_HOME_PACKAGE, false) }
        }
        runCatching {
            context.sendBroadcast(
                Intent("com.manul.home.action.FINISH_HOME").setPackage(SEPARATE_HOME_PACKAGE),
            )
        }
        context.startActivity(
            Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:$SEPARATE_HOME_PACKAGE"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /**
     * After an internal mode ends: if the regular launcher switch is
     * still on, Manul Home becomes Home again (owner silently, else
     * open it / Home settings). Returns false when regular is off and
     * the caller should restore the original Home instead.
     */
    fun applyRegularHomeIfDesired(context: Context, preferences: SharedPreferences): Boolean {
        if (isActive(preferences)) return false
        val desired = preferences.getBoolean(REGULAR_LAUNCHER_ACTIVE, false) ||
            separateHomeDesired(context)
        if (!desired) return false
        val installed = runCatching {
            context.packageManager.getPackageInfo(SEPARATE_HOME_PACKAGE, 0)
        }.isSuccess
        if (!installed) return false
        if (isOwner(context)) {
            val (_, ok) = applySeparateHomeAsOwner(context)
            if (ok) {
                context.packageManager.getLaunchIntentForPackage(SEPARATE_HOME_PACKAGE)
                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ?.let { runCatching { context.startActivity(it) } }
                return true
            }
            return false
        }
        if (currentHomePackage(context) == SEPARATE_HOME_PACKAGE) {
            context.packageManager.getLaunchIntentForPackage(SEPARATE_HOME_PACKAGE)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ?.let { runCatching { context.startActivity(it) } }
            return true
        }
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_HOME_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return true
    }

    internal fun manualModeStack(preferences: SharedPreferences): List<String> =
        preferences.getString(MANUAL_MODE_STACK, null).orEmpty()
            .split(",").filter {
                it in setOf(SINGLE_KIOSK_ACTIVE, MULTI_KIOSK_ACTIVE, CONSOLE_ENABLED)
            }

    /** The regular switch itself, for its own UI switch. */
    fun regularSwitchOn(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(REGULAR_LAUNCHER_ACTIVE, false)

    /** Manul Home surface on by either independent switch. */
    fun regularLauncherActive(context: Context, preferences: SharedPreferences): Boolean =
        preferences.getBoolean(REGULAR_LAUNCHER_ACTIVE, false) ||
            separateHomeDesired(context)

    /**
     * Silent owner Home policy. Returns true only when Android verifies
     * the desired default: Manul when active, not Manul when inactive.
     */
    fun applyOwnerHomeState(context: Context, active: Boolean, explicitRestore: Boolean = false): Boolean {
        if (!isOwner(context)) return false
        ensureHomeComponentEnabled(context)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val home = ComponentName(context, ManulHomeActivity::class.java)
        return runCatching {
            if (active) {
                // An active internal launcher/kiosk is foreground, but
                // the regular launcher switch stays as the user set it:
                // SEPARATE_HOME_DESIRED is kept so it takes over again
                // when the internal mode ends.
                rememberNormalHome(context)
                val admin = manulAdminComponent(context)
                // Clear competing persistent HOME preferences first so
                // no earlier launcher keeps winning, then set Manul.
                runCatching {
                    context.packageManager.queryIntentActivities(
                        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                        PackageManager.MATCH_ALL,
                    ).map { it.activityInfo.packageName }.distinct()
                        .filter { it != context.packageName }
                        .forEach { packageName ->
                            runCatching {
                                dpm.clearPackagePersistentPreferredActivities(admin, packageName)
                            }
                        }
                }
                runCatching {
                    dpm.clearPackagePersistentPreferredActivities(admin, context.packageName)
                }
                dpm.addPersistentPreferredActivity(admin, homeFilter(), home)
                enforceOwnerLauncherLock(context, dpm)
                val resolved = context.packageManager.resolveActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    PackageManager.MATCH_DEFAULT_ONLY,
                )
                resolved?.activityInfo?.packageName == context.packageName &&
                    resolved.activityInfo.name == home.className
            } else if (homeLayerDesired(context) && !explicitRestore) {
                // Regular and/or separate Home layer is on underneath:
                // it returns, never the original, while either switch
                // is on. explicitRestore is only for the moment the
                // last switch was turned off.
                releaseOwnerLauncherLock(context, dpm)
                applySeparateHomeAsOwner(context).second
            } else if (!explicitRestore &&
                currentHomePackage(context) == SEPARATE_HOME_PACKAGE &&
                !homeLayerDesired(context) &&
                !bootPrefs(context).getBoolean(HOME_RESTORE_PENDING, false)
            ) {
                // User manually chose Manul Home in system default
                // settings while the Manul toggle was off. Adopt that
                // choice instead of throwing him back to the regular
                // launcher on the next reconcile.
                bootPrefs(context).edit().putBoolean(SEPARATE_HOME_DESIRED, true).commit()
                restoreRecentsFeatures(context)
                true
            } else if (currentHomePackage(context) != context.packageName &&
                currentHomePackage(context) != SEPARATE_HOME_PACKAGE
            ) {
                // Launcher off and another Home is already default:
                // do not control Home at all. Re-adding the remembered
                // original here made Manul keep overriding a manual
                // default-Home choice while supposedly off.
                releaseOwnerLauncherLock(context, dpm)
                // Every layer is off and another Home is default
                // (manual choice or completed restore): control
                // nothing and cancel no switch.
                bootPrefs(context).edit().remove(HOME_RESTORE_PENDING).commit()
                restoreRecentsFeatures(context)
                true
            } else {
                releaseOwnerLauncherLock(context, dpm)
                // Turning the regular launcher off must automatically
                // restore the original default Home: clear BOTH Manul
                // and the separate Manul Home persistent preferences,
                // otherwise the separate app stays default forever.
                dpm.clearPackagePersistentPreferredActivities(
                    manulAdminComponent(context), context.packageName,
                )
                runCatching {
                    dpm.clearPackagePersistentPreferredActivities(
                        manulAdminComponent(context), SEPARATE_HOME_PACKAGE,
                    )
                }
                // Target: remembered original, else best vendor Home.
                // A stale saved component pointing at Manul/Manul Home
                // (saved by older builds) is discarded by
                // isUsableNormalHome and replaced by the fallback.
                val component = normalHomeComponent(context)
                if (component != null) {
                    runCatching {
                        dpm.clearPackagePersistentPreferredActivities(
                            manulAdminComponent(context), component.packageName,
                        )
                    }
                    dpm.addPersistentPreferredActivity(
                        manulAdminComponent(context), homeFilter(), component,
                    )
                    // Strict: success only if HOME now resolves to the
                    // original package. The old check (!isDefaultHome)
                    // only tested Manul's internal launcher and
                    // reported success while Manul Home stayed default.
                    val restored = currentHomePackage(context) == component.packageName
                    if (restored) {
                        bootPrefs(context).edit().remove(HOME_RESTORE_PENDING).commit()
                    }
                    restored
                } else {
                    val current = currentHomePackage(context)
                    current != null && current != context.packageName &&
                        current != SEPARATE_HOME_PACKAGE
                }
            }
        }.onFailure {
            android.util.Log.e("ManulHome", "Owner Home policy failed (active=$active)", it)
        }.getOrDefault(false)
    }

    /**
     * Owner enforcement while a launcher/kiosk mode is active, so the
     * mode cannot be undone from Android Settings:
     *  - persistent preferred HOME (above): Android keeps Manul as the
     *    default Home and the user cannot pick another Home in Settings
     *    while the policy stands;
     *  - DISALLOW_APPS_CONTROL: Settings app management (force stop,
     *    disable, clear defaults/data) is blocked, so Manul cannot be
     *    stopped or disabled from App Info;
     *  - uninstall block on Manul itself.
     * Only what this mode itself added is recorded in the ledger; the
     * legal exit inside Manul (admin password / full restore) releases
     * exactly that. This is not absolute: a Device Owner can still be
     * removed through the legal Manul path, another administrator or
     * factory reset/recovery, and Profile Owner enforcement covers the
     * managed profile only. Without ownership none of this applies and
     * the regular ROLE_HOME request is used.
     */

    /**
     * Regular (non-kiosk) Home must keep system Recents working:
     * restore every configurable SystemUI feature (Home, Overview/
     * Recents, notifications, system info, global actions, keyguard)
     * and drop Manul/Manul Home from the Lock Task allowlist when no
     * internal kiosk/launcher mode is active. Manul Home itself stays
     * out of Recents via excludeFromRecents in its manifest; that must
     * not block the system Recents screen for other apps.
     */
    fun restoreRecentsFeatures(context: Context) {
        if (!isOwner(context)) return
        if (bootCachedMode(context) != null) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as DevicePolicyManager
        val admin = manulAdminComponent(context)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                dpm.setLockTaskFeatures(
                    admin,
                    DevicePolicyManager.LOCK_TASK_FEATURE_HOME or
                        DevicePolicyManager.LOCK_TASK_FEATURE_OVERVIEW or
                        DevicePolicyManager.LOCK_TASK_FEATURE_NOTIFICATIONS or
                        DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO or
                        DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or
                        DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD,
                )
            }
            val packages = dpm.getLockTaskPackages(admin).toMutableSet()
            if (packages.remove(SEPARATE_HOME_PACKAGE)) {
                dpm.setLockTaskPackages(admin, packages.toTypedArray())
            }
        }.onFailure {
            android.util.Log.e("ManulHome", "Could not restore Recents features", it)
        }
        if (context is Activity) stopLockTaskVerified(context)
    }

    private fun enforceOwnerLauncherLock(context: Context, dpm: DevicePolicyManager) {
        val admin = manulAdminComponent(context)
        val prefs = bootPrefs(context)
        runCatching {
            val enforced = dpm.getUserRestrictions(admin)
                .getBoolean(UserManager.DISALLOW_APPS_CONTROL, false)
            if (!enforced) {
                dpm.addUserRestriction(admin, UserManager.DISALLOW_APPS_CONTROL)
                prefs.edit().putBoolean(ENFORCED_APPS_CONTROL, true).commit()
            }
        }.onFailure {
            android.util.Log.e("ManulHome", "Could not enforce app-control restriction", it)
        }
        runCatching {
            if (!dpm.isUninstallBlocked(admin, context.packageName)) {
                dpm.setUninstallBlocked(admin, context.packageName, true)
                prefs.edit().putBoolean(ENFORCED_UNINSTALL_BLOCK, true).commit()
            }
        }.onFailure {
            android.util.Log.e("ManulHome", "Could not enforce Manul uninstall block", it)
        }
    }

    private fun releaseOwnerLauncherLock(context: Context, dpm: DevicePolicyManager) {
        val admin = manulAdminComponent(context)
        val prefs = bootPrefs(context)
        if (prefs.getBoolean(ENFORCED_APPS_CONTROL, false)) {
            runCatching {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_APPS_CONTROL)
                prefs.edit().putBoolean(ENFORCED_APPS_CONTROL, false).commit()
            }.onFailure {
                android.util.Log.e("ManulHome", "Could not release app-control restriction", it)
            }
        }
        if (prefs.getBoolean(ENFORCED_UNINSTALL_BLOCK, false)) {
            runCatching {
                dpm.setUninstallBlocked(admin, context.packageName, false)
                prefs.edit().putBoolean(ENFORCED_UNINSTALL_BLOCK, false).commit()
            }.onFailure {
                android.util.Log.e("ManulHome", "Could not release Manul uninstall block", it)
            }
        }
    }

    private fun applyHomeState(context: Context, active: Boolean) {
        ensureHomeComponentEnabled(context)
        if (active) rememberNormalHome(context)
        if (isOwner(context)) {
            applyOwnerHomeState(context, active)
        }
    }

    const val MODE_SINGLE = "single"
    const val MODE_MULTI = "multi_home"
    const val MODE_CONSOLE = "console"

    /**
     * The one resolved Home mode, or null when no Manul launcher is active.
     * A scheduled mode overlays the manual modes underneath it; manual
     * modes are independent switches stacked in enable order, and the
     * regular launcher is separate again. No default mode:
     * falling back to the console hid which launcher was really active and
     * made every entry point open the same screen.
     */
    fun currentMode(preferences: SharedPreferences): String? = resolveHomeMode(
        preferences.getBoolean(SINGLE_KIOSK_ACTIVE, false),
        preferences.getBoolean(MULTI_KIOSK_ACTIVE, false),
        preferences.getBoolean(CONSOLE_ENABLED, false),
        preferences.getString(SCHEDULED_HOME_MODE, null),
        manualModeStack(preferences),
    )

    internal fun resolveHomeMode(
        single: Boolean,
        multi: Boolean,
        console: Boolean,
        scheduled: String?,
        stack: List<String> = emptyList(),
    ): String? = when (scheduled) {
        "SINGLE_KIOSK" -> MODE_SINGLE
        "MULTI_KIOSK" -> MODE_MULTI
        "CONSOLE" -> MODE_CONSOLE
        else -> {
            // Foreground = most recently enabled still-on manual mode.
            // Modes underneath stay on and return when it turns off.
            val enabled = buildMap {
                if (single) put(SINGLE_KIOSK_ACTIVE, MODE_SINGLE)
                if (multi) put(MULTI_KIOSK_ACTIVE, MODE_MULTI)
                if (console) put(CONSOLE_ENABLED, MODE_CONSOLE)
            }
            stack.lastOrNull { it in enabled }?.let { enabled[it] }
                ?: when {
                    single -> MODE_SINGLE
                    multi -> MODE_MULTI
                    console -> MODE_CONSOLE
                    else -> null
                }
        }
    }

    /**
     * Repairs state written before the modes were mutually exclusive (or
     * restored from a backup): if several manual flags are on, keep only
     * the one that used to win and turn the rest off, so the switches in
     * Settings and the launcher that actually opens always agree.
     */
    private fun normalizeManualModeFlags(preferences: SharedPreferences) {
        // Modes are independent now: several flags on is valid state.
        // Only repair the stack so it lists exactly the enabled modes.
        val enabledKeys = listOf(SINGLE_KIOSK_ACTIVE, MULTI_KIOSK_ACTIVE, CONSOLE_ENABLED)
            .filter { preferences.getBoolean(it, false) }
        val stack = manualModeStack(preferences).filter { it in enabledKeys }
        val repaired = stack + enabledKeys.filter { it !in stack }
        if (repaired != manualModeStack(preferences)) {
            check(
                preferences.edit()
                    .putString(MANUAL_MODE_STACK, repaired.joinToString(","))
                    .commit(),
            ) { "Could not normalize Manul home modes." }
        }
    }

    fun isActive(preferences: SharedPreferences): Boolean = currentMode(preferences) != null

    fun isSingleMode(preferences: SharedPreferences): Boolean =
        currentMode(preferences) == MODE_SINGLE

    /**
     * The one app inside single-app kiosk right now: the scheduled
     * single choice while a scheduled single mode runs, otherwise the
     * permanent single selection. Choosing it hides/disables nothing.
     */
    fun resolveEffectiveSingleKioskTarget(
        scheduledMode: String?,
        scheduledApps: Set<String>,
        permanentTarget: String?,
    ): String =
        if (scheduledMode == ScheduledHomeMode.SINGLE_KIOSK.name) {
            resolveScheduledSingleKioskApp(scheduledApps)
                ?: permanentTarget.orEmpty()
        } else {
            permanentTarget.orEmpty()
        }

    fun effectiveSingleKioskTarget(preferences: SharedPreferences): String =
        resolveEffectiveSingleKioskTarget(
            // Only while the scheduled layer is really foreground;
            // after an admin exit of that window the manual single
            // target underneath applies again.
            scheduledMode = preferences.getString(SCHEDULED_HOME_MODE, null),
            scheduledApps = preferences.getStringSet(
                StageTenAutomation.PREF_SCHEDULED_LAUNCHER_APPS, emptySet(),
            ).orEmpty(),
            permanentTarget = preferences.getString(SINGLE_KIOSK_TARGET, null),
        )

    fun launcherIntent(context: Context): Intent =
        Intent(context, ManulHomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    private fun bootPrefs(context: Context): SharedPreferences =
        context.createDeviceProtectedStorageContext()
            .getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE)

    private fun isUsableNormalHome(context: Context, component: ComponentName?): Boolean {
        if (component == null || component.packageName == context.packageName) return false
        // The separate Manul Home is never the "original" Home to
        // restore. Saving it as original (when it was already default
        // at enable time, or set from its own settings button) made
        // turning the regular launcher off re-add it as persistent
        // Home, so it never switched back to the vendor launcher.
        if (component.packageName == SEPARATE_HOME_PACKAGE) return false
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

    /**
     * The one foreground layer, top to bottom: scheduled, manual
     * stack top, regular/separate Home, original Home. Pure, so the
     * no-competition model is unit-tested without Android.
     */
    internal fun resolveForegroundLayer(
        scheduled: String?,
        single: Boolean,
        multi: Boolean,
        console: Boolean,
        stack: List<String>,
        regular: Boolean,
        separate: Boolean,
    ): String = when {
        scheduled in setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE") ->
            "scheduled:$scheduled"
        else -> resolveHomeMode(single, multi, console, null, stack)
            ?.let { "manual:$it" }
            ?: if (regular || separate) "regular_home" else "original_home"
    }

    /** Which single layer an admin exit turns off. */
    internal fun exitForegroundPlan(
        scheduled: String?,
        single: Boolean,
        multi: Boolean,
        console: Boolean,
        stack: List<String>,
    ): String = when {
        scheduled in setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE") -> "scheduled"
        else -> stack.lastOrNull {
            when (it) {
                SINGLE_KIOSK_ACTIVE -> single
                MULTI_KIOSK_ACTIVE -> multi
                CONSOLE_ENABLED -> console
                else -> false
            }
        } ?: when {
            single -> SINGLE_KIOSK_ACTIVE
            multi -> MULTI_KIOSK_ACTIVE
            console -> CONSOLE_ENABLED
            else -> "none"
        }
    }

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
