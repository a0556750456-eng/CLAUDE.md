package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.UserManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun remoteProtectionRestriction(key: String): String? = supabaseRemoteProtectionRestrictions[key]

private val supabaseRemoteRestrictions = mapOf(
    "wifi" to UserManager.DISALLOW_CONFIG_WIFI,
    "bluetooth" to UserManager.DISALLOW_CONFIG_BLUETOOTH,
)

private val supabaseRemoteProtectionRestrictions = mapOf(
    "safe_boot" to UserManager.DISALLOW_SAFE_BOOT,
    "usb_file_transfer" to UserManager.DISALLOW_USB_FILE_TRANSFER,
    "physical_media" to UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA,
    "unknown_sources" to UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
    "uninstall_apps" to UserManager.DISALLOW_UNINSTALL_APPS,
    "mobile_networks" to UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
    "debugging" to UserManager.DISALLOW_DEBUGGING_FEATURES,
    "config_location" to UserManager.DISALLOW_CONFIG_LOCATION,
    "bluetooth" to UserManager.DISALLOW_BLUETOOTH,
    "microphone" to UserManager.DISALLOW_UNMUTE_MICROPHONE,
    "bluetooth_sharing" to UserManager.DISALLOW_BLUETOOTH_SHARING,
    "tethering" to UserManager.DISALLOW_CONFIG_TETHERING,
    "cell_broadcasts" to UserManager.DISALLOW_CONFIG_CELL_BROADCASTS,
    "printing" to UserManager.DISALLOW_PRINTING,
    "autofill" to UserManager.DISALLOW_AUTOFILL,
    "wallpaper" to UserManager.DISALLOW_SET_WALLPAPER,
    "user_icon" to UserManager.DISALLOW_SET_USER_ICON,
    "volume" to UserManager.DISALLOW_ADJUST_VOLUME,
    "add_user" to UserManager.DISALLOW_ADD_USER,
    "remove_user" to UserManager.DISALLOW_REMOVE_USER,
    "modify_accounts" to UserManager.DISALLOW_MODIFY_ACCOUNTS,
    "outgoing_calls" to UserManager.DISALLOW_OUTGOING_CALLS,
    "sms" to UserManager.DISALLOW_SMS,
    "airplane" to "no_airplane_mode",
    "assist" to "no_assist",
    "vpn" to "no_config_vpn",
    "private_dns" to "no_config_private_dns",
    "password_change" to "no_password_change",
    "remove_work_profile" to "no_remove_managed_profile",
    "lockscreen_notifications" to "no_lock_screen_notifications",
    "system_errors" to "no_system_error_dialogs",
)

internal suspend fun applyManagedCommand(
    context: Context,
    app: ManulApplication,
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
    admin: ComponentName,
    payload: JSONObject,
    onUnlinkApproved: () -> Unit,
) {
    val issuedAt = payload.optLong("issuedAt", 0L)
    // Full settings mirroring queue: after the initial pairing approval,
    // commands apply automatically with no per-change approval, waiting up
    // to 48 hours while the device is offline (server expires_at governs).
    // Reject only commands older than the queue window or future-dated.
    require(
        issuedAt in (System.currentTimeMillis() - 48 * 60 * 60_000L)..
            (System.currentTimeMillis() + 5 * 60_000L),
    ) {
        "Expired or invalid remote command."
    }
    when (payload.optString("action")) {
        "protection_toggle" -> {
            val key = payload.optString("key")
            val enabled = payload.optBoolean("enabled")
            if (key in setOf(
                    ParentalControlPreferences.WHATSAPP_CHANNELS,
                    ParentalControlPreferences.WHATSAPP_STATUS,
                    ParentalControlPreferences.WEBVIEW,
                    ParentalControlPreferences.VIDEO,
                    ParentalControlPreferences.EXTERNAL_VIDEO,
                    ParentalControlPreferences.SHORTS,
                    ParentalControlPreferences.REELS,
                )
            ) {
                val whatsappRule = key in setOf(
                    ParentalControlPreferences.WHATSAPP_CHANNELS,
                    ParentalControlPreferences.WHATSAPP_STATUS,
                )
                val requiredService = if (whatsappRule) {
                    WhatsAppGuardAccessibilityService::class.java
                } else {
                    MediaAndKeywordAccessibilityService::class.java
                }
                check(!enabled || isAccessibilityServiceEnabled(context, requiredService)) {
                    "The required Accessibility service must be enabled locally on the managed device."
                }
                check(preferences.edit().putBoolean(key, enabled).commit()) {
                    "Could not save the managed content-control setting."
                }
                app.recordLog("INFO", "SUPABASE content protection $key updated.")
                return
            }
            check(dpm.isDeviceOwnerApp(context.packageName)) {
                "Protection commands require Device Owner."
            }
            if (key == "bluetooth_sharing") {
                check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    "Bluetooth sharing restrictions require Android 12 or later."
                }
            }
            when (key) {
                "camera" -> {
                    dpm.setCameraDisabled(admin, enabled)
                    check(dpm.getCameraDisabled(admin) == enabled) {
                        "Android did not apply the camera policy."
                    }
                }
                "screen_capture" -> {
                    dpm.setScreenCaptureDisabled(admin, enabled)
                    check(dpm.getScreenCaptureDisabled(admin) == enabled) {
                        "Android did not apply the screen-capture policy."
                    }
                }
                "backup_service" -> {
                    dpm.setBackupServiceEnabled(admin, !enabled)
                    check(preferences.edit().putBoolean("backup_service", enabled).commit()) {
                        "Could not save the backup policy state."
                    }
                }
                else -> {
                    val restriction = requireNotNull(remoteProtectionRestriction(key)) {
                        "Unsupported remote protection."
                    }
                    val desired = preferences.getStringSet(
                        SettingRestrictionSource.REMOTE_PROTECTION.preferenceKey,
                        emptySet(),
                    ).orEmpty().toMutableSet()
                    if (enabled) desired += restriction else desired -= restriction
                    SettingPolicyEnforcementManager.setSourceRestrictions(
                        context,
                        SettingRestrictionSource.REMOTE_PROTECTION,
                        desired,
                    )
                }
            }
            app.recordLog("INFO", "SUPABASE protection $key updated.")
        }
        "guard_toggle" -> {
            val key = payload.optString("key")
            val rule = stageFiveGuardRules.firstOrNull { it.preferenceKey == key }
                ?: error("Unsupported remote guard setting.")
            val enabled = payload.optBoolean("enabled")
            when (rule.id) {
                "settings_owner_hidden" -> {
                    check(!enabled) {
                        "Hiding Android Settings is disabled to preserve recovery access."
                    }
                    check(dpm.isDeviceOwnerApp(context.packageName)) {
                        "Restoring Android Settings requires Device Owner."
                    }
                    if (dpm.isApplicationHidden(admin, "com.android.settings")) {
                        check(dpm.setApplicationHidden(admin, "com.android.settings", false)) {
                            "Android rejected restoring access to Settings."
                        }
                    }
                    check(dpm.setStatusBarDisabled(
                        admin,
                        statusBarDisabled(preferences, OWNER_HIDE_SETTINGS, false),
                    )) { "Android rejected restoring the status bar state." }
                }
                "status_bar" -> {
                    check(dpm.isDeviceOwnerApp(context.packageName)) {
                        "Changing the status bar requires Device Owner."
                    }
                    check(dpm.setStatusBarDisabled(admin, statusBarDisabled(preferences, key, enabled))) {
                        "Android rejected the status bar change."
                    }
                }
                "on_screen_keyword" -> {
                    check(!enabled || preferences.getStringSet("guard_keywords", emptySet()).orEmpty().isNotEmpty()) {
                        "Save at least one keyword on the managed device before enabling this guard."
                    }
                }
            }
            check(preferences.edit().putBoolean(key, enabled).commit()) {
                "Could not save the managed guard setting."
            }
            app.recordLog("INFO", "SUPABASE guard $key updated.")
        }
        "preference_toggle" -> {
            val key = payload.optString("key")
            require(key in setOf("dark_mode", "hebrew", "checkbox_mode", "controls_on_right")) {
                "Unsupported remote appearance preference."
            }
            check(preferences.edit().putBoolean(key, payload.optBoolean("enabled")).commit()) {
                "Could not save the managed appearance preference."
            }
            app.recordLog("INFO", "SUPABASE appearance preference $key updated.")
        }
        "app_control" -> {
            check(dpm.isDeviceOwnerApp(context.packageName)) {
                "App commands require Device Owner."
            }
            val packageName = payload.optString("package_name")
            require(packageName.isNotBlank() && packageName != context.packageName) {
                "Invalid app package."
            }
            requireUserAppForRestriction(context, packageName)
            requireNonessentialApp(context, packageName)
            if (payload.optString("operation") in setOf("hide", "unhide")) {
                val hide = payload.optString("operation") == "hide"
                check(dpm.setApplicationHidden(admin, packageName, hide)) {
                    "Android rejected changing app visibility."
                }
                check(dpm.isApplicationHidden(admin, packageName) == hide) {
                    "Android did not apply the app visibility change."
                }
                app.recordLog("INFO", "SUPABASE app visibility updated for $packageName hidden=$hide.")
                return
            }
            val remotePackages = PolicyEnforcementManager.sourcePackages(
                preferences,
                RestrictionSource.REMOTE,
            ).toMutableSet()
            val wasRemotelySuspended = packageName in remotePackages
            val isRemotelySuspended = when (payload.optString("operation")) {
                "suspend" -> true
                "resume" -> false
                else -> error("Unsupported remote app operation.")
            }
            val targetRemoteState = if (isRemotelySuspended) {
                if (!wasRemotelySuspended) {
                    AppStateMemory.rememberOriginalValue(
                        preferences,
                        packageName,
                        "remote_suspended",
                        wasRemotelySuspended.toString(),
                    )
                }
                true
            } else {
                AppStateMemory.originalValue(preferences, packageName, "remote_suspended")
                    ?.toBooleanStrict() ?: false
            }
            if (targetRemoteState) remotePackages += packageName else remotePackages -= packageName
            PolicyEnforcementManager.setSourcePackages(
                context,
                RestrictionSource.REMOTE,
                remotePackages,
            )
            AppStateMemory.setRemoteSuspended(
                preferences,
                packageName,
                targetRemoteState,
                wasRemotelySuspended,
            )
            if (!isRemotelySuspended) {
                AppStateMemory.clearOriginalValue(preferences, packageName, "remote_suspended")
            }
            app.recordLog("INFO", "SUPABASE app suspension updated for $packageName.")
        }
        "restriction" -> {
            check(dpm.isDeviceOwnerApp(context.packageName)) { "Restriction commands require Device Owner." }
            val parts = payload.optString("value").split(':')
            require(parts.size == 2 && parts[0] in supabaseRemoteRestrictions && parts[1] in setOf("block", "allow")) {
                "Unsupported remote restriction."
            }
            val key = "remote_block_${parts[0]}"
            val previous = preferences.getBoolean(key, false)
            check(preferences.edit().putBoolean(key, parts[1] == "block").commit()) {
                "Could not save remote restriction state."
            }
            try {
                applySupabaseRemoteRestrictions(context, preferences)
            } catch (error: Exception) {
                check(preferences.edit().putBoolean(key, previous).commit()) {
                    "Could not restore the previous remote restriction state."
                }
                throw error
            }
            app.recordLog("INFO", "SUPABASE restriction ${parts[0]}=${parts[1]}.")
        }
        "schedule" -> {
            val pause = payload.optString("value") == "pause"
            val dao = app.database.weeklyScheduleDao()
            val schedules = withContext(Dispatchers.IO) { dao.getAll() }
            if (pause) {
                val enabledIds = schedules.filter { it.schedule.enabled }.map { it.schedule.id }.toSet()
                check(preferences.edit().putStringSet("supabase_remote_schedule_restore_ids", enabledIds.map { it.toString() }.toSet()).commit()) {
                    "Could not save schedule state."
                }
                withContext(Dispatchers.IO) {
                    schedules.filter { it.schedule.enabled }.forEach { stored ->
                        dao.save(stored.schedule.copy(enabled = false), stored.ranges, stored.apps)
                    }
                }
            } else {
                val restoreIds = preferences.getStringSet("supabase_remote_schedule_restore_ids", emptySet())
                    .orEmpty().mapNotNull(String::toLongOrNull).toSet()
                withContext(Dispatchers.IO) {
                    schedules.filter { it.schedule.id in restoreIds }.forEach { stored ->
                        dao.save(stored.schedule.copy(enabled = true), stored.ranges, stored.apps)
                    }
                }
                check(preferences.edit().remove("supabase_remote_schedule_restore_ids").commit()) {
                    "Could not clear saved schedule state."
                }
            }
            app.recordLog("INFO", "SUPABASE schedules ${if (pause) "paused" else "resumed"}.")
        }
        "mode" -> {
            check(dpm.isDeviceOwnerApp(context.packageName)) { "Kiosk commands require Device Owner." }
            when (payload.optString("value")) {
                "console" -> {
                    check(preferences.getStringSet("stage9_pinned_apps", emptySet()).orEmpty().isNotEmpty()) {
                        "Choose approved Console apps before enabling Console mode."
                    }
                    ManulHomeLauncher.setMode(context, preferences, ManulHomeLauncher.CONSOLE_ENABLED, true)
                }
                "kiosk" -> {
                    check(preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty().isNotEmpty()) {
                        "Choose approved Kiosk apps before enabling Kiosk mode."
                    }
                    ManulHomeLauncher.setMode(context, preferences, ManulHomeLauncher.MULTI_KIOSK_ACTIVE, true)
                }
                "off" -> ManulHomeLauncher.exitAll(context, preferences)
                else -> error("Unsupported remote Home mode.")
            }
            app.recordLog("INFO", "SUPABASE Home mode changed to ${payload.optString("value")}.")
        }
        "maintenance" -> {
            check(payload.optString("value") == "15") { "Unsupported maintenance duration." }
            check(dpm.isDeviceOwnerApp(context.packageName)) { "Maintenance commands require Device Owner." }
            val end = System.currentTimeMillis() + 15 * 60_000L
            check(preferences.edit().putLong("supabase_remote_maintenance_end", end).commit()) {
                "Could not save maintenance mode state."
            }
            SettingPolicyEnforcementManager.setSourceRestrictions(context, SettingRestrictionSource.REMOTE, emptySet())
            app.recordLog("INFO", "SUPABASE 15-minute maintenance mode started.")
        }
        "setting_value" -> {
            // Mirrored whole-app setting (see RemoteSettingsMirror catalog).
            val settingId = payload.optString("setting_id")
            val rawValue = payload.opt("value")
            val value: Any? = when (rawValue) {
                is Boolean, is Number, is String -> rawValue
                else -> error("Unsupported mirrored setting value.")
            }
            RemoteSettingsMirror.apply(context, preferences, settingId, value)
            app.recordLog("INFO", "SUPABASE mirrored setting $settingId updated.")
        }
        "schedule_toggle" -> {
            val scheduleId = payload.optLong("schedule_id", -1L)
            require(scheduleId > 0L) { "Invalid schedule ID." }
            val enabled = payload.optBoolean("enabled")
            val dao = app.database.weeklyScheduleDao()
            val stored = withContext(Dispatchers.IO) {
                dao.getAll().firstOrNull { it.schedule.id == scheduleId }
            } ?: error("Schedule no longer exists on the device.")
            withContext(Dispatchers.IO) {
                dao.save(stored.schedule.copy(enabled = enabled), stored.ranges, stored.apps)
            }
            app.recordLog("INFO", "SUPABASE schedule $scheduleId enabled=$enabled.")
        }
        "unlink_approve" -> {
            onUnlinkApproved()
            app.recordLog("INFO", "SUPABASE unlink approved by Admin.")
        }
        else -> error("Unsupported remote command.")
    }
}

internal fun restoreExpiredSupabaseMaintenance(context: Context, preferences: SharedPreferences) {
    val end = preferences.getLong("supabase_remote_maintenance_end", 0L)
    if (end <= 0L || end > System.currentTimeMillis()) return
    applySupabaseRemoteRestrictions(context, preferences)
    check(preferences.edit().remove("supabase_remote_maintenance_end").commit()) {
        "Could not clear expired maintenance state."
    }
    (context.applicationContext as? ManulApplication)?.recordLog("INFO", "SUPABASE maintenance mode ended; restrictions restored.")
}

private fun applySupabaseRemoteRestrictions(context: Context, preferences: SharedPreferences) {
    val maintenanceActive = preferences.getLong("supabase_remote_maintenance_end", 0L) > System.currentTimeMillis()
    val desired = if (maintenanceActive) emptySet() else {
        supabaseRemoteRestrictions.keys
            .filter { preferences.getBoolean("remote_block_$it", false) }
            .mapNotNullTo(mutableSetOf()) { supabaseRemoteRestrictions[it] }
    }
    SettingPolicyEnforcementManager.setSourceRestrictions(
        context,
        SettingRestrictionSource.REMOTE,
        desired,
    )
}
