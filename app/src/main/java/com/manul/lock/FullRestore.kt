package com.manul.lock

import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.manul.lock.security.PasswordManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full restore before deactivating Manul's administration.
 *
 * Scope and safety rules:
 *  - Only enforcement that Manul itself turned on is turned off / restored.
 *    User restrictions are released through Manul's own ledgers
 *    ([SettingPolicyEnforcementManager] manual + Manul source ledgers and
 *    [PolicyEnforcementManager] suspension sources), never by clearing
 *    restrictions wholesale, so a policy owned by another administrator
 *    (for example Switch or SecureGuard) is not touched. If a restriction
 *    is still present after Manul's ledger entry is released, the report
 *    says so instead of claiming it was removed.
 *  - Hidden / uninstall-blocked packages are restored only while Manul is
 *    Device Owner (the only role that could have set them through Manul's
 *    admin component). Disabled packages are restored only when
 *    [AppStateMemory] recorded the original enabled state, so apps the
 *    user or the OEM disabled are left alone.
 *  - Configuration is kept (passwords, selections, lists); enforcement
 *    switches are turned off so nothing silently re-applies after the
 *    admin role is gone. Schedules, presets and remote management are not
 *    deleted: if deactivation is cancelled they may re-apply on their next
 *    refresh, and the report states that.
 *  - Every step is reported as success / skipped / failed. Deactivation
 *    ([deactivateAdministration]) refuses to run while any critical step
 *    failed, so the device is never left with orphaned Manul policy and
 *    no admin left to release it.
 *  - Device Owner release is attempted only after a clean critical
 *    restore, only for Manul's own package, and only when there is a
 *    single user profile (Android refuses to clear a Device Owner that
 *    still owns secondary users / a work profile). The result is verified
 *    with [DevicePolicyManager.isDeviceOwnerApp]; if Android refuses, the
 *    report says ownership was not released instead of claiming success.
 *    This path has not been verified on a physical device yet.
 */
internal enum class FullRestoreStatus { SUCCESS, SKIPPED, FAILED }

internal data class FullRestoreStep(
    val id: String,
    val titleHe: String,
    val titleEn: String,
    val critical: Boolean,
    val status: FullRestoreStatus,
    val detail: String,
) {
    fun title(hebrew: Boolean): String = if (hebrew) titleHe else titleEn
}

internal data class FullRestoreReport(
    val steps: List<FullRestoreStep>,
    val deviceOwner: Boolean,
    val profileOwner: Boolean,
    val adminActive: Boolean,
    val hebrew: Boolean,
) {
    val criticalFailures: List<FullRestoreStep>
        get() = steps.filter { it.critical && it.status == FullRestoreStatus.FAILED }

    /** Deactivation may proceed only when no critical step failed. */
    val canDeactivate: Boolean get() = criticalFailures.isEmpty()
}

private class FullRestoreSkip(val detail: String) : Exception(detail)

internal object FullRestore {

    /**
     * Runs the restore in a safe order and returns a per-step report.
     * Blocking work (package scans, policy calls): call off the main thread.
     * Does not deactivate the admin and does not launch the stock Home;
     * the caller shows the report first, then calls
     * [deactivateAdministration] only if [FullRestoreReport.canDeactivate].
     */
    fun restore(
        context: Context,
        preferences: SharedPreferences,
        hebrew: Boolean,
    ): FullRestoreReport {
        val appContext = context.applicationContext
        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = manulAdminComponent(appContext)
        val deviceOwner = dpm.isDeviceOwnerApp(appContext.packageName)
        val profileOwner = dpm.isProfileOwnerApp(appContext.packageName)
        val adminActive = activeManulAdminComponent(appContext) != null

        fun t(he: String, en: String): String = if (hebrew) he else en

        fun step(
            id: String,
            titleHe: String,
            titleEn: String,
            critical: Boolean,
            block: () -> String,
        ): FullRestoreStep = try {
            FullRestoreStep(id, titleHe, titleEn, critical, FullRestoreStatus.SUCCESS, block())
        } catch (skip: FullRestoreSkip) {
            FullRestoreStep(id, titleHe, titleEn, critical, FullRestoreStatus.SKIPPED, skip.detail)
        } catch (failure: Exception) {
            FullRestoreStep(
                id, titleHe, titleEn, critical, FullRestoreStatus.FAILED,
                failure.localizedMessage ?: failure.javaClass.simpleName,
            )
        }

        val steps = mutableListOf<FullRestoreStep>()

        // 1. Accessibility-enforced guards and app lock first, so nothing
        //    keeps intercepting screens while the rest is restored.
        steps += step("guards", "נעילת אפליקציות ושומרי נגישות", "App lock and Accessibility guards", true) {
            AppLockStore.setEnabled(preferences, false)
            val editor = preferences.edit()
                .putBoolean(AppLockStore.KEY_ENABLED, false)
                .putBoolean("disable_archive", false)
                .putBoolean("force_stop_clear", false)
                .putBoolean("open_app", false)
                .putBoolean("watermark", false)
                .putBoolean("incoming_calls", false)
                .putBoolean(ParentalControlPreferences.WHATSAPP_FILTER, false)
                .putBoolean(ParentalControlPreferences.WHATSAPP_CHANNELS, false)
                .putBoolean(ParentalControlPreferences.WHATSAPP_STATUS, false)
                .putBoolean(ParentalControlPreferences.WEBVIEW, false)
                .putBoolean(ParentalControlPreferences.VIDEO, false)
                .putBoolean(ParentalControlPreferences.EXTERNAL_VIDEO, false)
                .putBoolean(ParentalControlPreferences.SHORTS, false)
                .putBoolean(ParentalControlPreferences.REELS, false)
                .putBoolean(AccessibilityWatchdogService.ENABLED, false)
            stageFiveGuardRules.forEach { editor.putBoolean(it.preferenceKey, false) }
            // Manul's App Info accessibility rules (force stop / disable /
            // clear data / uninstall per package) are Manul's own lists.
            ParentalControlPreferences.settingsActions.forEach { action ->
                editor.putStringSet(ParentalControlPreferences.SETTINGS_PREFIX + action, emptySet())
            }
            check(editor.commit()) { t("לא ניתן לשמור את כיבוי השומרים.", "Could not save guard shutdown.") }
            runCatching { appContext.stopService(Intent(appContext, WatermarkOverlayService::class.java)) }
            runCatching { appContext.stopService(Intent(appContext, AccessibilityWatchdogService::class.java)) }
            check(!AppLockStore.isEnabled(preferences)) {
                t("נעילת האפליקציות עדיין פעילה.", "App lock is still enabled.")
            }
            t(
                "נעילת אפליקציות, שומרי הגדרות/תוכן, סימן מים וכלב השמירה כובו. הבחירות והסיסמאות נשמרו.",
                "App lock, Settings/content guards, watermark and watchdog are off. Selections and passwords were kept.",
            )
        }

        // 2. AppStopBlock before the restriction ledger is cleared: turning
        //    it off restores the exact App Info snapshot it took.
        steps += step("app_stop_block", "חסימת עצירת מנעול מההגדרות", "Block stopping Manul from Settings", true) {
            val wasEnabled = AppStopBlock.isEnabled(preferences)
            AppStopBlock.setEnabled(appContext, preferences, false, hebrew)
            check(!AppStopBlock.isEnabled(preferences)) {
                t("חסימת העצירה עדיין פעילה.", "The app-stop block is still enabled.")
            }
            if (wasEnabled) {
                t("החסימה כובתה והמצב הקודם של מידע האפליקציה שוחזר.", "Block turned off; the previous App Info state was restored.")
            } else {
                t("החסימה לא הייתה פעילה.", "The block was not enabled.")
            }
        }

        // 3. VPN/DNS: release Always-on first (restoring the remembered
        //    previous package), then switch the filters off and stop the
        //    service, so Android does not restart the tunnel.
        steps += step("vpn_dns", "VPN מקומי וסינון DNS", "Local VPN and DNS filtering", true) {
            val notes = mutableListOf<String>()
            if (deviceOwner) {
                val currentAlwaysOn = dpm.getAlwaysOnVpnPackage(admin)
                if (currentAlwaysOn == appContext.packageName ||
                    preferences.contains("always_on_vpn_restore_package")
                ) {
                    val restorePackage = preferences
                        .getString("always_on_vpn_restore_package", "")
                        ?.takeIf { it.isNotBlank() && it != appContext.packageName }
                    dpm.setAlwaysOnVpnPackage(admin, restorePackage, false)
                    check(dpm.getAlwaysOnVpnPackage(admin) == restorePackage) {
                        t("Android לא שחרר את Always-on VPN של מנעול.", "Android did not release Manul's Always-on VPN.")
                    }
                    notes += if (restorePackage != null) {
                        t("Always-on הוחזר ל־$restorePackage.", "Always-on restored to $restorePackage.")
                    } else {
                        t("Always-on VPN שוחרר.", "Always-on VPN released.")
                    }
                }
                // Hotspot guard is Manul's own restriction source.
                SettingPolicyEnforcementManager.setHotspotRestriction(
                    appContext, enabled = false, netFree = false,
                )
                if (ChromeIncognitoPolicy.isBlocked(appContext, dpm, admin)) {
                    ChromeIncognitoPolicy.setBlocked(appContext, dpm, admin, false)
                    check(!ChromeIncognitoPolicy.isBlocked(appContext, dpm, admin)) {
                        t("מדיניות הגלישה בסתר של Chrome לא שוחררה.", "Chrome Incognito policy was not released.")
                    }
                    notes += t("חסימת גלישה בסתר ב-Chrome שוחררה.", "Chrome Incognito block released.")
                }
            } else {
                notes += t(
                    "מנעול אינה בעלת מכשיר, לכן אין Always-on VPN שלה לשחרר.",
                    "Manul is not Device Owner, so it has no Always-on VPN to release.",
                )
            }
            check(
                preferences.edit()
                    .putBoolean(DnsFilterPolicy.PREF_MASTER, false)
                    .putBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
                    .putBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false)
                    .putBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)
                    .putBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)
                    .putBoolean("dns_filter_safe_search", false)
                    .remove("always_on_vpn_restore_package")
                    .remove("dns_strict_owns_master")
                    .commit(),
            ) { t("לא ניתן לשמור את כיבוי הסינון.", "Could not save DNS filter shutdown.") }
            runCatching {
                appContext.startService(
                    Intent(appContext, ManulVpnService::class.java)
                        .setAction(ManulVpnService.ACTION_STOP),
                )
            }
            runCatching { appContext.stopService(Intent(appContext, ManulVpnService::class.java)) }
            notes += t(
                "הסינון כובה ונשלחה בקשת עצירה לשירות ה-VPN; הרשאת ה-VPN עצמה נשארת בידי המשתמש.",
                "Filtering is off and the VPN service was asked to stop; the VPN permission itself remains the user's to revoke.",
            )
            notes.joinToString(" ")
        }

        // 4. Launcher/kiosk: turn every Manul Home mode off, restore the
        //    original Home app and release Manul's Lock Task entries.
        //    The stock Home is not launched yet, so the report stays visible.
        steps += step("launcher_kiosk", "לאונצ'ר, קיוסק ומסך בית מקורי", "Launcher, kiosk and original Home", true) {
            val wasActive = ManulHomeLauncher.isActive(preferences)
            val scheduledWasActive = preferences.getString(ManulHomeLauncher.SCHEDULED_HOME_MODE, null) in
                setOf("SINGLE_KIOSK", "MULTI_KIOSK", "CONSOLE")
            val ownedLockTask = preferences
                .getStringSet("stage9_lock_task_owned_packages", emptySet()).orEmpty().toSet()
            check(
                preferences.edit()
                    .putBoolean(ManulHomeLauncher.SINGLE_KIOSK_ACTIVE, false)
                    .putBoolean(ManulHomeLauncher.MULTI_KIOSK_ACTIVE, false)
                    .putBoolean(ManulHomeLauncher.CONSOLE_ENABLED, false)
                    .putBoolean(ManulHomeLauncher.HOME_EXIT_OVERRIDE, scheduledWasActive)
                    .remove(ManulHomeLauncher.SCHEDULED_HOME_MODE)
                    .putBoolean("stage9_status_bar_disabled", false)
                    .commit(),
            ) { t("לא ניתן לשמור את יציאת הקיוסק.", "Could not save kiosk exit.") }
            // reconcile() restores the remembered original Home, disables
            // Manul's Home component, removes only Manul-owned Lock Task
            // packages and broadcasts stop-lock-task to Manul Home.
            ManulHomeLauncher.reconcile(appContext, preferences)
            if (deviceOwner) {
                check(dpm.setStatusBarDisabled(admin, false)) {
                    t("Android לא שחרר את שורת המצב.", "Android did not release the status bar.")
                }
                val remainingLockTask = dpm.getLockTaskPackages(admin).toSet()
                val stillOwned = ownedLockTask.intersect(remainingLockTask)
                check(stillOwned.isEmpty()) {
                    t(
                        "רשומות Lock Task של מנעול עדיין קיימות: ${stillOwned.joinToString()}",
                        "Manul Lock Task entries remain: ${stillOwned.joinToString()}",
                    )
                }
            }
            check(!ManulHomeLauncher.isActive(preferences)) {
                t("מצב לאונצ'ר של מנעול עדיין פעיל.", "A Manul Home mode is still active.")
            }
            check(!ManulHomeLauncher.isDefaultHome(appContext)) {
                t(
                    "מנעול עדיין מוגדרת כמסך הבית. יש לבחור מסך בית אחר בהגדרות Android ולנסות שוב.",
                    "Manul is still the default Home app. Choose another Home app in Android Settings and retry.",
                )
            }
            val lockTaskState = (appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
                .lockTaskModeState
            check(lockTaskState == ActivityManager.LOCK_TASK_MODE_NONE) {
                t(
                    "המכשיר עדיין במצב Lock Task. יש לצאת מהקיוסק ולנסות שוב.",
                    "The device is still in Lock Task mode. Exit the kiosk and retry.",
                )
            }
            if (wasActive) {
                t("הקיוסק/לאונצ'ר כובה ומסך הבית המקורי שוחזר.", "Kiosk/launcher off; the original Home app was restored.")
            } else {
                t("לא היה לאונצ'ר פעיל; מסך הבית אינו של מנעול.", "No launcher was active; Home is not Manul.")
            }
        }

        // Installed packages once, reused by the app-state steps. MATCH_ALL
        // keeps Device-Owner-hidden packages visible for restoration.
        val installedPackages: List<String> = runCatching {
            appContext.packageManager.getInstalledApplications(PackageManager.MATCH_ALL)
                .map { it.packageName }
        }.getOrDefault(emptyList())

        // 5. Hidden apps: only the Device Owner could hide them through
        //    Manul's admin, so while Manul is Device Owner every hidden
        //    package is shown again (including Settings and Manul itself).
        steps += step("hidden_apps", "אפליקציות מוסתרות", "Hidden apps", true) {
            if (!deviceOwner) {
                throw FullRestoreSkip(
                    t(
                        "מנעול אינה בעלת מכשיר; הסתרה דרכה אינה פעילה כעת ולא נגענו באפליקציות מוסתרות של מנהל אחר.",
                        "Manul is not Device Owner; hiding through it is not active and another administrator's hidden apps were not touched.",
                    ),
                )
            }
            check(installedPackages.isNotEmpty()) {
                t("סריקת האפליקציות נכשלה; לא ניתן לוודא הצגה.", "Package scan failed; unhiding cannot be verified.")
            }
            val failures = mutableListOf<String>()
            var restored = 0
            installedPackages.forEach { packageName ->
                try {
                    if (dpm.isApplicationHidden(admin, packageName)) {
                        check(dpm.setApplicationHidden(admin, packageName, false)) {
                            "setApplicationHidden rejected"
                        }
                        check(!dpm.isApplicationHidden(admin, packageName)) { "still hidden" }
                        restored++
                    }
                    if (AppStateMemory.originalValue(preferences, packageName, "hidden") != null) {
                        runCatching {
                            AppStateMemory.setHidden(preferences, packageName, false, true)
                            AppStateMemory.clearOriginalValue(preferences, packageName, "hidden")
                        }
                    }
                } catch (failure: Exception) {
                    failures += "$packageName: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            check(failures.isEmpty()) {
                t("הצגת אפליקציות נכשלה עבור: ", "Unhiding failed for: ") + failures.joinToString("; ")
            }
            t("הוצגו מחדש $restored אפליקציות.", "$restored apps were unhidden.")
        }

        // 6. Disabled apps (only ledger-recorded originals) and every
        //    Manul suspension source.
        steps += step("disabled_suspended", "אפליקציות מושבתות ומושעות", "Disabled and suspended apps", true) {
            val failures = mutableListOf<String>()
            var restored = 0
            installedPackages.forEach { packageName ->
                val original = AppStateMemory.originalValue(preferences, packageName, "disabled")
                val settingsAppDisabled = packageName == "com.android.settings" &&
                    appContext.packageManager.getApplicationEnabledSetting(packageName) in
                    setOf(
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED,
                    )
                if (original == null && !settingsAppDisabled) return@forEach
                try {
                    val targetState = original?.toIntOrNull()
                        ?: PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                    appContext.packageManager.setApplicationEnabledSetting(packageName, targetState, 0)
                    check(
                        appContext.packageManager.getApplicationEnabledSetting(packageName) == targetState,
                    ) { "enabled state not restored" }
                    if (original != null) {
                        runCatching {
                            AppStateMemory.setDisabled(
                                preferences, packageName, false, true, targetState,
                            )
                            AppStateMemory.clearOriginalValue(preferences, packageName, "disabled")
                        }
                    }
                    restored++
                } catch (failure: Exception) {
                    failures += "$packageName: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            // Suspended apps: clear every Manul-owned source; the manager
            // releases a suspension only when no Manul source owns it.
            listOf(
                RestrictionSource.MANUAL,
                RestrictionSource.SCHEDULE,
                RestrictionSource.PRESET,
                RestrictionSource.QUOTA,
                RestrictionSource.SHABBAT,
                RestrictionSource.GEOFENCE,
                RestrictionSource.REMOTE,
                RestrictionSource.REMOTE_PROTECTION,
                RestrictionSource.ACCESSIBILITY_WATCHDOG,
            ).forEach { source ->
                try {
                    PolicyEnforcementManager.setSourcePackages(appContext, source, emptySet())
                    check(PolicyEnforcementManager.sourcePackages(preferences, source).isEmpty()) {
                        "suspension source $source not cleared"
                    }
                } catch (failure: Exception) {
                    failures += "suspend/$source: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            installedPackages.forEach { packageName ->
                listOf("manual_suspended", "remote_suspended").forEach { key ->
                    if (AppStateMemory.originalValue(preferences, packageName, key) != null) {
                        runCatching { AppStateMemory.clearOriginalValue(preferences, packageName, key) }
                    }
                }
            }
            check(failures.isEmpty()) {
                t("שחזור אפליקציות נכשל עבור: ", "App restoration failed for: ") + failures.joinToString("; ")
            }
            t(
                "הופעלו מחדש $restored אפליקציות וכל מקורות ההשעיה של מנעול נוקו. אפליקציות שהמשתמש או היצרן השביתו לא נגעו.",
                "$restored apps were re-enabled and all Manul suspension sources cleared. Apps disabled by the user or OEM were not touched.",
            )
        }

        // 7. Device Owner policies that are not user restrictions.
        steps += step("device_policies", "מדיניות בעל מכשיר נוספת", "Other Device Owner policies", true) {
            if (!deviceOwner) {
                throw FullRestoreSkip(
                    t(
                        "מנעול אינה בעלת מכשיר; אין מדיניות בעל מכשיר שלה לשחרר.",
                        "Manul is not Device Owner; it has no Device Owner policies to release.",
                    ),
                )
            }
            val notes = mutableListOf<String>()
            // Camera: restore the remembered pre-Manul state.
            val cameraTarget = if (preferences.contains("camera_restore_disabled")) {
                preferences.getBoolean("camera_restore_disabled", false)
            } else {
                false
            }
            dpm.setCameraDisabled(admin, cameraTarget)
            check(dpm.getCameraDisabled(admin) == cameraTarget) {
                t("מדיניות המצלמה לא שוחזרה.", "Camera policy was not restored.")
            }
            // Screen capture (Manul's own admin policy only).
            dpm.setScreenCaptureDisabled(admin, false)
            check(!dpm.getScreenCaptureDisabled(admin)) {
                t("חסימת צילום המסך של מנעול לא שוחררה.", "Manul's screen-capture block was not released.")
            }
            // Keyguard + secure-notification flag (other flags preserved).
            check(dpm.setKeyguardDisabled(admin, false)) {
                t("Android לא שחרר את מסך הנעילה.", "Android did not release the keyguard.")
            }
            val keyguardFlags = dpm.getKeyguardDisabledFeatures(admin)
            val clearedFlags = keyguardFlags and
                DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS.inv()
            if (clearedFlags != keyguardFlags) {
                dpm.setKeyguardDisabledFeatures(admin, clearedFlags)
                check(dpm.getKeyguardDisabledFeatures(admin) == clearedFlags) {
                    t("דגל התראות מסך הנעילה לא שוחרר.", "Lockscreen notification flag was not released.")
                }
            }
            // Backup service: restore remembered state (default enabled).
            val backupTarget = if (preferences.contains("backup_restore_enabled")) {
                preferences.getBoolean("backup_restore_enabled", true)
            } else {
                true
            }
            dpm.setBackupServiceEnabled(admin, backupTarget)
            check(dpm.isBackupServiceEnabled(admin) == backupTarget) {
                t("שירות הגיבוי לא שוחזר.", "Backup service was not restored.")
            }
            // Wi-Fi SSID allowlist set by Manul as Device Owner.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                dpm.wifiSsidPolicy != null
            ) {
                dpm.setWifiSsidPolicy(null)
                check(dpm.wifiSsidPolicy == null) {
                    t("רשימת ה-Wi-Fi המותרת לא שוחררה.", "Wi-Fi allowlist was not released.")
                }
                notes += t("רשימת Wi-Fi מותרת שוחררה.", "Wi-Fi allowlist released.")
            }
            // Custom FRP policy.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val frp = runCatching { dpm.getFactoryResetProtectionPolicy(admin) }.getOrNull()
                if (frp?.isFactoryResetProtectionEnabled == true) {
                    dpm.setFactoryResetProtectionPolicy(admin, null)
                    val after = runCatching { dpm.getFactoryResetProtectionPolicy(admin) }.getOrNull()
                    check(after?.isFactoryResetProtectionEnabled != true) {
                        t("מדיניות FRP של מנעול לא שוחררה.", "Manul's FRP policy was not released.")
                    }
                    notes += t("מדיניות FRP שוחררה.", "FRP policy released.")
                }
            }
            // Automatic time / timezone: restore remembered values; the
            // date-time restriction itself is released in the next step.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (preferences.contains("auto_time_restore_enabled")) {
                    dpm.setAutoTimeEnabled(
                        admin, preferences.getBoolean("auto_time_restore_enabled", true),
                    )
                }
                if (preferences.contains("auto_timezone_restore_enabled")) {
                    dpm.setAutoTimeZoneEnabled(
                        admin, preferences.getBoolean("auto_timezone_restore_enabled", true),
                    )
                }
            } else {
                @Suppress("DEPRECATION")
                dpm.setAutoTimeRequired(admin, false)
            }
            check(
                preferences.edit()
                    .remove("camera_restore_disabled")
                    .remove("backup_restore_enabled")
                    .remove("auto_time_restore_enabled")
                    .remove("auto_timezone_restore_enabled")
                    .commit(),
            ) { t("לא ניתן לנקות מצבי שחזור.", "Could not clear restore snapshots.") }
            notes += t(
                "מצלמה, צילום מסך, מסך נעילה, גיבוי ושעה אוטומטית שוחזרו למצב שלפני מנעול.",
                "Camera, screen capture, keyguard, backup and automatic time were restored to their pre-Manul state.",
            )
            notes.joinToString(" ")
        }

        // 8. System restrictions from Manul's manual ledger (and Manul's
        //    preset/remote sources). Other administrators are never touched.
        val manualRestrictions = (
            devicePolicyProtections.mapNotNull { it.restriction } + listOf(
                UserManager.DISALLOW_CONFIG_WIFI,
                UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
                UserManager.DISALLOW_OUTGOING_BEAM,
                UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO,
                UserManager.DISALLOW_CONFIG_DATE_TIME,
                UserManager.DISALLOW_APPS_CONTROL,
                UserManager.DISALLOW_CONFIG_TETHERING,
            )
            ).distinct()
        steps += step("restrictions", "הגבלות מערכת מהספר הידני", "System restrictions from the manual ledger", true) {
            val failures = mutableListOf<String>()
            var released = 0
            manualRestrictions.forEach { restriction ->
                try {
                    if (SettingPolicyEnforcementManager.isManualRestrictionEnabled(appContext, restriction)) {
                        SettingPolicyEnforcementManager.setManualRestriction(appContext, restriction, false)
                        released++
                    }
                    check(
                        !SettingPolicyEnforcementManager.isManualRestrictionEnabled(appContext, restriction),
                    ) { "manual restriction still enabled" }
                } catch (failure: Exception) {
                    failures += "$restriction: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            // Manul's own preset / remote sources, through the same ledger.
            listOf(
                SettingRestrictionSource.PRESET,
                SettingRestrictionSource.REMOTE,
                SettingRestrictionSource.REMOTE_PROTECTION,
            ).forEach { source ->
                try {
                    SettingPolicyEnforcementManager.setSourceRestrictions(appContext, source, emptySet())
                } catch (failure: Exception) {
                    failures += "source/$source: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            // Enforcement switches off, so a later refresh does not re-apply.
            val editor = preferences.edit()
            devicePolicyProtections.forEach { editor.putBoolean(it.id, false) }
            editor.putBoolean("mobile_data", false)
            editor.putBoolean("mobile_networks", false)
            check(editor.commit()) {
                t("לא ניתן לשמור כיבוי הגבלות.", "Could not save restriction shutdown.")
            }
            check(failures.isEmpty()) {
                t("שחרור הגבלות נכשל עבור: ", "Releasing restrictions failed for: ") +
                    failures.joinToString("; ")
            }
            val stillPresent = if (deviceOwner) {
                val current = dpm.getUserRestrictions(admin)
                manualRestrictions.filter { current.getBoolean(it, false) }
            } else {
                emptyList()
            }
            buildString {
                append(
                    t(
                        "שוחררו $released הגבלות מהספר הידני ומקורות מנעול נוקו.",
                        "$released manual-ledger restrictions released and Manul sources cleared.",
                    ),
                )
                if (stillPresent.isNotEmpty()) {
                    append(" ")
                    append(
                        t(
                            "עדיין קיימות במערכת הגבלות ממקור אחר (${stillPresent.joinToString()}); מנעול לא נגעה בהן — רק המנהל שהפעיל אותן יכול לשחרר.",
                            "Restrictions from another source remain (${stillPresent.joinToString()}); Manul did not touch them — only the administrator that set them can release them.",
                        ),
                    )
                }
            }
        }

        // 8b. Radios / rotation that Manul changed: best-effort restore to
        //     the remembered state. Failure here does not block deactivation
        //     because the restrictions locking them are already released.
        steps += step("radios_rotation", "Wi-Fi, נתונים סלולריים, מיקרופון וסיבוב", "Wi-Fi, mobile data, microphone and rotation", false) {
            val notes = mutableListOf<String>()
            if (preferences.contains("wifi_lock_restore_enabled")) {
                val shouldRestore = preferences.getBoolean("wifi_lock_restore_enabled", false)
                val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val wifiLockedByOther = deviceOwner &&
                    dpm.getUserRestrictions(admin).getBoolean(UserManager.DISALLOW_CONFIG_WIFI, false)
                if (shouldRestore && !wifiLockedByOther && !wifi.isWifiEnabled) {
                    @Suppress("DEPRECATION")
                    notes += if (wifi.setWifiEnabled(true)) {
                        t("Wi-Fi הופעל מחדש כפי שהיה.", "Wi-Fi was turned back on as before.")
                    } else {
                        t("לא ניתן להפעיל Wi-Fi אוטומטית; אפשר ידנית בהגדרות.", "Wi-Fi could not be turned on automatically; enable it in Settings.")
                    }
                }
                preferences.edit().remove("wifi_lock_restore_enabled").apply()
            }
            if (preferences.contains("mobile_data_restore_enabled")) {
                val shouldRestore = preferences.getBoolean("mobile_data_restore_enabled", false)
                preferences.edit().remove("mobile_data_restore_enabled").apply()
                if (shouldRestore) {
                    val attempt = runCatching { requestMobileDataOn(appContext) }.getOrNull()
                    notes += when (attempt) {
                        MobileDataAttempt.DISABLED ->
                            t("הנתונים הסלולריים הוחזרו.", "Mobile data was restored.")
                        else ->
                            t("נשלחה בקשת הפעלת נתונים; יש לוודא במכשיר.", "A mobile-data restore request was sent; verify on the device.")
                    }
                }
            }
            if (preferences.contains("microphone_restore_muted")) {
                val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                audio.isMicrophoneMute = preferences.getBoolean("microphone_restore_muted", false)
                preferences.edit().remove("microphone_restore_muted").apply()
                notes += t("המיקרופון שוחזר למצב הקודם.", "Microphone mute was restored.")
            }
            val rotationRestore = when {
                preferences.contains("auto_rotate_restore_value") ->
                    "auto_rotate_restore_value" to preferences.getInt("auto_rotate_restore_value", 1)
                preferences.contains("stage9_original_auto_rotate") ->
                    "stage9_original_auto_rotate" to preferences.getInt("stage9_original_auto_rotate", 1)
                else -> null
            }
            if (rotationRestore != null) {
                if (Settings.System.canWrite(appContext)) {
                    val ok = Settings.System.putInt(
                        appContext.contentResolver,
                        Settings.System.ACCELEROMETER_ROTATION,
                        rotationRestore.second,
                    )
                    if (ok) {
                        preferences.edit()
                            .remove(rotationRestore.first)
                            .remove("stage9_original_user_rotation")
                            .apply()
                        notes += t("סיבוב אוטומטי שוחזר.", "Auto-rotate was restored.")
                    } else {
                        notes += t("שחזור הסיבוב האוטומטי נכשל.", "Auto-rotate restore failed.")
                    }
                } else {
                    notes += t(
                        "לשחזור סיבוב אוטומטי נדרש אישור שינוי הגדרות מערכת; הערך הקודם נשמר.",
                        "Restoring auto-rotate needs the modify-system-settings permission; the previous value was kept.",
                    )
                }
            }
            if (notes.isEmpty()) {
                t("לא היה מצב רדיו/סיבוב לשחזר.", "No radio/rotation state to restore.")
            } else {
                notes.joinToString(" ")
            }
        }

        // 9. Uninstall blocks on other apps (Manul's own Device Owner blocks).
        steps += step("uninstall_blocks", "חסימות הסרה של אפליקציות אחרות", "Uninstall blocks on other apps", true) {
            if (!deviceOwner) {
                throw FullRestoreSkip(
                    t(
                        "מנעול אינה בעלת מכשיר; אין חסימות הסרה שלה לשחרר.",
                        "Manul is not Device Owner; it has no uninstall blocks to release.",
                    ),
                )
            }
            val failures = mutableListOf<String>()
            var released = 0
            installedPackages.filter { it != appContext.packageName }.forEach { packageName ->
                try {
                    if (dpm.isUninstallBlocked(admin, packageName)) {
                        dpm.setUninstallBlocked(admin, packageName, false)
                        check(!dpm.isUninstallBlocked(admin, packageName)) { "still blocked" }
                        released++
                    }
                    if (AppStateMemory.originalValue(preferences, packageName, "uninstall_blocked") != null) {
                        runCatching {
                            AppStateMemory.setUninstallBlocked(preferences, packageName, false, true)
                            AppStateMemory.clearOriginalValue(preferences, packageName, "uninstall_blocked")
                        }
                    }
                } catch (failure: Exception) {
                    failures += "$packageName: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            check(failures.isEmpty()) {
                t("שחרור חסימות הסרה נכשל עבור: ", "Releasing uninstall blocks failed for: ") +
                    failures.joinToString("; ")
            }
            t("שוחררו $released חסימות הסרה.", "$released uninstall blocks released.")
        }

        // 10. Manul's self uninstall block, last, so the app stays
        //     protected until everything else is restored.
        steps += step("self_uninstall", "חסימת הסרה עצמית של מנעול", "Manul self uninstall block", true) {
            check(preferences.edit().putBoolean("self_protection_consent", false).commit()) {
                t("לא ניתן לשמור כיבוי הגנה עצמית.", "Could not save self-protection shutdown.")
            }
            if (!deviceOwner) {
                throw FullRestoreSkip(
                    t(
                        "מנעול אינה בעלת מכשיר; אין חסימת הסרה עצמית שלה. אם עדיין אי אפשר להסיר אותה, מנהל אחר חוסם.",
                        "Manul is not Device Owner; it has no self uninstall block. If it still cannot be removed, another administrator is blocking it.",
                    ),
                )
            }
            dpm.setUninstallBlocked(admin, appContext.packageName, false)
            check(!dpm.isUninstallBlocked(admin, appContext.packageName)) {
                t("חסימת ההסרה העצמית עדיין פעילה.", "The self uninstall block is still active.")
            }
            runCatching {
                AppStateMemory.clearOriginalValue(preferences, appContext.packageName, "self_uninstall_blocked")
            }
            t("מנעול ניתנת כעת להסרה (מצידה).", "Manul can now be uninstalled (from its side).")
        }

        // 11. Final verification of the invariants that would trap the user
        //     if the admin role were removed now.
        steps += step("verification", "אימות סופי לפני ביטול ניהול", "Final verification before deactivation", true) {
            val problems = mutableListOf<String>()
            if (AppLockStore.isEnabled(preferences)) problems += t("נעילת אפליקציות פעילה", "app lock on")
            if (AppStopBlock.isEnabled(preferences)) problems += t("חסימת עצירה פעילה", "app-stop block on")
            if (ManulHomeLauncher.isActive(preferences)) problems += t("לאונצ'ר מנעול פעיל", "Manul launcher active")
            if (ManulHomeLauncher.isDefaultHome(appContext)) problems += t("מנעול היא מסך הבית", "Manul is Home")
            if (preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)) {
                problems += t("סינון DNS פעיל", "DNS filtering on")
            }
            if (deviceOwner) {
                if (dpm.getAlwaysOnVpnPackage(admin) == appContext.packageName) {
                    problems += t("Always-on VPN של מנעול", "Manul Always-on VPN")
                }
                if (dpm.isUninstallBlocked(admin, appContext.packageName)) {
                    problems += t("הסרת מנעול חסומה", "Manul uninstall blocked")
                }
                if (runCatching { dpm.isApplicationHidden(admin, "com.android.settings") }
                        .getOrDefault(false)
                ) {
                    problems += t("הגדרות Android מוסתרות", "Android Settings hidden")
                }
                val stillManual = manualRestrictions.filter {
                    SettingPolicyEnforcementManager.isManualRestrictionEnabled(appContext, it)
                }
                if (stillManual.isNotEmpty()) {
                    problems += t(
                        "הגבלות ידניות פעילות: ${stillManual.joinToString()}",
                        "manual restrictions active: ${stillManual.joinToString()}",
                    )
                }
            }
            check(problems.isEmpty()) {
                t("נמצאו בעיות: ", "Problems found: ") + problems.joinToString("; ")
            }
            t("כל הבדיקות הקריטיות עברו.", "All critical checks passed.")
        }

        // 12. Honest limits: what a restore deliberately does not do.
        steps += step("notes", "מה לא שונה", "What was not changed", false) {
            throw FullRestoreSkip(
                t(
                    "סיסמאות, שירותי נגישות, הרשאות (VPN/שכבה/סוללה), תעודת NetFree, לוחות זמנים, פריסטים וניהול מרחוק לא נמחקו. אם ביטול הניהול לא יושלם, לוח זמנים/פריסט/פקודה מרחוק עלולים להפעיל הגבלות מחדש. מדיניות של Switch, SecureGuard או מנהל אחר לא נגעו בה.",
                    "Passwords, Accessibility services, permissions (VPN/overlay/battery), the NetFree certificate, schedules, presets and remote management were not deleted. If deactivation is not completed, a schedule/preset/remote command may re-apply restrictions. Policies owned by Switch, SecureGuard or another administrator were not touched.",
                ),
            )
        }

        val report = FullRestoreReport(steps, deviceOwner, profileOwner, adminActive, hebrew)
        (appContext as? ManulApplication)?.recordLog(
            if (report.canDeactivate) "INFO" else "ERROR",
            "שחזור מלא לפני ביטול ניהול: " + steps.joinToString { "${it.id}=${it.status}" },
        )
        return report
    }

    /**
     * Deactivates Manul's administration after a clean restore.
     * Refuses (failed step, nothing changed) when a critical restore step
     * failed, when Manul is a profile owner, or when Device Owner release
     * would be unsafe (secondary users / work profile present).
     */
    fun deactivateAdministration(context: Context, report: FullRestoreReport): FullRestoreStep {
        val appContext = context.applicationContext
        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val hebrew = report.hebrew
        fun t(he: String, en: String): String = if (hebrew) he else en
        fun result(status: FullRestoreStatus, detail: String) = FullRestoreStep(
            "deactivate", "ביטול ניהול / שחרור בעלות", "Deactivate administration / release ownership",
            true, status, detail,
        )
        if (!report.canDeactivate) {
            return result(
                FullRestoreStatus.FAILED,
                t(
                    "הביטול נעצר: שלב קריטי בשחזור נכשל (${report.criticalFailures.joinToString { it.title(hebrew) }}). הניהול לא בוטל.",
                    "Deactivation stopped: a critical restore step failed (${report.criticalFailures.joinToString { it.title(hebrew) }}). Administration was not deactivated.",
                ),
            )
        }
        return try {
            when {
                dpm.isProfileOwnerApp(appContext.packageName) -> result(
                    FullRestoreStatus.FAILED,
                    t(
                        "מנעול היא בעלת פרופיל עבודה; שחרור בעלות פרופיל אינו מתבצע כאן. יש להסיר את פרופיל העבודה דרך הגדרות Android.",
                        "Manul is a work-profile owner; profile ownership is not released here. Remove the work profile in Android Settings.",
                    ),
                )
                dpm.isDeviceOwnerApp(appContext.packageName) -> {
                    val userManager =
                        appContext.getSystemService(Context.USER_SERVICE) as UserManager
                    val profiles = userManager.userProfiles.size
                    if (profiles > 1) {
                        result(
                            FullRestoreStatus.FAILED,
                            t(
                                "שחרור בעלות לא בוצע: קיימים $profiles פרופילי משתמש/עבודה. Android אינו מאפשר לשחרר בעל מכשיר שעדיין בעל משתמשים נוספים; יש להסיר אותם קודם בהגדרות. השחזור עצמו הושלם.",
                                "Ownership was not released: $profiles user/work profiles exist. Android does not allow clearing a Device Owner that still owns other users; remove them first in Settings. The restore itself completed.",
                            ),
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        dpm.clearDeviceOwnerApp(appContext.packageName)
                        check(!dpm.isDeviceOwnerApp(appContext.packageName)) {
                            t(
                                "Android לא שחרר את בעלות המכשיר; מנעול עדיין בעלת המכשיר.",
                                "Android did not release Device Owner; Manul is still the Device Owner.",
                            )
                        }
                        val remainingAdmin = activeManulAdminComponent(appContext)
                        if (remainingAdmin != null) {
                            dpm.removeActiveAdmin(remainingAdmin)
                            result(
                                FullRestoreStatus.SUCCESS,
                                t(
                                    "בעלות המכשיר שוחררה ואומתה. נשלחה גם בקשת ביטול מנהל רגיל; Android עשוי לבקש אישור.",
                                    "Device Owner was released and verified. A standard admin removal was also requested; Android may ask for confirmation.",
                                ),
                            )
                        } else {
                            result(
                                FullRestoreStatus.SUCCESS,
                                t(
                                    "בעלות המכשיר שוחררה ואומתה; למנעול אין עוד הרשאת מנהל.",
                                    "Device Owner was released and verified; Manul no longer has admin permission.",
                                ),
                            )
                        }
                    }
                }
                else -> {
                    val activeAdmin = activeManulAdminComponent(appContext)
                    if (activeAdmin == null) {
                        result(
                            FullRestoreStatus.SKIPPED,
                            t(
                                "למנעול אין הרשאת מנהל פעילה; אין מה לבטל.",
                                "Manul has no active admin permission; nothing to deactivate.",
                            ),
                        )
                    } else {
                        dpm.removeActiveAdmin(activeAdmin)
                        result(
                            FullRestoreStatus.SUCCESS,
                            t(
                                "נשלחה בקשת ביטול ניהול של מנעול בלבד; Android עשוי לבקש אישור. זה אינו מסיר את Switch או SecureGuard.",
                                "A deactivation request for Manul only was sent; Android may ask for confirmation. This does not remove Switch or SecureGuard.",
                            ),
                        )
                    }
                }
            }
        } catch (failure: Exception) {
            result(
                FullRestoreStatus.FAILED,
                failure.localizedMessage ?: failure.javaClass.simpleName,
            )
        }
    }
}

/**
 * Shared UI: confirm -> master password (only when one is set) -> full
 * restore with a per-step report -> deactivation, which stays blocked
 * while a critical step failed. Used by the administration card in
 * MainActivity and by InstallationManagementScreen.
 */
@Composable
internal fun FullRestoreSection(
    hebrew: Boolean,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as ManulApplication
    val preferences = app.securePreferences
    val passwordManager = remember(preferences) {
        PasswordManager(EncryptedPasswordStore(preferences))
    }
    val scope = rememberCoroutineScope()
    var showConfirm by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<FullRestoreReport?>(null) }
    var deactivation by remember { mutableStateOf<FullRestoreStep?>(null) }

    fun runRestore() {
        if (busy) return
        busy = true
        report = null
        deactivation = null
        // If this activity is pinned, release Lock Task on the main thread
        // before the background restore verifies it is gone.
        (context as? Activity)?.let { activity ->
            val activityManager =
                activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            if (activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
                runCatching { activity.stopLockTask() }
            }
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                FullRestore.restore(context, preferences, hebrew)
            }
            report = result
            busy = false
            onFinished()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (hebrew) {
                "שחזור מלא מכבה ומשחזר את מה שמנעול הפעילה — הגבלות מהספר הידני, חסימת עצירה, נעילת אפליקציות, לאונצ'ר/קיוסק וחזרה למסך הבית המקורי, VPN/DNS, אפליקציות מוסתרות/מושבתות וחסימת הסרה עצמית — ורק אז מאפשר ביטול ניהול. מדיניות של מנהל אחר (Switch/SecureGuard) לא נגעו בה."
            } else {
                "Full restore turns off and restores what Manul enabled — manual-ledger restrictions, app-stop block, app lock, launcher/kiosk with return to the original Home, VPN/DNS, hidden/disabled apps and the self uninstall block — and only then allows deactivation. Another administrator's policy (Switch/SecureGuard) is not touched."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        Button(
            onClick = { showConfirm = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (busy) {
                    if (hebrew) "משחזר…" else "Restoring…"
                } else if (hebrew) {
                    "שחזור מלא ואז ביטול ניהול"
                } else {
                    "Full restore, then deactivate"
                },
            )
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text(if (hebrew) "שחזור מלא לפני ביטול ניהול?" else "Full restore before deactivation?") },
            text = {
                Text(
                    if (hebrew) {
                        "כל ההגנות של מנעול יכובו וישוחזרו לפי הדוח שיוצג, כולל חזרה למסך הבית המקורי והצגת אפליקציות מוסתרות. סיסמאות והגדרות נשמרות. אם שלב קריטי ייכשל, ביטול הניהול ייעצר. בבעלות מכשיר, שחרור הבעלות ינוסה רק אחרי שחזור נקי ורק כשאין פרופילי משתמש נוספים; אם Android יסרב, יוצג זאת בכנות."
                    } else {
                        "All Manul protections will be turned off and restored per the report shown, including returning to the original Home and unhiding apps. Passwords and settings are kept. If a critical step fails, deactivation stops. As Device Owner, ownership release is attempted only after a clean restore and only with no extra user profiles; if Android refuses, that is reported honestly."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirm = false
                    if (passwordManager.hasMasterPassword) showPassword = true else runRestore()
                }) { Text(if (hebrew) "המשך" else "Continue") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) {
                    Text(if (hebrew) "ביטול" else "Cancel")
                }
            },
        )
    }

    if (showPassword) {
        PasswordModal(
            title = if (hebrew) "סיסמת מנהל" else "Master password",
            hebrew = hebrew,
            onDismiss = { showPassword = false },
            onSubmit = { secret, _ ->
                if (passwordManager.verifyMasterPassword(secret)) {
                    showPassword = false
                    runRestore()
                    null
                } else {
                    val waitSeconds = (passwordManager.masterLockRemainingMillis() + 999L) / 1000L
                    when {
                        waitSeconds > 0 && hebrew -> "יותר מדי ניסיונות. נסו שוב בעוד $waitSeconds שניות."
                        waitSeconds > 0 -> "Too many attempts. Try again in $waitSeconds seconds."
                        hebrew -> "סיסמה שגויה."
                        else -> "Incorrect password."
                    }
                }
            },
        )
    }

    report?.let { currentReport ->
        val allSteps = currentReport.steps + listOfNotNull(deactivation)
        AlertDialog(
            onDismissRequest = { report = null },
            title = {
                Text(
                    if (hebrew) "דוח שחזור מלא" else "Full restore report",
                )
            },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!currentReport.canDeactivate) {
                        Text(
                            if (hebrew) {
                                "שלב קריטי נכשל — ביטול הניהול נעצר כדי לא להשאיר מדיניות בלי מנהל שיכול לשחרר אותה. תקנו ונסו שוב."
                            } else {
                                "A critical step failed — deactivation is stopped so policy is not left without an admin able to release it. Fix and retry."
                            },
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    allSteps.forEach { step ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                when (step.status) {
                                    FullRestoreStatus.SUCCESS -> "✓"
                                    FullRestoreStatus.SKIPPED -> "–"
                                    FullRestoreStatus.FAILED -> "✗"
                                },
                                color = when (step.status) {
                                    FullRestoreStatus.SUCCESS -> MaterialTheme.colorScheme.primary
                                    FullRestoreStatus.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
                                    FullRestoreStatus.FAILED -> MaterialTheme.colorScheme.error
                                },
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    step.title(hebrew) +
                                        if (step.critical) {
                                            if (hebrew) " (קריטי)" else " (critical)"
                                        } else {
                                            ""
                                        },
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    step.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                when {
                    deactivation?.status == FullRestoreStatus.FAILED -> {
                        TextButton(onClick = { report = null }) {
                            Text(if (hebrew) "סגירה" else "Close")
                        }
                    }
                    deactivation != null -> {
                        TextButton(onClick = {
                            runCatching { context.startActivity(ManulHomeLauncher.stockHomeIntent()) }
                            report = null
                        }) {
                            Text(if (hebrew) "מעבר למסך הבית" else "Go to Home")
                        }
                    }
                    currentReport.canDeactivate -> {
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                busy = true
                                scope.launch {
                                    val step = withContext(Dispatchers.IO) {
                                        FullRestore.deactivateAdministration(context, currentReport)
                                    }
                                    deactivation = step
                                    busy = false
                                    onFinished()
                                }
                            },
                        ) {
                            Text(
                                when {
                                    currentReport.deviceOwner && hebrew -> "שחרור בעלות וביטול ניהול"
                                    currentReport.deviceOwner -> "Release ownership & deactivate"
                                    hebrew -> "ביטול ניהול עכשיו"
                                    else -> "Deactivate now"
                                },
                            )
                        }
                    }
                    else -> {
                        TextButton(onClick = { report = null }) {
                            Text(if (hebrew) "סגירה" else "Close")
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { report = null }) {
                    Text(if (hebrew) "סגירה" else "Close")
                }
            },
        )
    }
}
