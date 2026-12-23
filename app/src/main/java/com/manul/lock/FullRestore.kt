package com.manul.lock

import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.media.AudioManager
import android.net.Uri
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Full restore before deactivating Manul's administration. Always available
 * in Settings (and in the installation-management screen), behind a
 * confirmation and the master password when one is set. Its job is to turn
 * off and undo everything Manul itself turned on, so nothing Manul did is
 * left orphaned once the admin role is gone.
 *
 * Scope and safety rules:
 *  - Automation is switched off first (schedules, presets, daily quotas,
 *    geofence zones, Shabbat preset and the remote_block_* switches), so
 *    nothing re-applies a restriction during or after the restore. The
 *    definitions themselves are kept, disabled; they are not deleted.
 *  - The app-stop block is turned off before the App Info guard lists
 *    (SETTINGS_PREFIX) are cleared, because turning it off restores the
 *    exact snapshot it took from those lists.
 *  - Only enforcement that Manul itself turned on is turned off / restored.
 *    User restrictions are released through Manul's own ledgers
 *    ([SettingPolicyEnforcementManager] manual + Manul source ledgers and
 *    [PolicyEnforcementManager] suspension sources), never by clearing
 *    restrictions wholesale, so a policy owned by another administrator
 *    (for example Switch or SecureGuard) is not touched. Disabled apps are
 *    restored only when [AppStateMemory] recorded the original enabled
 *    state, so apps the user or the OEM disabled are left alone (no
 *    over-restore without a ledger). Hidden / uninstall-blocked packages
 *    are released while Manul is Device Owner or Profile Owner, because
 *    only that owner role could have set them through Manul's admin
 *    component (including remote hide, which has no ledger entry); leaving
 *    them would trap the user once ownership is gone. If a restriction is
 *    still present after Manul's ledger entry is released, the report says
 *    so instead of claiming it was removed.
 *  - A failed package scan is a critical failure in every step that needs
 *    the package list, never an empty "nothing to do" result.
 *  - VPN, watermark and watchdog shutdown is verified against the running
 *    services list, not assumed from stopService returning.
 *  - Radio/rotation snapshots are removed only after the restore is
 *    verified; an unverified restore keeps its snapshot for a retry and is
 *    reported as partial. Both accelerometer rotation and user rotation
 *    are restored.
 *  - NetFree CA certificates in the user store are removed one after
 *    another while Manul is Device/Profile Owner, re-scanning after each
 *    removal. Without ownership Android allows no automatic removal, so
 *    the report says so and offers a button to the security settings.
 *    System-store copies cannot be removed by any app and are only
 *    reported. There is no fingerprint ledger distinguishing a certificate
 *    Manul installed from one installed manually or by another provider,
 *    so every user-store NetFree CA is treated the same way the existing
 *    certificate screen treats them.
 *  - Manul's own runtime permissions are revoked where Android allows it:
 *    revokeSelfPermissionsOnKill on API 31+ (effective when the process is
 *    killed), or a DevicePolicyManager denied grant state for an owner on
 *    older versions. Special access that Android does not let an app
 *    revoke for itself (Accessibility services, overlay, usage access,
 *    VPN consent, exact alarms, notification listener, write-settings,
 *    battery-optimization exemption, install-packages) is reported
 *    honestly with a button to the relevant system screen for each grant
 *    that is still present.
 *  - Configuration and data are kept: passwords, selections, lists,
 *    schedule/preset/quota/zone definitions and the remote-management
 *    pairing are not deleted. The report states this explicitly.
 *    Uninstalling Manul afterwards deletes its data like any app.
 *  - Every step is reported as success / partial / skipped / failed.
 *    Deactivation ([deactivateAdministration]) refuses to run while any
 *    critical step failed or while Manul is a Profile Owner (Android has
 *    no API to release profile ownership; the work profile must be removed
 *    in Settings), re-verifies the restored state before it acts, and
 *    re-verifies ownership/admin afterwards: success is claimed only when
 *    the role is verified gone, a sent-but-unconfirmed removal is
 *    reported as partial.
 *  - Device Owner release is attempted only after a clean critical
 *    restore, only for Manul's own package, and only when there is a
 *    single user profile (Android refuses to clear a Device Owner that
 *    still owns secondary users / a work profile). This path has not been
 *    verified on a physical device yet.
 */
internal enum class FullRestoreStatus { SUCCESS, PARTIAL, SKIPPED, FAILED }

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

/** A system screen the user can open to finish a manual-only cleanup. */
internal data class FullRestoreManualAction(
    val id: String,
    val titleHe: String,
    val titleEn: String,
    val action: String,
    val packageUri: Boolean,
) {
    fun title(hebrew: Boolean): String = if (hebrew) titleHe else titleEn
}

internal data class FullRestoreReport(
    val steps: List<FullRestoreStep>,
    val deviceOwner: Boolean,
    val profileOwner: Boolean,
    val adminActive: Boolean,
    val hebrew: Boolean,
    val manualActions: List<FullRestoreManualAction> = emptyList(),
) {
    val criticalFailures: List<FullRestoreStep>
        get() = steps.filter { it.critical && it.status == FullRestoreStatus.FAILED }

    /**
     * Deactivation may proceed only when no critical step failed and Manul
     * is not a Profile Owner (profile ownership cannot be released here).
     */
    val canDeactivate: Boolean get() = criticalFailures.isEmpty() && !profileOwner
}

private class FullRestoreSkip(val detail: String) : Exception(detail)

private data class FullRestoreOutcome(val status: FullRestoreStatus, val detail: String)

private fun fullRestoreSuccess(detail: String) =
    FullRestoreOutcome(FullRestoreStatus.SUCCESS, detail)

private fun fullRestorePartial(detail: String) =
    FullRestoreOutcome(FullRestoreStatus.PARTIAL, detail)

internal object FullRestore {

    /** Guard switches cleared by the guards step and re-checked at the end. */
    private val guardBooleanKeys = listOf(
        "disable_archive",
        "force_stop_clear",
        "open_app",
        "watermark",
        "incoming_calls",
        "play_store_disabled",
        "play_store_hidden",
    )

    private val parentalBooleanKeys = listOf(
        ParentalControlPreferences.WHATSAPP_FILTER,
        ParentalControlPreferences.WHATSAPP_CHANNELS,
        ParentalControlPreferences.WHATSAPP_STATUS,
        ParentalControlPreferences.WEBVIEW,
        ParentalControlPreferences.VIDEO,
        ParentalControlPreferences.EXTERNAL_VIDEO,
        ParentalControlPreferences.SHORTS,
        ParentalControlPreferences.REELS,
    )

    private val vpnBooleanKeys = listOf(
        DnsFilterPolicy.PREF_MASTER,
        DnsFilterPolicy.PREF_STRICT_NETFREE,
        DnsFilterPolicy.PREF_ALWAYS_ON,
        DnsFilterPolicy.PREF_BLOCK_HOTSPOT,
        DnsFilterPolicy.PREF_FILTER_HOTSPOT,
        DnsFilterPolicy.PREF_FULL_TRAFFIC,
        PrivateDnsManager.PREF_ENABLED,
        "dns_filter_safe_search",
    )

    /** Every restriction Manul can put in its manual ledger. */
    private fun manualRestrictions(): List<String> = (
        devicePolicyProtections.mapNotNull { it.restriction } + listOf(
            UserManager.DISALLOW_CONFIG_WIFI,
            UserManager.DISALLOW_CONFIG_BLUETOOTH,
            UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
            UserManager.DISALLOW_OUTGOING_BEAM,
            UserManager.DISALLOW_CONFIG_DATE_TIME,
            // The global uninstall restriction is separate from
            // setUninstallBlocked(packageName), so it must be included
            // explicitly in the full-restore restriction ledger.
            UserManager.DISALLOW_UNINSTALL_APPS,
            UserManager.DISALLOW_APPS_CONTROL,
            UserManager.DISALLOW_CONFIG_TETHERING,
        ) + if (Build.VERSION.SDK_INT >= 35) {
            listOf(UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO)
        } else {
            emptyList()
        }
        ).distinct()

    private fun suspensionSources(): List<RestrictionSource> = listOf(
        RestrictionSource.MANUAL,
        RestrictionSource.SCHEDULE,
        RestrictionSource.PRESET,
        RestrictionSource.QUOTA,
        RestrictionSource.SHABBAT,
        RestrictionSource.GEOFENCE,
        RestrictionSource.REMOTE,
        RestrictionSource.ACCESSIBILITY_WATCHDOG,
    )

    private fun settingSources(): List<SettingRestrictionSource> = listOf(
        SettingRestrictionSource.PRESET,
        SettingRestrictionSource.REMOTE,
        SettingRestrictionSource.REMOTE_PROTECTION,
    )

    /**
     * Installed packages with MATCH_ALL (keeps owner-hidden packages
     * visible). Null plus an error message when the scan failed or came
     * back empty: callers must treat that as a critical failure, never as
     * "no packages".
     */
    private fun scanPackages(context: Context): Pair<List<String>?, String?> = try {
        val packages = (
            context.packageManager
                .getInstalledApplications(
                    PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES,
                )
                .map { it.packageName } +
                manulHiddenAppRecords(context).map { it.packageName }
            ).distinct()
        if (packages.isEmpty()) {
            null to "package scan returned no packages"
        } else {
            packages to null
        }
    } catch (failure: Exception) {
        null to (failure.localizedMessage ?: failure.javaClass.simpleName)
    }

    /** Class names of Manul's own currently running services. */
    @Suppress("DEPRECATION")
    private fun runningServiceNames(context: Context): Set<String> {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return manager.getRunningServices(Int.MAX_VALUE)
            .mapNotNull { it.service?.className }
            .toSet()
    }

    /**
     * Polls until the named services are gone or the timeout passes.
     * Returns the names still running (empty means verified stopped).
     * Blocking: call off the main thread.
     */
    private fun awaitServicesStopped(
        context: Context,
        classNames: Collection<String>,
        timeoutMillis: Long = 3_000L,
    ): List<String> {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (true) {
            val stillRunning = classNames.filter { it in runningServiceNames(context) }
            if (stillRunning.isEmpty() || System.currentTimeMillis() >= deadline) {
                return stillRunning
            }
            try {
                Thread.sleep(100L)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return stillRunning
            }
        }
    }

    private data class AutomationCounts(
        val schedules: Int,
        val presets: Int,
        val quotas: Int,
        val zones: Int,
    ) {
        val total: Int get() = schedules + presets + quotas + zones
    }

    /** Enabled automation definitions still in the database. */
    private fun enabledAutomationCounts(app: ManulApplication): AutomationCounts =
        runBlocking {
            AutomationCounts(
                schedules = app.database.weeklyScheduleDao().getAll()
                    .count { it.schedule.enabled },
                presets = app.database.automationPresetDao().observeAll().first()
                    .count { it.enabled },
                quotas = app.database.dailyQuotaDao().getAll().count { it.enabled },
                zones = app.database.geofenceZoneDao().getAll().count { it.enabled },
            )
        }

    /**
     * Runs the restore in a safe order and returns a per-step report.
     * Blocking work (package scans, policy calls, service polls): call off
     * the main thread. Does not deactivate the admin and does not launch
     * the stock Home; the caller shows the report first, then calls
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
        val owner = deviceOwner || profileOwner
        val adminActive = activeManulAdminComponent(appContext) != null
        val manualActions = mutableListOf<FullRestoreManualAction>()

        fun t(he: String, en: String): String = if (hebrew) he else en

        fun step(
            id: String,
            titleHe: String,
            titleEn: String,
            critical: Boolean,
            block: () -> FullRestoreOutcome,
        ): FullRestoreStep = try {
            val outcome = block()
            FullRestoreStep(id, titleHe, titleEn, critical, outcome.status, outcome.detail)
        } catch (skip: FullRestoreSkip) {
            FullRestoreStep(id, titleHe, titleEn, critical, FullRestoreStatus.SKIPPED, skip.detail)
        } catch (failure: Exception) {
            FullRestoreStep(
                id, titleHe, titleEn, critical, FullRestoreStatus.FAILED,
                failure.localizedMessage ?: failure.javaClass.simpleName,
            )
        }

        val steps = mutableListOf<FullRestoreStep>()

        // 1. Automation off first, so no schedule / preset / quota /
        //    geofence / remote switch re-applies a restriction during or
        //    after the restore. Definitions are kept, disabled.
        steps += step(
            "automation_off",
            "לוחות זמנים, פריסטים, מכסות, אזורי מיקום וחסימות מרחוק",
            "Schedules, presets, quotas, geofences and remote blocks",
            true,
        ) {
            val app = appContext as? ManulApplication ?: throw IllegalStateException(
                t("הקשר האפליקציה אינו זמין.", "Application context is unavailable."),
            )
            val disabledCounts = runBlocking {
                val scheduleDao = app.database.weeklyScheduleDao()
                val schedules = scheduleDao.getAll().filter { it.schedule.enabled }
                schedules.forEach { stored ->
                    scheduleDao.save(
                        stored.schedule.copy(enabled = false), stored.ranges, stored.apps,
                    )
                }
                val quotaDao = app.database.dailyQuotaDao()
                val quotas = quotaDao.getAll().filter { it.enabled }
                quotas.forEach { quotaDao.update(it.copy(enabled = false)) }
                val zoneDao = app.database.geofenceZoneDao()
                val zones = zoneDao.getAll().filter { it.enabled }
                zones.forEach { zoneDao.update(it.copy(enabled = false)) }
                val presetDao = app.database.automationPresetDao()
                val presets = presetDao.observeAll().first().filter { it.enabled }
                presets.forEach { presetDao.update(it.copy(enabled = false)) }
                AutomationCounts(schedules.size, presets.size, quotas.size, zones.size)
            }
            check(
                preferences.edit()
                    .remove(StageTenAutomation.PREF_ACTIVE_PRESET_ID)
                    .remove(StageTenAutomation.PREF_SHABBAT_PRESET_ID)
                    .putBoolean(StageTenAutomation.PREF_SHABBAT_ENABLED, false)
                    .putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet())
                    .putBoolean("remote_block_wifi", false)
                    .putBoolean("remote_block_bluetooth", false)
                    .remove("supabase_remote_schedule_restore_ids")
                    .remove("supabase_remote_maintenance_end")
                    // Stop startup/launcher permission auto-grants before
                    // restoring permissions and releasing Device Owner.
                    .putBoolean(ADMIN_RELEASE_PENDING_PREF, true)
                    .commit(),
            ) { t("לא ניתן לשמור כיבוי אוטומציה.", "Could not save automation shutdown.") }
            // Unregister geofences and cancel the schedule-boundary alarm;
            // with every definition disabled a later refresh computes no
            // restrictions and cancels the alarm itself, so a failure here
            // is reported but does not block the restore.
            val notes = mutableListOf<String>()
            runCatching { GeofenceAutomation.replaceZones(appContext, emptyList()) }
                .onFailure {
                    notes += t(
                        "ביטול רישום אזורי המיקום נכשל (${it.localizedMessage}); האזורים כבויים במסד הנתונים ולכן לא יפעילו הגבלות.",
                        "Geofence unregistration failed (${it.localizedMessage}); the zones are disabled in the database, so they will not apply restrictions.",
                    )
                }
            runCatching {
                val alarms = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val boundary = PendingIntent.getBroadcast(
                    appContext,
                    0,
                    Intent(appContext, ScheduleBoundaryReceiver::class.java)
                        .setAction("com.manul.lock.SCHEDULE_BOUNDARY"),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                alarms.cancel(boundary)
            }.onFailure {
                notes += t(
                    "ביטול אזעקת גבול לוח הזמנים נכשל (${it.localizedMessage}); רענון הבא יבטל אותה כי אין לוח פעיל.",
                    "Cancelling the schedule-boundary alarm failed (${it.localizedMessage}); the next refresh cancels it because no schedule is enabled.",
                )
            }
            // Clear the automation-owned enforcement sources now as well;
            // the later steps clear every source again and verify.
            listOf(
                RestrictionSource.SCHEDULE,
                RestrictionSource.PRESET,
                RestrictionSource.QUOTA,
                RestrictionSource.SHABBAT,
                RestrictionSource.GEOFENCE,
                RestrictionSource.REMOTE,
            ).forEach { source ->
                runCatching {
                    PolicyEnforcementManager.setSourcePackages(appContext, source, emptySet())
                }.onFailure {
                    notes += t(
                        "ניקוי מקור ההשעיה $source נכשל כעת (${it.localizedMessage}); ינוסה שוב בהמשך.",
                        "Clearing suspension source $source failed now (${it.localizedMessage}); it is retried below.",
                    )
                }
            }
            settingSources().forEach { source ->
                runCatching {
                    SettingPolicyEnforcementManager.setSourceRestrictions(
                        appContext, source, emptySet(),
                    )
                }.onFailure {
                    notes += t(
                        "ניקוי מקור ההגבלות $source נכשל כעת (${it.localizedMessage}); ינוסה שוב בהמשך.",
                        "Clearing restriction source $source failed now (${it.localizedMessage}); it is retried below.",
                    )
                }
            }
            val remaining = enabledAutomationCounts(app)
            check(remaining.total == 0) {
                t(
                    "עדיין פעילים: ${remaining.schedules} לוחות זמנים, ${remaining.presets} פריסטים, ${remaining.quotas} מכסות, ${remaining.zones} אזורי מיקום.",
                    "Still enabled: ${remaining.schedules} schedules, ${remaining.presets} presets, ${remaining.quotas} quotas, ${remaining.zones} geofence zones.",
                )
            }
            check(
                !preferences.contains(StageTenAutomation.PREF_ACTIVE_PRESET_ID) &&
                    !preferences.getBoolean("remote_block_wifi", false) &&
                    !preferences.getBoolean("remote_block_bluetooth", false) &&
                    preferences.getStringSet(
                        GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet(),
                    ).orEmpty().isEmpty(),
            ) { t("מתגי אוטומציה עדיין פעילים.", "Automation switches are still on.") }
            val detail = t(
                "כובו ${disabledCounts.schedules} לוחות זמנים, ${disabledCounts.presets} פריסטים, ${disabledCounts.quotas} מכסות ו־${disabledCounts.zones} אזורי מיקום; פריסט פעיל, שבת ו־remote_block כובו. ההגדרות עצמן נשמרו כבויות ולא נמחקו, ולכן שום דבר לא יפעיל הגבלות מחדש.",
                "Disabled ${disabledCounts.schedules} schedules, ${disabledCounts.presets} presets, ${disabledCounts.quotas} quotas and ${disabledCounts.zones} geofence zones; the active preset, Shabbat preset and remote_block switches are off. The definitions are kept disabled, not deleted, so nothing re-applies restrictions.",
            )
            if (notes.isEmpty()) {
                fullRestoreSuccess(detail)
            } else {
                fullRestorePartial(detail + " " + notes.joinToString(" "))
            }
        }

        // 2. AppStopBlock before the App Info guard lists are cleared:
        //    turning it off restores the exact snapshot it took from those
        //    lists, so clearing them first would destroy the snapshot and
        //    then re-add Manul's own rules.
        steps += step("app_stop_block", "חסימת עצירת מנעול מההגדרות", "Block stopping Manul from Settings", true) {
            val wasEnabled = AppStopBlock.isEnabled(preferences)
            AppStopBlock.setEnabled(appContext, preferences, false, hebrew)
            check(!AppStopBlock.isEnabled(preferences)) {
                t("חסימת העצירה עדיין פעילה.", "The app-stop block is still enabled.")
            }
            fullRestoreSuccess(
                if (wasEnabled) {
                    t("החסימה כובתה והמצב הקודם של מידע האפליקציה שוחזר.", "Block turned off; the previous App Info state was restored.")
                } else {
                    t("החסימה לא הייתה פעילה.", "The block was not enabled.")
                },
            )
        }

        // 3. Accessibility-enforced guards and app lock, so nothing keeps
        //    intercepting screens while the rest is restored. Watermark
        //    and watchdog shutdown is verified, not assumed.
        steps += step("guards", "נעילת אפליקציות ושומרי נגישות", "App lock and Accessibility guards", true) {
            AppLockStore.setEnabled(preferences, false)
            val editor = preferences.edit()
                .putBoolean(AppLockStore.KEY_ENABLED, false)
                .putBoolean(AccessibilityWatchdogService.ENABLED, false)
                // Password-settings entry block off too: full restore is
                // already behind master verification, and afterwards entry
                // must be normal again.
                .putBoolean("password_change", false)
            guardBooleanKeys.forEach { editor.putBoolean(it, false) }
            parentalBooleanKeys.forEach { editor.putBoolean(it, false) }
            stageFiveGuardRules.forEach { editor.putBoolean(it.preferenceKey, false) }
            // Manul's App Info accessibility rules (force stop / disable /
            // clear data / uninstall per package) are Manul's own lists.
            ParentalControlPreferences.settingsActions.forEach { action ->
                editor.putStringSet(ParentalControlPreferences.SETTINGS_PREFIX + action, emptySet())
            }
            check(editor.commit()) { t("לא ניתן לשמור את כיבוי השומרים.", "Could not save guard shutdown.") }
            runCatching { appContext.stopService(Intent(appContext, WatermarkOverlayService::class.java)) }
            runCatching { appContext.stopService(Intent(appContext, SingleKioskOverlayService::class.java)) }
            runCatching { appContext.stopService(Intent(appContext, AccessibilityWatchdogService::class.java)) }
            check(!AppLockStore.isEnabled(preferences)) {
                t("נעילת האפליקציות עדיין פעילה.", "App lock is still enabled.")
            }
            val stillGuarded = ParentalControlPreferences.settingsActions.filter { action ->
                preferences.getStringSet(
                    ParentalControlPreferences.SETTINGS_PREFIX + action, emptySet(),
                ).orEmpty().isNotEmpty()
            }
            check(stillGuarded.isEmpty()) {
                t(
                    "רשימות שומרי מידע־האפליקציה עדיין מלאות: ${stillGuarded.joinToString()}",
                    "App Info guard lists are still populated: ${stillGuarded.joinToString()}",
                )
            }
            val stillRunning = awaitServicesStopped(
                appContext,
                listOf(
                    WatermarkOverlayService::class.java.name,
                    AccessibilityWatchdogService::class.java.name,
                ),
            )
            check(stillRunning.isEmpty()) {
                t(
                    "שירותים עדיין רצים אחרי בקשת עצירה: ${stillRunning.joinToString()}",
                    "Services still running after the stop request: ${stillRunning.joinToString()}",
                )
            }
            fullRestoreSuccess(
                t(
                    "נעילת אפליקציות, שומרי הגדרות/תוכן, סימן מים וכלב השמירה כובו ועצירתם אומתה. הבחירות והסיסמאות נשמרו.",
                    "App lock, Settings/content guards, watermark and watchdog are off and their shutdown was verified. Selections and passwords were kept.",
                ),
            )
        }

        // 4. VPN/DNS: release Always-on first (restoring the remembered
        //    previous package), then switch the filters off and stop the
        //    services, so Android does not restart the tunnel. Shutdown of
        //    the VPN and hotspot proxy is verified.
        steps += step("vpn_dns", "VPN מקומי וסינון DNS", "Local VPN and DNS filtering", true) {
            val notes = mutableListOf<String>()
            // System Private DNS Manul set as Device Owner: restore the
            // snapshotted mode/host. This runs with or without
            // ownership: without it, restoreDetailed still verifies the
            // current state (including a manual change in Android
            // Settings), preserves a manual host, and only fails while
            // Manul's own host is still active. An original OFF state
            // restored to opportunistic (the closest state Android
            // allows a Device Owner to set), a discarded corrupt/
            // rejected snapshot, and "nothing of Manul's was active"
            // are completed restores and must not block full restore or
            // deactivation forever; only a real failure blocks, with
            // the switch and snapshot kept for a retry.
            if (preferences.getBoolean(PrivateDnsManager.PREF_ENABLED, false) ||
                preferences.contains(PrivateDnsManager.PREF_RESTORE_MODE)
            ) {
                val restored = PrivateDnsManager.restoreDetailed(
                    appContext, admin, preferences,
                )
                check(restored.outcome != PrivateDnsManager.RestoreOutcome.FAILED) {
                    t(
                        "DNS פרטי של מנעול עדיין פעיל ולא שוחזר למצב הקודם, ולכן ביטול הניהול חסום כדי לא להשאיר אותו תקוע. יש לכבות או לשנות Private DNS בהגדרות Android (רשת ואינטרנט > DNS פרטי) ולהריץ שחזור מלא שוב; המתג והמצב השמור נשמרו לניסיון חוזר.",
                        "Manul's Private DNS is still active and was not restored to the previous state, so deactivation is blocked rather than stranding it. Turn Private DNS off or change it in Android Settings (Network & internet > Private DNS) and run full restore again; the switch and saved state were kept for the retry.",
                    )
                }
                notes += when (restored.outcome) {
                    PrivateDnsManager.RestoreOutcome.RESTORED_EXACT ->
                        t("DNS פרטי שוחזר בדיוק למצב הקודם.", "Private DNS restored exactly to the previous state.")
                    PrivateDnsManager.RestoreOutcome.RESTORED_CLOSEST ->
                        t(
                            "המארח של מנעול אינו פעיל עוד וה־DNS הפרטי הוחזר למצב הקרוב ביותר ש־Android מאפשר (אוטומטי/opportunistic במקום כבוי או במקום מארח קודם שכבר לא מגיש DNS פרטי, או בלי בעלות אי אפשר לקבוע את המצב הקודם בדיוק); זה אינו חוסם את ביטול הניהול.",
                            "Manul's host is no longer active and Private DNS was returned to the closest state Android allows (automatic/opportunistic instead of off or instead of a previous host that no longer serves Private DNS, or the exact previous state cannot be set without ownership); this does not block deactivation.",
                        )
                    PrivateDnsManager.RestoreOutcome.NOTHING_TO_RESTORE ->
                        t(
                            "לא היה DNS פרטי של מנעול לשחזר.",
                            "There was no Manul Private DNS to restore.",
                        )
                    PrivateDnsManager.RestoreOutcome.FAILED ->
                        t("DNS פרטי לא שוחזר.", "Private DNS was not restored.")
                }
                if (restored.snapshotDiscarded) {
                    notes += t(
                        "המצב השמור של ה־DNS הפרטי היה פגום או נדחה על ידי Android ולכן נמחק, במקום לחסום כל שחזור עתידי.",
                        "The saved Private DNS state was corrupt or rejected by Android and was discarded, instead of blocking every future restore.",
                    )
                }
                if (restored.manualHostPreserved) {
                    notes += t(
                        "מארח DNS פרטי שנקבע ידנית לא נדרס.",
                        "A manually set Private DNS host was not overridden.",
                    )
                }
            }
            if (owner) {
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
                    "מנעול אינה בעלת מכשיר/פרופיל, לכן אין Always-on VPN שלה לשחרר.",
                    "Manul is not Device/Profile Owner, so it has no Always-on VPN to release.",
                )
            }
            val editor = preferences.edit()
                .remove("always_on_vpn_restore_package")
                .remove("dns_strict_owns_master")
            // PrivateDnsManager.PREF_ENABLED is deliberately excluded
            // from this blanket clearing: restoreDetailed above already
            // cleared it on a completed restore, and on failure this
            // step has already thrown with the switch kept truthfully
            // on while Manul's host is still active.
            vpnBooleanKeys
                .filter { it != PrivateDnsManager.PREF_ENABLED }
                .forEach { editor.putBoolean(it, false) }
            check(editor.commit()) {
                t("לא ניתן לשמור את כיבוי הסינון.", "Could not save DNS filter shutdown.")
            }
            runCatching {
                appContext.startService(
                    Intent(appContext, ManulVpnService::class.java)
                        .setAction(ManulVpnService.ACTION_STOP),
                )
            }
            runCatching { appContext.stopService(Intent(appContext, ManulVpnService::class.java)) }
            runCatching { HotspotFilterProxyService.sync(appContext) }
            runCatching { appContext.stopService(Intent(appContext, HotspotFilterProxyService::class.java)) }
            val stillRunning = awaitServicesStopped(
                appContext,
                listOf(
                    ManulVpnService::class.java.name,
                    HotspotFilterProxyService::class.java.name,
                ),
            )
            check(stillRunning.isEmpty()) {
                t(
                    "שירותי VPN/נקודה חמה עדיין רצים אחרי בקשת עצירה: ${stillRunning.joinToString()}",
                    "VPN/hotspot services still running after the stop request: ${stillRunning.joinToString()}",
                )
            }
            notes += t(
                "הסינון כובה ועצירת שירותי ה־VPN והנקודה החמה אומתה; הרשאת ה־VPN עצמה מדווחת בשלב ההרשאות המיוחדות.",
                "Filtering is off and VPN/hotspot service shutdown was verified; the VPN permission itself is reported in the special-access step.",
            )
            fullRestoreSuccess(notes.joinToString(" "))
        }

        // 5. Launcher/kiosk: turn every Manul Home mode off, restore the
        //    original Home app and release Manul's Lock Task entries.
        //    The stock Home is not launched yet, so the report stays visible.
        steps += step("launcher_kiosk", "לאונצ'ר, קיוסק ומסך בית מקורי", "Launcher, kiosk and original Home", true) {
            val wasActive = ManulHomeLauncher.isActive(preferences)
            check(
                preferences.edit()
                    .putBoolean(ManulHomeLauncher.SINGLE_KIOSK_ACTIVE, false)
                    .putBoolean(ManulHomeLauncher.MULTI_KIOSK_ACTIVE, false)
                    .putBoolean(ManulHomeLauncher.CONSOLE_ENABLED, false)
                    .putBoolean(ManulHomeLauncher.HOME_EXIT_OVERRIDE, false)
                    .remove(ManulHomeLauncher.SCHEDULED_HOME_MODE)
                    .putBoolean("stage9_status_bar_disabled", false)
                    .commit(),
            ) { t("לא ניתן לשמור את יציאת הקיוסק.", "Could not save kiosk exit.") }
            // reconcile() restores the remembered original Home (Device
            // Owner), removes only Manul-owned Lock Task packages and
            // broadcasts stop-lock-task to Manul Home. The HOME
            // component stays enabled on purpose (a disabled one cannot
            // be granted the role again); without Device Owner the
            // check below honestly asks the user to pick another Home
            // app in Android Settings and retry.
            ManulHomeLauncher.reconcile(appContext, preferences)
            LauncherSettingsProfile.clear(preferences)
            if (owner) {
                check(dpm.setStatusBarDisabled(admin, false)) {
                    t("Android לא שחרר את שורת המצב.", "Android did not release the status bar.")
                }
                // The Lock Task list is Manul's own admin policy; clear any
                // entries reconcile() left (for example set without the
                // owned-packages ledger) so none survive deactivation.
                if (dpm.getLockTaskPackages(admin).isNotEmpty()) {
                    dpm.setLockTaskPackages(admin, emptyArray())
                }
                val remainingLockTask = dpm.getLockTaskPackages(admin)
                check(remainingLockTask.isEmpty()) {
                    t(
                        "רשומות Lock Task של מנעול עדיין קיימות: ${remainingLockTask.joinToString()}",
                        "Manul Lock Task entries remain: ${remainingLockTask.joinToString()}",
                    )
                }
            }
            check(!ManulHomeLauncher.isActive(preferences)) {
                t("מצב לאונצ'ר של מנעול עדיין פעיל.", "A Manul Home mode is still active.")
            }
            if (ManulHomeLauncher.isDefaultHome(appContext)) {
                // Without ownership Android cannot hand Home back silently.
                // Open the exact selection screen now (plus the full-screen
                // prompt if background start is blocked), then fail this
                // step honestly until the user picks the normal Home and
                // retries; never report restore success while Manul is
                // still the default.
                runCatching { ManulHomeLauncher.openNormalHomeSelection(context) }
            }
            check(!ManulHomeLauncher.isDefaultHome(appContext)) {
                t(
                    "מנעול עדיין מוגדרת כמסך הבית. נפתח מסך בחירת מסך הבית של Android; בחרו את מסך הבית הרגיל ונסו שוב.",
                    "Manul is still the default Home app. Android Home selection was opened; choose the normal Home app and retry.",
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
            fullRestoreSuccess(
                if (wasActive) {
                    t("הקיוסק/לאונצ'ר כובה ומסך הבית המקורי שוחזר.", "Kiosk/launcher off; the original Home app was restored.")
                } else {
                    t("לא היה לאונצ'ר פעיל; מסך הבית אינו של מנעול.", "No launcher was active; Home is not Manul.")
                },
            )
        }

        // Installed packages once, reused by the app-state steps. A failed
        // scan is critical in each of those steps, never "nothing to do".
        val (installedPackages, packageScanError) = scanPackages(appContext)

        fun requirePackages(): List<String> = installedPackages ?: throw IllegalStateException(
            t(
                "סריקת האפליקציות נכשלה ($packageScanError); לא ניתן לוודא שחזור ולכן ביטול הניהול נעצר.",
                "Package scan failed ($packageScanError); restoration cannot be verified, so deactivation is stopped.",
            ),
        )

        // 6. Hidden apps: only the Device/Profile Owner could hide them
        //    through Manul's admin (including remote hide, which has no
        //    ledger entry), so while Manul holds that role every hidden
        //    package is shown again (including Settings and Manul itself).
        steps += step("hidden_apps", "אפליקציות מוסתרות", "Hidden apps", true) {
            val packages = requirePackages()
            if (!owner) {
                throw FullRestoreSkip(
                    t(
                        "מנעול אינה בעלת מכשיר/פרופיל; הסתרה דרכה אינה פעילה כעת ולא נגענו באפליקציות מוסתרות של מנהל אחר.",
                        "Manul is not Device/Profile Owner; hiding through it is not active and another administrator's hidden apps were not touched.",
                    ),
                )
            }
            val failures = mutableListOf<String>()
            var restored = 0
            (packages + manulHiddenAppRecords(appContext).map { it.packageName })
                .distinct()
                .forEach { packageName ->
                try {
                    if (dpm.isApplicationHidden(admin, packageName) ||
                        isInHiddenAppLedger(appContext, packageName)
                    ) {
                        setManulApplicationHidden(
                            appContext,
                            packageName,
                            hidden = false,
                            source = HiddenAppSources.MANUAL,
                        )
                        restored++
                    }
                    if (AppStateMemory.originalValue(preferences, packageName, "hidden") != null) {
                        AppStateMemory.setHidden(preferences, packageName, false, true)
                        AppStateMemory.clearOriginalValue(preferences, packageName, "hidden")
                    }
                } catch (failure: Exception) {
                    failures += "$packageName: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            check(failures.isEmpty()) {
                t("הצגת אפליקציות נכשלה עבור: ", "Unhiding failed for: ") + failures.joinToString("; ")
            }
            fullRestoreSuccess(t("הוצגו מחדש $restored אפליקציות.", "$restored apps were unhidden."))
        }

        // 7. Disabled apps (only ledger-recorded originals; no
        //    over-restore of apps the user/OEM disabled, including
        //    Settings) and every Manul suspension source.
        steps += step("disabled_suspended", "אפליקציות מושבתות ומושעות", "Disabled and suspended apps", true) {
            val packages = requirePackages()
            val failures = mutableListOf<String>()
            var restored = 0
            packages.forEach { packageName ->
                val original = AppStateMemory.originalValue(preferences, packageName, "disabled")
                    ?: return@forEach
                try {
                    val targetState = original.toIntOrNull()
                        ?: throw IllegalStateException("ledger value is not a state: $original")
                    appContext.packageManager.setApplicationEnabledSetting(packageName, targetState, 0)
                    check(
                        appContext.packageManager.getApplicationEnabledSetting(packageName) == targetState,
                    ) { "enabled state not restored" }
                    AppStateMemory.setDisabled(
                        preferences, packageName, false, true, targetState,
                    )
                    AppStateMemory.clearOriginalValue(preferences, packageName, "disabled")
                    restored++
                } catch (failure: Exception) {
                    failures += "$packageName: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            // Suspended apps: clear every Manul-owned source; the manager
            // releases a suspension only when no Manul source owns it.
            suspensionSources().forEach { source ->
                try {
                    PolicyEnforcementManager.setSourcePackages(appContext, source, emptySet())
                    check(PolicyEnforcementManager.sourcePackages(preferences, source).isEmpty()) {
                        "suspension source $source not cleared"
                    }
                } catch (failure: Exception) {
                    failures += "suspend/$source: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            packages.forEach { packageName ->
                listOf("manual_suspended", "remote_suspended").forEach { key ->
                    if (AppStateMemory.originalValue(preferences, packageName, key) != null) {
                        runCatching { AppStateMemory.clearOriginalValue(preferences, packageName, key) }
                    }
                }
            }
            check(failures.isEmpty()) {
                t("שחזור אפליקציות נכשל עבור: ", "App restoration failed for: ") + failures.joinToString("; ")
            }
            fullRestoreSuccess(
                t(
                    "הופעלו מחדש $restored אפליקציות לפי הספר וכל מקורות ההשעיה של מנעול נוקו. אפליקציות שהמשתמש או היצרן השביתו בלי רישום בספר לא נגעו.",
                    "$restored apps were re-enabled per the ledger and all Manul suspension sources cleared. Apps disabled by the user or OEM without a ledger entry were not touched.",
                ),
            )
        }

        // 8. Owner policies that are not user restrictions. These are
        //    Manul's own admin policies, so clearing them cannot release
        //    another administrator's policy. Every item is attempted; the
        //    step fails with the full list, not the first failure.
        steps += step("device_policies", "מדיניות בעל מכשיר/פרופיל נוספת", "Other owner policies", true) {
            if (!owner && !adminActive) {
                throw FullRestoreSkip(
                    t(
                        "למנעול אין בעלות או הרשאת מנהל; אין מדיניות שלה לשחרר.",
                        "Manul has no ownership or admin permission; it has no policies to release.",
                    ),
                )
            }
            val failures = mutableListOf<String>()
            val notes = mutableListOf<String>()
            fun attempt(label: String, block: () -> Unit) {
                try {
                    block()
                } catch (failure: Exception) {
                    failures += "$label: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            // Camera is a per-admin policy: clear Manul's own.
            attempt("camera") {
                dpm.setCameraDisabled(admin, false)
                check(!dpm.getCameraDisabled(admin)) { "camera policy not cleared" }
                preferences.edit().remove("camera_restore_disabled").commit()
            }
            if (owner) {
                attempt("screen_capture") {
                    dpm.setScreenCaptureDisabled(admin, false)
                    check(!dpm.getScreenCaptureDisabled(admin)) {
                        "screen-capture block not released"
                    }
                }
                attempt("keyguard_features") {
                    val flags = dpm.getKeyguardDisabledFeatures(admin)
                    val notificationFlags =
                        DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS or
                            DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS
                    val cleared = flags and notificationFlags.inv()
                    if (cleared != flags) {
                        dpm.setKeyguardDisabledFeatures(admin, cleared)
                        check(dpm.getKeyguardDisabledFeatures(admin) == cleared) {
                            "lockscreen notification flag not released"
                        }
                    }
                }
                attempt("backup") {
                    dpm.setBackupServiceEnabled(admin, true)
                    check(dpm.isBackupServiceEnabled(admin)) { "backup service not restored" }
                    preferences.edit().remove("backup_restore_enabled").commit()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    attempt("wifi_ssid") {
                        if (dpm.wifiSsidPolicy != null) {
                            dpm.setWifiSsidPolicy(null)
                            check(dpm.wifiSsidPolicy == null) { "Wi-Fi allowlist not released" }
                            notes += t("רשימת Wi-Fi מותרת שוחררה.", "Wi-Fi allowlist released.")
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    // Automatic time/timezone are global settings: restore
                    // only the remembered pre-Manul values, and drop each
                    // snapshot only after its restore succeeded.
                    if (preferences.contains("auto_time_restore_enabled")) {
                        attempt("auto_time") {
                            dpm.setAutoTimeEnabled(
                                admin, preferences.getBoolean("auto_time_restore_enabled", true),
                            )
                            preferences.edit().remove("auto_time_restore_enabled").commit()
                        }
                    }
                    if (preferences.contains("auto_timezone_restore_enabled")) {
                        attempt("auto_timezone") {
                            dpm.setAutoTimeZoneEnabled(
                                admin,
                                preferences.getBoolean("auto_timezone_restore_enabled", true),
                            )
                            preferences.edit().remove("auto_timezone_restore_enabled").commit()
                        }
                    }
                }
            }
            if (deviceOwner) {
                attempt("keyguard") {
                    check(dpm.setKeyguardDisabled(admin, false)) {
                        "Android did not release the keyguard"
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    attempt("frp") {
                        val frp = dpm.getFactoryResetProtectionPolicy(admin)
                        if (frp?.isFactoryResetProtectionEnabled == true) {
                            dpm.setFactoryResetProtectionPolicy(admin, null)
                            val after = dpm.getFactoryResetProtectionPolicy(admin)
                            check(after?.isFactoryResetProtectionEnabled != true) {
                                "FRP policy not released"
                            }
                            notes += t("מדיניות FRP שוחררה.", "FRP policy released.")
                        }
                    }
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    attempt("auto_time_required") {
                        @Suppress("DEPRECATION")
                        dpm.setAutoTimeRequired(admin, false)
                    }
                }
            }
            check(failures.isEmpty()) {
                t("שחרור מדיניות נכשל עבור: ", "Releasing policies failed for: ") +
                    failures.joinToString("; ")
            }
            notes += t(
                "מצלמה, צילום מסך, מסך נעילה, גיבוי ושעה אוטומטית שוחזרו/שוחררו מצד מנעול.",
                "Camera, screen capture, keyguard, backup and automatic time were restored/released from Manul's side.",
            )
            fullRestoreSuccess(notes.joinToString(" "))
        }

        // 9. System restrictions from Manul's manual ledger (and Manul's
        //    preset/remote sources). Other administrators are never touched.
        val manualRestrictionKeys = manualRestrictions()
        steps += step("restrictions", "הגבלות מערכת מהספר הידני", "System restrictions from the manual ledger", true) {
            val failures = mutableListOf<String>()
            var released = 0
            manualRestrictionKeys.forEach { restriction ->
                try {
                    val wasRequestedByManul =
                        SettingPolicyEnforcementManager.isRestrictionRequested(appContext, restriction)
                    val wasEnforcedByManul = owner && dpm.getUserRestrictions(admin)
                        .getBoolean(restriction, false)
                    // Force-release every Manul source, including stale legacy
                    // entries that no longer have a matching preference bit.
                    // The manager adopts only restrictions reported by Manul's
                    // own admin component; another administrator is untouched.
                    SettingPolicyEnforcementManager.clearRestrictionFromAllManulSources(
                        appContext, restriction,
                    )
                    if (wasRequestedByManul || wasEnforcedByManul) released++
                    check(
                        !SettingPolicyEnforcementManager.isManualRestrictionEnabled(appContext, restriction),
                    ) { "manual restriction still enabled" }
                    if (owner) {
                        check(!dpm.getUserRestrictions(admin).getBoolean(restriction, false)) {
                            "Manul's own restriction is still enforced"
                        }
                    }
                } catch (failure: Exception) {
                    failures += "$restriction: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            settingSources().forEach { source ->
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
            val stillPresent = if (owner) {
                val current = dpm.getUserRestrictions(admin)
                manualRestrictionKeys.filter { current.getBoolean(it, false) }
            } else {
                emptyList()
            }
            check(stillPresent.isEmpty()) {
                t(
                    "מנעול עדיין אוכפת הגבלות משלה: ${stillPresent.joinToString()}. השחזור לא ישחרר בעלות עד שהן יוסרו.",
                    "Manul still enforces its own restrictions: ${stillPresent.joinToString()}. Ownership will not be released until they are cleared.",
                )
            }
            val userManager = appContext.getSystemService(Context.USER_SERVICE) as UserManager
            val externalUninstallBlocks = listOf(
                UserManager.DISALLOW_UNINSTALL_APPS,
                UserManager.DISALLOW_APPS_CONTROL,
            ).filter { restriction ->
                userManager.hasUserRestriction(restriction) &&
                    (!owner || !dpm.getUserRestrictions(admin).getBoolean(restriction, false))
            }
            val detail = buildString {
                append(
                    t(
                        "שוחררו $released הגבלות מהספר הידני ומכל מקורות מנעול, כולל חסימת הסרת אפליקציות.",
                        "$released restrictions were released from Manul's ledger and all Manul sources, including the global app-uninstall block.",
                    ),
                )
                if (externalUninstallBlocks.isNotEmpty()) {
                    append(" ")
                    append(
                        t(
                            "עדיין קיימת חסימת הסרה ממנהל אחר או ממדיניות מערכת (${externalUninstallBlocks.joinToString()}). מנעול לא תבטל אותה; רק הגורם שהפעיל אותה יכול לשחרר אותה.",
                            "An uninstall restriction from another administrator or system policy remains (${externalUninstallBlocks.joinToString()}). Manul will not remove it; only the administrator that set it can release it.",
                        ),
                    )
                }
            }
            if (externalUninstallBlocks.isEmpty()) fullRestoreSuccess(detail) else fullRestorePartial(detail)
        }

        // 9b. Radios / rotation that Manul changed: restore the remembered
        //     state and remove each snapshot only after verified success.
        //     Failure here does not block deactivation because the
        //     restrictions locking them are already released, but it is
        //     reported as partial and the snapshot is kept for a retry.
        steps += step("radios_rotation", "Wi-Fi, נתונים סלולריים, מיקרופון וסיבוב", "Wi-Fi, mobile data, microphone and rotation", false) {
            val notes = mutableListOf<String>()
            var incomplete = false
            if (preferences.contains("wifi_lock_restore_enabled")) {
                val shouldRestore = preferences.getBoolean("wifi_lock_restore_enabled", false)
                val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val wifiLockedByOther = owner &&
                    dpm.getUserRestrictions(admin).getBoolean(UserManager.DISALLOW_CONFIG_WIFI, false)
                when {
                    !shouldRestore -> {
                        preferences.edit().remove("wifi_lock_restore_enabled").commit()
                    }
                    wifi.isWifiEnabled -> {
                        preferences.edit().remove("wifi_lock_restore_enabled").commit()
                        notes += t("Wi-Fi כבר פעיל כפי שהיה.", "Wi-Fi is already on as before.")
                    }
                    wifiLockedByOther -> {
                        incomplete = true
                        notes += t(
                            "Wi-Fi נעול במדיניות אחרת; המצב הקודם נשמר לניסיון נוסף אחרי שחרורה.",
                            "Wi-Fi is locked by another policy; the previous state was kept for a retry after it is released.",
                        )
                    }
                    else -> {
                        @Suppress("DEPRECATION")
                        val requested = runCatching { wifi.setWifiEnabled(true) }.getOrDefault(false)
                        val deadline = System.currentTimeMillis() + 3_000L
                        while (!wifi.isWifiEnabled && System.currentTimeMillis() < deadline) {
                            try {
                                Thread.sleep(100L)
                            } catch (interrupted: InterruptedException) {
                                Thread.currentThread().interrupt()
                                break
                            }
                        }
                        if (wifi.isWifiEnabled) {
                            preferences.edit().remove("wifi_lock_restore_enabled").commit()
                            notes += t("Wi-Fi הופעל מחדש כפי שהיה ואומת.", "Wi-Fi was turned back on as before and verified.")
                        } else {
                            incomplete = true
                            notes += t(
                                "לא ניתן להפעיל Wi-Fi אוטומטית (בקשה ${if (requested) "נשלחה" else "נדחתה"}); המצב הקודם נשמר, אפשר להפעיל ידנית בהגדרות.",
                                "Wi-Fi could not be turned on automatically (request ${if (requested) "sent" else "rejected"}); the previous state was kept, enable it in Settings.",
                            )
                        }
                    }
                }
            }
            if (preferences.contains("mobile_data_restore_enabled")) {
                val shouldRestore = preferences.getBoolean("mobile_data_restore_enabled", false)
                if (!shouldRestore) {
                    preferences.edit().remove("mobile_data_restore_enabled").commit()
                } else {
                    val attempt = runCatching { requestMobileDataOn(appContext) }.getOrNull()
                    if (attempt == MobileDataAttempt.DISABLED) {
                        // DISABLED is this helper's "applied and verified".
                        preferences.edit().remove("mobile_data_restore_enabled").commit()
                        notes += t("הנתונים הסלולריים הוחזרו ואומתו.", "Mobile data was restored and verified.")
                    } else {
                        incomplete = true
                        notes += t(
                            "נשלחה בקשת הפעלת נתונים אך היא לא אומתה; המצב הקודם נשמר לניסיון נוסף ויש לוודא במכשיר.",
                            "A mobile-data restore request was sent but not verified; the previous state was kept for a retry, verify on the device.",
                        )
                    }
                }
            }
            if (preferences.contains("microphone_restore_muted")) {
                val target = preferences.getBoolean("microphone_restore_muted", false)
                val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val restored = runCatching {
                    audio.isMicrophoneMute = target
                    audio.isMicrophoneMute == target
                }.getOrDefault(false)
                if (restored) {
                    preferences.edit().remove("microphone_restore_muted").commit()
                    notes += t("המיקרופון שוחזר למצב הקודם ואומת.", "Microphone mute was restored and verified.")
                } else {
                    incomplete = true
                    notes += t(
                        "שחזור המיקרופון לא אומת; המצב הקודם נשמר לניסיון נוסף.",
                        "Microphone restore was not verified; the previous state was kept for a retry.",
                    )
                }
            }
            // Rotation: restore accelerometer rotation and, when Manul
            // recorded it, user rotation too. Snapshots are removed only
            // after both values read back as restored.
            val autoRotateSnapshot = when {
                preferences.contains("auto_rotate_restore_value") ->
                    "auto_rotate_restore_value" to preferences.getInt("auto_rotate_restore_value", 1)
                preferences.contains("stage9_original_auto_rotate") ->
                    "stage9_original_auto_rotate" to preferences.getInt("stage9_original_auto_rotate", 1)
                else -> null
            }
            val userRotationSnapshot = if (preferences.contains("stage9_original_user_rotation")) {
                preferences.getInt("stage9_original_user_rotation", 0)
            } else {
                null
            }
            if (autoRotateSnapshot != null || userRotationSnapshot != null) {
                if (!Settings.System.canWrite(appContext)) {
                    incomplete = true
                    manualActions += FullRestoreManualAction(
                        "write_settings",
                        "פתיחת הרשאת שינוי הגדרות מערכת",
                        "Open modify-system-settings permission",
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        packageUri = true,
                    )
                    notes += t(
                        "לשחזור סיבוב נדרש אישור שינוי הגדרות מערכת; הערכים הקודמים נשמרו לניסיון נוסף.",
                        "Restoring rotation needs the modify-system-settings permission; the previous values were kept for a retry.",
                    )
                } else {
                    val resolver = appContext.contentResolver
                    var restored = true
                    if (autoRotateSnapshot != null) {
                        restored = Settings.System.putInt(
                            resolver,
                            Settings.System.ACCELEROMETER_ROTATION,
                            autoRotateSnapshot.second,
                        ) && Settings.System.getInt(
                            resolver, Settings.System.ACCELEROMETER_ROTATION, -1,
                        ) == autoRotateSnapshot.second && restored
                    }
                    if (userRotationSnapshot != null) {
                        restored = Settings.System.putInt(
                            resolver,
                            Settings.System.USER_ROTATION,
                            userRotationSnapshot,
                        ) && Settings.System.getInt(
                            resolver, Settings.System.USER_ROTATION, -1,
                        ) == userRotationSnapshot && restored
                    }
                    if (restored) {
                        val editor = preferences.edit()
                            .remove("auto_rotate_restore_value")
                            .remove("stage9_original_auto_rotate")
                            .remove("stage9_original_user_rotation")
                        check(editor.commit()) {
                            t("לא ניתן לנקות מצב סיבוב.", "Could not clear rotation snapshot.")
                        }
                        notes += t(
                            "סיבוב אוטומטי וסיבוב משתמש שוחזרו ואומתו.",
                            "Auto-rotate and user rotation were restored and verified.",
                        )
                    } else {
                        incomplete = true
                        notes += t(
                            "שחזור הסיבוב לא אומת; הערכים הקודמים נשמרו לניסיון נוסף.",
                            "Rotation restore was not verified; the previous values were kept for a retry.",
                        )
                    }
                }
            }
            val detail = if (notes.isEmpty()) {
                t("לא היה מצב רדיו/סיבוב לשחזר.", "No radio/rotation state to restore.")
            } else {
                notes.joinToString(" ")
            }
            if (incomplete) fullRestorePartial(detail) else fullRestoreSuccess(detail)
        }

        // 10. Uninstall blocks on other apps (Manul's own owner blocks).
        steps += step("uninstall_blocks", "חסימות הסרה של אפליקציות אחרות", "Uninstall blocks on other apps", true) {
            val packages = requirePackages()
            if (!owner) {
                throw FullRestoreSkip(
                    t(
                        "מנעול אינה בעלת מכשיר/פרופיל; אין חסימות הסרה שלה לשחרר.",
                        "Manul is not Device/Profile Owner; it has no uninstall blocks to release.",
                    ),
                )
            }
            val failures = mutableListOf<String>()
            var released = 0
            packages.filter { it != appContext.packageName }.forEach { packageName ->
                try {
                    if (dpm.isUninstallBlocked(admin, packageName)) {
                        dpm.setUninstallBlocked(admin, packageName, false)
                        check(!dpm.isUninstallBlocked(admin, packageName)) { "still blocked" }
                        released++
                    }
                    if (AppStateMemory.originalValue(preferences, packageName, "uninstall_blocked") != null) {
                        AppStateMemory.setUninstallBlocked(preferences, packageName, false, true)
                        AppStateMemory.clearOriginalValue(preferences, packageName, "uninstall_blocked")
                    }
                } catch (failure: Exception) {
                    failures += "$packageName: ${failure.localizedMessage ?: failure.javaClass.simpleName}"
                }
            }
            check(failures.isEmpty()) {
                t("שחרור חסימות הסרה נכשל עבור: ", "Releasing uninstall blocks failed for: ") +
                    failures.joinToString("; ")
            }
            fullRestoreSuccess(t("שוחררו $released חסימות הסרה.", "$released uninstall blocks released."))
        }

        // 11. Manul's self uninstall block, last among the blocks, so the
        //     app stays protected until everything else is restored. The
        //     consent switch is turned off only after the release is
        //     verified, so a failure leaves the state honest.
        steps += step("self_uninstall", "חסימת הסרה עצמית של מנעול", "Manul self uninstall block", true) {
            if (!owner) {
                check(preferences.edit().putBoolean("self_protection_consent", false).commit()) {
                    t("לא ניתן לשמור כיבוי הגנה עצמית.", "Could not save self-protection shutdown.")
                }
                throw FullRestoreSkip(
                    t(
                        "מנעול אינה בעלת מכשיר/פרופיל; אין חסימת הסרה עצמית שלה וההגנה העצמית כובתה. אם עדיין אי אפשר להסיר אותה, מנהל אחר חוסם.",
                        "Manul is not Device/Profile Owner; it has no self uninstall block and self-protection is off. If it still cannot be removed, another administrator is blocking it.",
                    ),
                )
            }
            dpm.setUninstallBlocked(admin, appContext.packageName, false)
            check(!dpm.isUninstallBlocked(admin, appContext.packageName)) {
                t("חסימת ההסרה העצמית עדיין פעילה.", "The self uninstall block is still active.")
            }
            check(preferences.edit().putBoolean("self_protection_consent", false).commit()) {
                t("לא ניתן לשמור כיבוי הגנה עצמית.", "Could not save self-protection shutdown.")
            }
            runCatching {
                AppStateMemory.clearOriginalValue(preferences, appContext.packageName, "self_uninstall_blocked")
            }
            fullRestoreSuccess(t("מנעול ניתנת כעת להסרה (מצידה).", "Manul can now be uninstalled (from its side)."))
        }

        // 12. Profile Owner cannot be released by any Android API. The
        //     cleanup above still ran with profile-owner rights, but
        //     deactivation must not be offered as if it could succeed:
        //     this critical failure (and canDeactivate) blocks it until
        //     the work profile is removed in Settings and restore reruns.
        if (profileOwner) {
            steps += step("profile_owner", "בעלות פרופיל עבודה", "Work-profile ownership", true) {
                throw IllegalStateException(
                    t(
                        "מנעול היא בעלת פרופיל עבודה. הניקוי שלמעלה בוצע בזכויות בעלת פרופיל, אבל Android אינו מאפשר לאפליקציה לשחרר בעלות פרופיל או לבטל אותה מכאן, ולכן ביטול הניהול חסום. יש להסיר את פרופיל העבודה דרך הגדרות Android ואז להריץ שחזור מלא שוב.",
                        "Manul is a work-profile owner. The cleanup above ran with profile-owner rights, but Android does not let an app release profile ownership or deactivate it from here, so deactivation is blocked. Remove the work profile in Android Settings, then run full restore again.",
                    ),
                )
            }
        }

        // 13. NetFree CA certificates: sequential removal while owner,
        //     honest manual instructions without ownership.
        steps += step("netfree_certs", "תעודות NetFree", "NetFree certificates", false) {
            val initial = NetFreeCertificateManager.installedCertificates()
            val initialUser = initial.count { it.userInstalled }
            val initialSystem = initial.count { !it.userInstalled }
            if (initial.isEmpty()) {
                return@step fullRestoreSuccess(
                    t("לא נמצאו תעודות NetFree מותקנות.", "No installed NetFree certificates were found."),
                )
            }
            if (!owner) {
                manualActions += FullRestoreManualAction(
                    "certificates",
                    "פתיחת הגדרות אבטחה להסרת תעודות",
                    "Open security settings to remove certificates",
                    Settings.ACTION_SECURITY_SETTINGS,
                    packageUri = false,
                )
                return@step fullRestorePartial(
                    t(
                        "נמצאו $initialUser תעודות NetFree בחנות המשתמש ו־$initialSystem בחנות המערכת. בלי בעלות מכשיר/פרופיל Android לא מאפשר למנעול להסיר אותן לבד: יש להסיר ידנית בהגדרות > אבטחה > הצפנה ואישורים > אישורים מהימנים > משתמש > NetFree > הסר, לכל תעודה. תעודת מערכת אי אפשר להסיר משום אפליקציה.",
                        "Found $initialUser NetFree certificates in the user store and $initialSystem in the system store. Without Device/Profile Owner, Android does not let Manul remove them itself: remove each manually in Settings > Security > Encryption & credentials > Trusted credentials > User > NetFree > Remove. A system-store certificate cannot be removed by any app.",
                    ),
                )
            }
            // Sequential: re-scan before and after each removal, one
            // certificate at a time, retrying a stubborn one a few times
            // without stopping the rest (same approach as the existing
            // certificate screen, synchronous because restore is blocking).
            var removed = 0
            val attempts = mutableMapOf<String, Int>()
            val maxAttempts = 5
            var passes = 0
            val maxPasses = (initialUser + 1) * (maxAttempts + 1)
            while (passes < maxPasses) {
                passes++
                val current = NetFreeCertificateManager.installedCertificates()
                val target = current.filter {
                    it.userInstalled && it.encoded.isNotEmpty() &&
                        (attempts[it.sha256] ?: 0) < maxAttempts
                }.minByOrNull { attempts[it.sha256] ?: 0 } ?: break
                attempts[target.sha256] = (attempts[target.sha256] ?: 0) + 1
                // The Boolean result is read, but success is decided by
                // the verification scan: a false/throwing call whose
                // certificate is nevertheless gone counts as removed,
                // and an accepted call whose certificate remains is
                // retried. (Full restore removes every user-store
                // NetFree CA on purpose; the keep-without-replacement
                // protection applies to update cleanup in
                // NetFreeCertificateManager, not to deactivation.)
                runCatching {
                    dpm.uninstallCaCert(admin, target.encoded)
                }
                val stillThere = NetFreeCertificateManager
                    .installedCertificates()
                    .any { it.userInstalled && it.sha256 == target.sha256 }
                if (!stillThere) {
                    removed++
                } else if ((attempts[target.sha256] ?: 0) < maxAttempts) {
                    try {
                        Thread.sleep(250L)
                    } catch (interrupted: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
            val remaining = NetFreeCertificateManager.installedCertificates()
            val remainingUserCertificates = remaining.filter { it.userInstalled }
            val remainingUser = remainingUserCertificates.size
            val remainingSystem = remaining.count { !it.userInstalled }
            // Partial failure is reported exactly from the final scan:
            // how many were removed, how many remain in each store,
            // and the fingerprints of the user-store certificates that
            // could not be removed (including any that could not be
            // attempted at all), so the manual step can be checked
            // certificate by certificate.
            val failedFingerprints = remainingUserCertificates
                .joinToString(", ") { it.sha256 }
            val detail = t(
                "הוסרו $removed תעודות NetFree מחנות המשתמש אחת אחרי השנייה ואומתו בסריקה חוזרת. נשארו $remainingUser בחנות המשתמש ו־$remainingSystem בחנות המערכת." +
                    if (remainingUser > 0) {
                        " התעודות שלא הוסרו מחנות המשתמש (SHA-256): $failedFingerprints."
                    } else {
                        ""
                    } +
                    " אין ספר טביעות־אצבע שמבדיל תעודה שמנעול התקינה מתעודה שהותקנה ידנית או על ידי ספק אחר, ולכן כל תעודות NetFree בחנות המשתמש טופלו אותו דבר. תעודת מערכת אי אפשר להסיר משום אפליקציה.",
                "Removed $removed NetFree certificates from the user store one after another, verified by re-scan. $remainingUser remain in the user store and $remainingSystem in the system store." +
                    if (remainingUser > 0) {
                        " User-store certificates that could not be removed (SHA-256): $failedFingerprints."
                    } else {
                        ""
                    } +
                    " There is no fingerprint ledger distinguishing a certificate Manul installed from one installed manually or by another provider, so every user-store NetFree CA was treated the same. A system-store certificate cannot be removed by any app.",
            )
            if (remainingUser == 0 && remainingSystem == 0) {
                fullRestoreSuccess(detail)
            } else {
                if (remainingUser > 0) {
                    manualActions += FullRestoreManualAction(
                        "certificates",
                        "פתיחת הגדרות אבטחה להסרת תעודות",
                        "Open security settings to remove certificates",
                        Settings.ACTION_SECURITY_SETTINGS,
                        packageUri = false,
                    )
                }
                fullRestorePartial(detail)
            }
        }

        // 14. Manul's own runtime permissions, revoked where Android
        //     allows an app to revoke its own.
        steps += step("self_permissions", "הרשאות רגילות של מנעול", "Manul runtime permissions", false) {
            val granted = grantedDangerousPermissions(appContext)
            if (granted.isEmpty()) {
                return@step fullRestoreSuccess(
                    t("למנעול אין הרשאות רגילות מאושרות.", "Manul holds no granted runtime permissions."),
                )
            }
            val names = granted.joinToString { it.substringAfterLast('.') }
            when {
                owner -> {
                    // Remove only grants enforced by Manul's own active
                    // Device/Profile Owner policy. This works on Android
                    // 10–16 and avoids the API-33-only self-revoke path.
                    val failures = mutableListOf<String>()
                    granted.forEach { permission ->
                        val applied = runCatching {
                            dpm.setPermissionGrantState(
                                admin,
                                appContext.packageName,
                                permission,
                                DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED,
                            ) && dpm.getPermissionGrantState(
                                admin, appContext.packageName, permission,
                            ) == DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED
                        }.getOrDefault(false)
                        if (!applied) failures += permission.substringAfterLast('.')
                    }
                    if (failures.isEmpty()) {
                        fullRestoreSuccess(
                            t(
                                "נוקו ואומתו ${granted.size} הרשאות הריצה של מנעול דרך מדיניות המנהל ($names). הרשאות של אפליקציות אחרות לא שונו.",
                                "Cleared and verified ${granted.size} of Manul's runtime permissions through its owner policy ($names). Permissions of other apps were not changed.",
                            ),
                        )
                    } else {
                        manualActions += FullRestoreManualAction(
                            "app_permissions",
                            "פתיחת הגדרות האפליקציה להרשאות",
                            "Open app settings for permissions",
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            packageUri = true,
                        )
                        fullRestorePartial(
                            t(
                                "Android לא אישר ניקוי של חלק מהרשאות מנעול דרך מדיניות המנהל (${failures.joinToString()}); הן מוצגות לבדיקה בהגדרות האפליקציה. הרשאות של מנהל אחר לא שונו.",
                                "Android did not confirm clearing some Manul permissions through its owner policy (${failures.joinToString()}); review them in app settings. Another administrator's permissions were not changed.",
                            ),
                        )
                    }
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                    // This API was added in Android 13 (API 33), not Android 12.
                    appContext.revokeSelfPermissionsOnKill(granted)
                    fullRestorePartial(
                        t(
                            "סומנו לביטול ${granted.size} הרשאות של מנעול. Android ישלים את הביטול לאחר סגירת תהליכי האפליקציה; עד אז הן עשויות להופיע כמאושרות.",
                            "Marked ${granted.size} of Manul's permissions for revocation. Android completes revocation after app processes stop; they may remain shown as granted until then.",
                        ),
                    )
                }
                else -> {
                    manualActions += FullRestoreManualAction(
                        "app_permissions",
                        "פתיחת הגדרות האפליקציה להרשאות",
                        "Open app settings for permissions",
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        packageUri = true,
                    )
                    fullRestorePartial(
                        t(
                            "בגרסת Android זו, ללא בעלות, מנעול אינה יכולה לבטל בעצמה את ${granted.size} הרשאות הריצה ($names); יש לבדוק אותן בהגדרות האפליקציה.",
                            "On this Android version without ownership, Manul cannot revoke its own ${granted.size} runtime permissions ($names); review them in app settings.",
                        ),
                    )
                }
            }
        }

        // 15. Special access Android does not let an app revoke for
        //     itself: report each remaining grant honestly, with a button
        //     to the relevant system screen.
        steps += step("special_access", "הרשאות מיוחדות שדורשות הסרה ידנית", "Special access requiring manual removal", false) {
            val (grantedLabels, actions) = specialAccess(appContext, hebrew)
            manualActions += actions
            if (grantedLabels.isEmpty()) {
                fullRestoreSuccess(
                    t(
                        "לא נמצאו הרשאות מיוחדות פעילות של מנעול (נגישות/שכבה/שימוש/VPN/אזעקה מדויקת/התראות/שינוי הגדרות).",
                        "No active Manul special access was found (Accessibility/overlay/usage/VPN/exact alarm/notifications/write-settings).",
                    ),
                )
            } else {
                fullRestorePartial(
                    t(
                        "Android לא מאפשר לאפליקציה להסיר לבד את ההרשאות המיוחדות האלה, ולכן הן עדיין פעילות עד להסרה ידנית: ${grantedLabels.joinToString()}. מתחת לדוח יש כפתור לכל מסך מערכת רלוונטי. שירותי הנגישות עצמם כובו בשלב השומרים, אבל אישור הנגישות במערכת נשאר עד שמכבים אותו בהגדרות הנגישות.",
                        "Android does not let an app remove this special access itself, so it stays active until removed manually: ${grantedLabels.joinToString()}. A button for each relevant system screen is under the report. The Accessibility guards themselves were switched off above, but the system Accessibility approval remains until turned off in Accessibility settings.",
                    ),
                )
            }
        }

        // ADB/installer development permission: Android exposes no in-app
        // revocation API for this signature|development permission. It does
        // not prevent uninstall; package removal clears the grant.
        steps += step(
            "adb_development_permission",
            "הרשאת פיתוח שניתנה דרך מחשב",
            "Development permission granted through a computer",
            false,
        ) {
            val granted = appContext.checkSelfPermission(
                "android.permission.WRITE_SECURE_SETTINGS",
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                fullRestorePartial(
                    t(
                        "WRITE_SECURE_SETTINGS אושרה דרך ADB/מתקין. מנעול אינה יכולה לבטל את ההרשאה הזאת מתוך עצמה; היא אינה חוסמת הסרה ותוסר יחד עם האפליקציה.",
                        "WRITE_SECURE_SETTINGS was granted through ADB/the installer. Manul cannot revoke this permission itself; it does not block uninstall and is removed with the app.",
                    ),
                )
            } else {
                fullRestoreSuccess(
                    t("לא נמצאה הרשאת WRITE_SECURE_SETTINGS שניתנה דרך מחשב.", "No computer-granted WRITE_SECURE_SETTINGS permission was found."),
                )
            }
        }

        // 16. Final verification of every invariant that would trap the
        //     user if the admin role were removed now. Any exception while
        //     checking counts as a problem, never as a pass.
        steps += step("verification", "אימות סופי לפני ביטול ניהול", "Final verification before deactivation", true) {
            val problems = verificationProblems(appContext, preferences, hebrew)
            check(problems.isEmpty()) {
                t("נמצאו בעיות: ", "Problems found: ") + problems.joinToString("; ")
            }
            val profileWarning = if (deviceOwner) {
                val profiles = (appContext.getSystemService(Context.USER_SERVICE) as UserManager)
                    .userProfiles.size
                if (profiles > 1) {
                    t(
                        " שימו לב: קיימים $profiles פרופילי משתמש/עבודה, ולכן שחרור בעלות המכשיר ייכשל עד להסרתם בהגדרות.",
                        " Note: $profiles user/work profiles exist, so Device Owner release will fail until they are removed in Settings.",
                    )
                } else {
                    ""
                }
            } else {
                ""
            }
            fullRestoreSuccess(
                t("כל הבדיקות הקריטיות עברו.", "All critical checks passed.") + profileWarning,
            )
        }

        // 17. Honest limits: what a restore deliberately does not do.
        steps += step("notes", "מה לא שונה", "What was not changed", false) {
            throw FullRestoreSkip(
                t(
                    "סיסמאות ונתוני מנעול לא נמחקו: סיסמת מנהל/נעילת אפליקציות, בחירות, רשימות, הגדרות לוחות זמנים/פריסטים/מכסות/אזורים (כבויות) וחיבור הניהול מרחוק נשמרו. לוחות הזמנים והפריסטים כבויים ולכן לא יפעילו הגבלות מחדש, אבל מנהל מרוחק מחובר עדיין יכול לשלוח פקודה חדשה אם השירות רץ. הסרת מנעול אחרי ביטול הניהול מוחקת את הנתונים שלה כמו כל אפליקציה. מדיניות של Switch, SecureGuard או מנהל אחר לא נגעו בה.",
                    "Passwords and Manul data were not deleted: master/app-lock passwords, selections, lists, schedule/preset/quota/zone definitions (disabled) and the remote-management pairing were kept. Schedules and presets are off, so they will not re-apply restrictions, but a paired remote manager can still send a new command if its service runs. Uninstalling Manul after deactivation deletes its data like any app. Policies owned by Switch, SecureGuard or another administrator were not touched.",
                ),
            )
        }

        val report = FullRestoreReport(
            steps, deviceOwner, profileOwner, adminActive, hebrew,
            manualActions.distinctBy { it.id },
        )
        (appContext as? ManulApplication)?.recordLog(
            if (report.canDeactivate) "INFO" else "ERROR",
            "שחזור מלא לפני ביטול ניהול: " + steps.joinToString { "${it.id}=${it.status}" },
        )
        return report
    }

    /**
     * Every invariant that must hold before the admin role is removed.
     * Each check is guarded: an exception while checking is itself a
     * problem, never a silent pass. Used by the verification step and
     * again by [deactivateAdministration], because state can change
     * between the report and the deactivation tap.
     */
    private fun verificationProblems(
        context: Context,
        preferences: SharedPreferences,
        hebrew: Boolean,
    ): List<String> {
        val appContext = context.applicationContext
        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = manulAdminComponent(appContext)
        val deviceOwner = dpm.isDeviceOwnerApp(appContext.packageName)
        val owner = deviceOwner || dpm.isProfileOwnerApp(appContext.packageName)
        fun t(he: String, en: String): String = if (hebrew) he else en
        val problems = mutableListOf<String>()
        fun check(labelHe: String, labelEn: String, block: () -> Boolean) {
            try {
                if (!block()) problems += t(labelHe, labelEn)
            } catch (failure: Exception) {
                problems += t(
                    "בדיקת $labelHe נכשלה (${failure.localizedMessage ?: failure.javaClass.simpleName})",
                    "check $labelEn failed (${failure.localizedMessage ?: failure.javaClass.simpleName})",
                )
            }
        }

        check("אוטומציה כבויה", "automation off") {
            val app = appContext as? ManulApplication ?: return@check false
            enabledAutomationCounts(app).total == 0 &&
                !preferences.contains(StageTenAutomation.PREF_ACTIVE_PRESET_ID) &&
                !preferences.getBoolean(StageTenAutomation.PREF_SHABBAT_ENABLED, false) &&
                !preferences.getBoolean("remote_block_wifi", false) &&
                !preferences.getBoolean("remote_block_bluetooth", false) &&
                preferences.getStringSet(
                    GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet(),
                ).orEmpty().isEmpty()
        }
        check("נעילת אפליקציות כבויה", "app lock off") { !AppLockStore.isEnabled(preferences) }
        check("חסימת עצירה כבויה", "app-stop block off") { !AppStopBlock.isEnabled(preferences) }
        check("שומרים כבויים", "guards off") {
            guardBooleanKeys.none { preferences.getBoolean(it, false) } &&
                parentalBooleanKeys.none { preferences.getBoolean(it, false) } &&
                stageFiveGuardRules.none { preferences.getBoolean(it.preferenceKey, false) } &&
                !preferences.getBoolean(AccessibilityWatchdogService.ENABLED, false)
        }
        check("רשימות שומרי מידע־אפליקציה ריקות", "App Info guard lists empty") {
            ParentalControlPreferences.settingsActions.all { action ->
                preferences.getStringSet(
                    ParentalControlPreferences.SETTINGS_PREFIX + action, emptySet(),
                ).orEmpty().isEmpty()
            }
        }
        check("שירותי סימן מים/watchdog/VPN עצורים", "watermark/watchdog/VPN services stopped") {
            val running = runningServiceNames(appContext)
            listOf(
                WatermarkOverlayService::class.java.name,
                AccessibilityWatchdogService::class.java.name,
                ManulVpnService::class.java.name,
                HotspotFilterProxyService::class.java.name,
            ).none { it in running }
        }
        check("סינון DNS כבוי", "DNS filtering off") {
            vpnBooleanKeys.none { preferences.getBoolean(it, false) }
        }
        check("לאונצ'ר מנעול כבוי", "Manul launcher inactive") {
            !ManulHomeLauncher.isActive(preferences) &&
                preferences.getString(ManulHomeLauncher.SCHEDULED_HOME_MODE, null) == null &&
                !preferences.getBoolean("stage9_status_bar_disabled", false)
        }
        check("מנעול אינה מסך הבית", "Manul is not Home") {
            !ManulHomeLauncher.isDefaultHome(appContext)
        }
        check("אין מצב Lock Task", "no Lock Task mode") {
            (appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
                .lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE
        }
        check("הגנה עצמית כבויה", "self-protection off") {
            !preferences.getBoolean("self_protection_consent", false)
        }
        check("הענקת הרשאות אוטומטית מושהית", "automatic owner permission grants paused") {
            preferences.getBoolean(ADMIN_RELEASE_PENDING_PREF, false)
        }
        check("מקורות השעיה ריקים", "suspension sources empty") {
            suspensionSources().all {
                PolicyEnforcementManager.sourcePackages(preferences, it).isEmpty()
            }
        }
        check("הגבלות ידניות משוחררות", "manual restrictions released") {
            manualRestrictions().none {
                SettingPolicyEnforcementManager.isManualRestrictionEnabled(appContext, it)
            }
        }
        // Package-level invariants need a successful scan; a failed scan
        // is a problem in itself.
        val (packages, scanError) = scanPackages(appContext)
        if (packages == null) {
            problems += t(
                "סריקת אפליקציות נכשלה ($scanError)",
                "package scan failed ($scanError)",
            )
        } else {
            check("אין רישומי השבתה בספר", "no disabled-app ledger entries") {
                packages.none {
                    AppStateMemory.originalValue(preferences, it, "disabled") != null
                }
            }
            if (owner) {
                check("אין אפליקציות מוסתרות", "no hidden apps") {
                    packages.none { dpm.isApplicationHidden(admin, it) }
                }
                check("אין חסימות הסרה", "no uninstall blocks") {
                    packages.none { dpm.isUninstallBlocked(admin, it) }
                }
                check("אין Always-on VPN של מנעול", "no Manul Always-on VPN") {
                    dpm.getAlwaysOnVpnPackage(admin) != appContext.packageName
                }
                check("רשימת Lock Task ריקה", "Lock Task list empty") {
                    dpm.getLockTaskPackages(admin).isEmpty()
                }
                check("מדיניות בעלים משוחררת", "owner policies released") {
                    !dpm.getCameraDisabled(admin) &&
                        !dpm.getScreenCaptureDisabled(admin) &&
                        dpm.isBackupServiceEnabled(admin) &&
                        dpm.getKeyguardDisabledFeatures(admin) and
                        DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS == 0
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    check("אין רשימת Wi-Fi מותרת", "no Wi-Fi allowlist") {
                        dpm.wifiSsidPolicy == null
                    }
                }
            }
            if (deviceOwner && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                check("אין מדיניות FRP של מנעול", "no Manul FRP policy") {
                    dpm.getFactoryResetProtectionPolicy(admin)
                        ?.isFactoryResetProtectionEnabled != true
                }
            }
        }
        return problems
    }

    /** Granted dangerous (runtime) permissions Manul currently holds. */
    private fun grantedDangerousPermissions(context: Context): List<String> {
        val packageManager = context.packageManager
        val requested = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(
                context.packageName, PackageManager.GET_PERMISSIONS,
            ).requestedPermissions.orEmpty().toList()
        } catch (failure: Exception) {
            emptyList()
        }
        return requested.filter { permission ->
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED &&
                runCatching {
                    @Suppress("DEPRECATION")
                    packageManager.getPermissionInfo(permission, 0).protectionLevel and
                        PermissionInfo.PROTECTION_MASK_BASE ==
                        PermissionInfo.PROTECTION_DANGEROUS
                }.getOrDefault(false)
        }
    }

    /**
     * Special access still granted to Manul that Android does not let an
     * app revoke for itself, with a system-screen action for each.
     */
    private fun specialAccess(
        context: Context,
        hebrew: Boolean,
    ): Pair<List<String>, List<FullRestoreManualAction>> {
        fun t(he: String, en: String): String = if (hebrew) he else en
        val labels = mutableListOf<String>()
        val actions = mutableListOf<FullRestoreManualAction>()
        fun granted(
            id: String,
            labelHe: String,
            labelEn: String,
            action: String,
            packageUri: Boolean,
            isGranted: () -> Boolean,
        ) {
            val present = runCatching(isGranted).getOrDefault(false)
            if (present) {
                labels += t(labelHe, labelEn)
                actions += FullRestoreManualAction(
                    id,
                    "פתיחת הגדרות: $labelHe",
                    "Open settings: $labelEn",
                    action,
                    packageUri,
                )
            }
        }
        granted(
            "accessibility", "שירותי נגישות", "Accessibility services",
            Settings.ACTION_ACCESSIBILITY_SETTINGS, false,
        ) {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            enabled.split(':').any { entry ->
                entry.trim().substringBefore('/') == context.packageName
            }
        }
        granted(
            "overlay", "הצגה מעל אפליקציות אחרות (שכבה)", "Display over other apps (overlay)",
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true,
        ) { Settings.canDrawOverlays(context) }
        granted(
            "usage_access", "גישה לנתוני שימוש", "Usage access",
            Settings.ACTION_USAGE_ACCESS_SETTINGS, false,
        ) {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
            ) == AppOpsManager.MODE_ALLOWED
        }
        granted(
            "vpn_consent", "אישור VPN", "VPN consent",
            Settings.ACTION_VPN_SETTINGS, false,
        ) { VpnService.prepare(context) == null }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            granted(
                "exact_alarm", "אזעקות מדויקות", "Exact alarms",
                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, true,
            ) {
                val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                alarms.canScheduleExactAlarms()
            }
        }
        granted(
            "notification_listener", "גישה להתראות", "Notification listener access",
            Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, false,
        ) {
            val enabled = Settings.Secure.getString(
                context.contentResolver, "enabled_notification_listeners",
            ).orEmpty()
            enabled.split(':').any { entry ->
                entry.trim().substringBefore('/') == context.packageName
            }
        }
        granted(
            "write_settings", "שינוי הגדרות מערכת", "Modify system settings",
            Settings.ACTION_MANAGE_WRITE_SETTINGS, true,
        ) { Settings.System.canWrite(context) }
        granted(
            "battery_optimization", "פטור מאופטימיזציית סוללה", "Battery-optimization exemption",
            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, false,
        ) {
            val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            power.isIgnoringBatteryOptimizations(context.packageName)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            granted(
                "install_packages", "התקנת אפליקציות ממקור זה", "Install packages from this source",
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, true,
            ) { context.packageManager.canRequestPackageInstalls() }
        }
        return labels to actions
    }

    /**
     * Deactivates Manul's administration after a clean restore.
     * Refuses (failed step, nothing changed) when a critical restore step
     * failed, when Manul is a Profile Owner, when re-verification finds
     * the state changed since the report, or when Device Owner release
     * would be unsafe (secondary users / work profile present). After
     * acting it re-verifies the role: success only when verified gone,
     * partial when a removal request was sent but Android has not
     * confirmed it yet.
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
        fun stateNow(): String = t(
            "מצב כעת: בעלת מכשיר=${dpm.isDeviceOwnerApp(appContext.packageName)}, בעלת פרופיל=${dpm.isProfileOwnerApp(appContext.packageName)}, מנהל פעיל=${activeManulAdminComponent(appContext) != null}.",
            "State now: deviceOwner=${dpm.isDeviceOwnerApp(appContext.packageName)}, profileOwner=${dpm.isProfileOwnerApp(appContext.packageName)}, adminActive=${activeManulAdminComponent(appContext) != null}.",
        )
        if (report.criticalFailures.isNotEmpty()) {
            return result(
                FullRestoreStatus.FAILED,
                t(
                    "הביטול נעצר: שלב קריטי בשחזור נכשל (${report.criticalFailures.joinToString { it.title(hebrew) }}). הניהול לא בוטל.",
                    "Deactivation stopped: a critical restore step failed (${report.criticalFailures.joinToString { it.title(hebrew) }}). Administration was not deactivated.",
                ),
            )
        }
        if (dpm.isProfileOwnerApp(appContext.packageName)) {
            return result(
                FullRestoreStatus.FAILED,
                t(
                    "מנעול היא בעלת פרופיל עבודה; Android אינו מאפשר לשחרר בעלות פרופיל מכאן. יש להסיר את פרופיל העבודה דרך הגדרות Android ואז להריץ שחזור מלא שוב. שום דבר לא שונה כעת.",
                    "Manul is a work-profile owner; Android does not allow releasing profile ownership from here. Remove the work profile in Android Settings, then run full restore again. Nothing was changed now.",
                ),
            )
        }
        // Re-verify: the state may have changed since the report (a guard
        // re-enabled, a service restarted, an app hidden again). Acting on
        // a stale clean report could orphan policy.
        val preferences = (appContext as? ManulApplication)?.securePreferences
        if (preferences != null) {
            val problems = verificationProblems(appContext, preferences, hebrew)
            if (problems.isNotEmpty()) {
                return result(
                    FullRestoreStatus.FAILED,
                    t(
                        "הביטול נעצר: אימות חוזר לפני ביטול מצא בעיות (${problems.joinToString("; ")}). יש להריץ שחזור מלא שוב. הניהול לא בוטל.",
                        "Deactivation stopped: re-verification before deactivation found problems (${problems.joinToString("; ")}). Run full restore again. Administration was not deactivated.",
                    ),
                )
            }
        }
        fun awaitAdminGone(): Boolean {
            val deadline = System.currentTimeMillis() + 2_000L
            while (activeManulAdminComponent(appContext) != null &&
                System.currentTimeMillis() < deadline
            ) {
                try {
                    Thread.sleep(100L)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            return activeManulAdminComponent(appContext) == null
        }
        return try {
            when {
                dpm.isDeviceOwnerApp(appContext.packageName) -> {
                    val userManager =
                        appContext.getSystemService(Context.USER_SERVICE) as UserManager
                    val profiles = userManager.userProfiles.size
                    if (profiles > 1) {
                        result(
                            FullRestoreStatus.FAILED,
                            t(
                                "שחרור בעלות לא בוצע: קיימים $profiles פרופילי משתמש/עבודה. Android אינו מאפשר לשחרר בעל מכשיר שעדיין בעל משתמשים נוספים; יש להסיר אותם קודם בהגדרות. השחזור עצמו הושלם. ",
                                "Ownership was not released: $profiles user/work profiles exist. Android does not allow clearing a Device Owner that still owns other users; remove them first in Settings. The restore itself completed. ",
                            ) + stateNow(),
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        dpm.clearDeviceOwnerApp(appContext.packageName)
                        check(!dpm.isDeviceOwnerApp(appContext.packageName)) {
                            t(
                                "Android לא שחרר את בעלות המכשיר; מנעול עדיין בעלת המכשיר. ",
                                "Android did not release Device Owner; Manul is still the Device Owner. ",
                            ) + stateNow()
                        }
                        val remainingAdmin = activeManulAdminComponent(appContext)
                        if (remainingAdmin == null) {
                            result(
                                FullRestoreStatus.SUCCESS,
                                t(
                                    "בעלות המכשיר שוחררה ואומתה; למנעול אין עוד הרשאת מנהל. ",
                                    "Device Owner was released and verified; Manul no longer has admin permission. ",
                                ) + stateNow(),
                            )
                        } else {
                            dpm.removeActiveAdmin(remainingAdmin)
                            if (awaitAdminGone()) {
                                result(
                                    FullRestoreStatus.SUCCESS,
                                    t(
                                        "בעלות המכשיר שוחררה ואומתה, וגם הרשאת המנהל בוטלה ואומתה. ",
                                        "Device Owner was released and verified, and admin permission was deactivated and verified. ",
                                    ) + stateNow(),
                                )
                            } else {
                                result(
                                    FullRestoreStatus.PARTIAL,
                                    t(
                                        "בעלות המכשיר שוחררה ואומתה, אבל הרשאת מנהל רגילה עדיין פעילה: נשלחה בקשת ביטול ו־Android עשוי לבקש אישור. יש לאשר אם מופיעה בקשה, ואז ללחוץ בדיקה חוזרת. ",
                                        "Device Owner was released and verified, but standard admin permission is still active: a removal request was sent and Android may ask for confirmation. Confirm if prompted, then tap re-check. ",
                                    ) + stateNow(),
                                )
                            }
                        }
                    }
                }
                else -> {
                    val activeAdmin = activeManulAdminComponent(appContext)
                    if (activeAdmin == null) {
                        result(
                            FullRestoreStatus.SKIPPED,
                            t(
                                "למנעול אין הרשאת מנהל פעילה; אין מה לבטל. ",
                                "Manul has no active admin permission; nothing to deactivate. ",
                            ) + stateNow(),
                        )
                    } else {
                        dpm.removeActiveAdmin(activeAdmin)
                        if (awaitAdminGone()) {
                            result(
                                FullRestoreStatus.SUCCESS,
                                t(
                                    "הרשאת הניהול של מנעול בוטלה ואומתה. זה אינו מסיר את Switch או SecureGuard. ",
                                    "Manul's admin permission was deactivated and verified. This does not remove Switch or SecureGuard. ",
                                ) + stateNow(),
                            )
                        } else {
                            result(
                                FullRestoreStatus.PARTIAL,
                                t(
                                    "נשלחה בקשת ביטול ניהול של מנעול בלבד, אבל ההרשאה עדיין פעילה: Android עשוי לבקש אישור. יש לאשר אם מופיעה בקשה, ואז ללחוץ בדיקה חוזרת. זה אינו מסיר את Switch או SecureGuard. ",
                                    "A deactivation request for Manul only was sent, but the permission is still active: Android may ask for confirmation. Confirm if prompted, then tap re-check. This does not remove Switch or SecureGuard. ",
                                ) + stateNow(),
                            )
                        }
                    }
                }
            }
        } catch (failure: Exception) {
            result(
                FullRestoreStatus.FAILED,
                (failure.localizedMessage ?: failure.javaClass.simpleName) + " " + stateNow(),
            )
        }
    }
}

/**
 * Shared UI: confirm -> master password (only when one is set) -> full
 * restore with a per-step report -> deactivation, which stays blocked
 * while a critical step failed or Manul is a Profile Owner. Used by the
 * administration card in Settings (always visible there) and by
 * InstallationManagementScreen.
 *
 * [onFinished] also switches self-protection off in the callers, so it is
 * called only after a clean restore / verified deactivation, never after
 * a failed or partial one. (Splitting the callers' state refresh from
 * self-protection would need a MainActivity change; until then a failed
 * restore simply does not refresh the surrounding switches.)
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
    var fatalError by remember { mutableStateOf<String?>(null) }

    fun runRestore() {
        if (busy) return
        busy = true
        report = null
        deactivation = null
        fatalError = null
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
            try {
                val result = withContext(Dispatchers.IO) {
                    FullRestore.restore(context, preferences, hebrew)
                }
                report = result
                // Self-protection is switched off by the caller only after
                // a clean restore; a failed/partial one keeps it as is.
                if (result.canDeactivate) onFinished()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fatalError = failure.localizedMessage ?: failure.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    fun runDeactivation(currentReport: FullRestoreReport) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val step = withContext(Dispatchers.IO) {
                    FullRestore.deactivateAdministration(context, currentReport)
                }
                deactivation = step
                if (step.status == FullRestoreStatus.SUCCESS ||
                    step.status == FullRestoreStatus.SKIPPED
                ) {
                    onFinished()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                deactivation = FullRestoreStep(
                    "deactivate",
                    "ביטול ניהול / שחרור בעלות",
                    "Deactivate administration / release ownership",
                    true,
                    FullRestoreStatus.FAILED,
                    failure.localizedMessage ?: failure.javaClass.simpleName,
                )
            } finally {
                busy = false
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (hebrew) {
                "שחזור מלא מכבה ומשחזר את כל מה שמנעול הפעילה — לוחות זמנים/פריסטים/מכסות/אזורים וחסימות מרחוק, חסימת עצירה, נעילת אפליקציות ושומרים, לאונצ'ר/קיוסק וחזרה למסך הבית המקורי, VPN/DNS, אפליקציות מוסתרות/מושבתות/מושעות, הגבלות, תעודות NetFree, הרשאות וחסימת הסרה עצמית — ורק אז מאפשר ביטול ניהול. סיסמאות ונתונים לא נמחקים. מדיניות של מנהל אחר (Switch/SecureGuard) לא נגעו בה."
            } else {
                "Full restore turns off and restores everything Manul enabled — schedules/presets/quotas/geofences and remote blocks, app-stop block, app lock and guards, launcher/kiosk with return to the original Home, VPN/DNS, hidden/disabled/suspended apps, restrictions, NetFree certificates, permissions and the self uninstall block — and only then allows deactivation. Passwords and data are not deleted. Another administrator's policy (Switch/SecureGuard) is not touched."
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
                        "כל ההגנות של מנעול יכובו וישוחזרו לפי הדוח שיוצג: אוטומציה תכובה (ההגדרות נשמרות כבויות), חזרה למסך הבית המקורי, הצגת אפליקציות מוסתרות, שחרור הגבלות וחסימות הסרה, הסרת תעודות NetFree בבעלות, וביטול הרשאות של מנעול ככל ש־Android מאפשר. סיסמאות ונתונים לא נמחקים. הרשאות מיוחדות ש־Android לא מאפשר להסיר לבד יוצגו עם כפתור למסך המערכת. אם שלב קריטי ייכשל או שמנעול בעלת פרופיל עבודה, ביטול הניהול ייעצר. בבעלות מכשיר, שחרור הבעלות ינוסה רק אחרי שחזור נקי ורק כשאין פרופילי משתמש נוספים; אם Android יסרב, יוצג זאת בכנות."
                    } else {
                        "All Manul protections will be turned off and restored per the report shown: automation switched off (definitions kept disabled), return to the original Home, unhiding apps, releasing restrictions and uninstall blocks, removing NetFree certificates as owner, and revoking Manul's permissions where Android allows. Passwords and data are not deleted. Special access Android does not let an app remove itself is shown with a button to the system screen. If a critical step fails or Manul is a work-profile owner, deactivation stops. As Device Owner, ownership release is attempted only after a clean restore and only with no extra user profiles; if Android refuses, that is reported honestly."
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

    fatalError?.let { error ->
        AlertDialog(
            onDismissRequest = { fatalError = null },
            title = { Text(if (hebrew) "השחזור המלא נכשל" else "Full restore failed") },
            text = {
                Text(
                    if (hebrew) {
                        "השחזור נעצר בשגיאה לא צפויה ולא הושלם: $error. הניהול לא בוטל."
                    } else {
                        "The restore stopped with an unexpected error and did not complete: $error. Administration was not deactivated."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = { fatalError = null }) {
                    Text(if (hebrew) "סגירה" else "Close")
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
                            if (currentReport.profileOwner) {
                                if (hebrew) {
                                    "מנעול בעלת פרופיל עבודה — ביטול הניהול חסום עד להסרת פרופיל העבודה בהגדרות Android והרצת שחזור מלא שוב."
                                } else {
                                    "Manul is a work-profile owner — deactivation is blocked until the work profile is removed in Android Settings and full restore is run again."
                                }
                            } else if (hebrew) {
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
                                    FullRestoreStatus.PARTIAL -> "◐"
                                    FullRestoreStatus.SKIPPED -> "–"
                                    FullRestoreStatus.FAILED -> "✗"
                                },
                                color = when (step.status) {
                                    FullRestoreStatus.SUCCESS -> MaterialTheme.colorScheme.primary
                                    FullRestoreStatus.PARTIAL -> MaterialTheme.colorScheme.tertiary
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
                    if (currentReport.manualActions.isNotEmpty()) {
                        Text(
                            if (hebrew) {
                                "הסרה ידנית במסכי המערכת:"
                            } else {
                                "Manual removal in system screens:"
                            },
                            style = MaterialTheme.typography.titleSmall,
                        )
                        currentReport.manualActions.forEach { action ->
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val intent = Intent(action.action)
                                        if (action.packageUri) {
                                            intent.data = Uri.parse("package:${context.packageName}")
                                        }
                                        context.startActivity(intent)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(action.title(hebrew))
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
                    deactivation?.status == FullRestoreStatus.PARTIAL -> {
                        // Removal was requested but not verified yet (Android
                        // confirmation may be pending): re-check instead of
                        // claiming success.
                        TextButton(
                            enabled = !busy,
                            onClick = { runDeactivation(currentReport) },
                        ) {
                            Text(if (hebrew) "בדיקה חוזרת" else "Re-check")
                        }
                    }
                    deactivation != null -> {
                        TextButton(onClick = {
                            runCatching { ManulHomeLauncher.goHomeAfterExit(context) }
                            report = null
                        }) {
                            Text(if (hebrew) "מעבר למסך הבית" else "Go to Home")
                        }
                    }
                    currentReport.canDeactivate -> {
                        TextButton(
                            enabled = !busy,
                            onClick = { runDeactivation(currentReport) },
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
