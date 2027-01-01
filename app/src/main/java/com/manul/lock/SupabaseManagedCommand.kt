package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.UserManager
import com.manul.lock.security.PasswordManager
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun remoteProtectionRestriction(key: String): String? = supabaseRemoteProtectionRestrictions[key]

/**
 * Factory-reset block is one switch with two layers (Device Owner
 * restriction + Accessibility reset guard). A remote toggle from
 * either row applies both: enabling uses whichever layer is available
 * on the managed device, disabling clears every Manul source and both
 * preference keys together.
 */
private fun applyFactoryResetBlockRemote(
    context: Context,
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
    enabled: Boolean,
) {
    val isOwner = dpm.isDeviceOwnerApp(context.packageName)
    val accessibility = FactoryResetBlockSync.accessibilityActive(context)
    check(!enabled || isOwner || accessibility) {
        "Blocking factory reset requires Device Owner or the Settings Accessibility service on the managed device."
    }
    val previousDesired = FactoryResetBlockSync.desired(context, preferences)
    val previousRemote = preferences.getStringSet(
        SettingRestrictionSource.REMOTE_PROTECTION.preferenceKey, emptySet(),
    ).orEmpty().toSet()
    val previousManual = preferences.getStringSet(
        SettingRestrictionSource.MANUAL.preferenceKey, emptySet(),
    ).orEmpty().toSet()
    try {
        if (enabled) {
            // Record the remote source even without Device Owner, so
            // gaining ownership later reconciles the restriction.
            val desired = previousRemote.toMutableSet()
            desired += FactoryResetBlockSync.RESTRICTION
            SettingPolicyEnforcementManager.setSourceRestrictions(
                context, SettingRestrictionSource.REMOTE_PROTECTION, desired,
            )
            if (isOwner) {
                check(
                    SettingPolicyEnforcementManager.isRestrictionEnabled(
                        context, FactoryResetBlockSync.RESTRICTION,
                    ),
                ) { "Android did not apply the factory-reset restriction." }
            }
        } else {
            SettingPolicyEnforcementManager.clearRestrictionFromAllManulSources(
                context, FactoryResetBlockSync.RESTRICTION,
            )
        }
        FactoryResetBlockSync.saveDesired(preferences, enabled)
    } catch (error: Exception) {
        runCatching {
            SettingPolicyEnforcementManager.setSourceRestrictions(
                context, SettingRestrictionSource.REMOTE_PROTECTION, previousRemote,
            )
        }
        runCatching {
            SettingPolicyEnforcementManager.setSourceRestrictions(
                context, SettingRestrictionSource.MANUAL, previousManual,
            )
        }
        runCatching { FactoryResetBlockSync.saveDesired(preferences, previousDesired) }
        throw error
    }
}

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
    "airplane" to UserManager.DISALLOW_AIRPLANE_MODE,
    "assist" to UserManager.DISALLOW_ASSIST_CONTENT,
    "vpn" to UserManager.DISALLOW_CONFIG_VPN,
    "private_dns" to "disallow_config_private_dns" /* DISALLOW_CONFIG_PRIVATE_DNS, API 29 */,
    // No "password_change": it is now the local password-settings entry
    // block, not a UserManager restriction, so a remote command for it is
    // rejected as unknown instead of recording a ledger entry.
    "remove_work_profile" to UserManager.DISALLOW_REMOVE_MANAGED_PROFILE,
    "system_errors" to UserManager.DISALLOW_SYSTEM_ERROR_DIALOGS,
    // No "auto_rotate" / "lockscreen_notifications": Android has no
    // UserManager restriction for them (the old no_rotate /
    // no_lock_screen_notifications keys are not real restrictions and
    // addUserRestriction rejects them). They are applied remotely by
    // their dedicated branches below, exactly like the local toggles.
    "credentials" to UserManager.DISALLOW_CONFIG_CREDENTIALS,
    "factory_reset" to UserManager.DISALLOW_FACTORY_RESET,
    "network_reset" to UserManager.DISALLOW_NETWORK_RESET,
)

/**
 * Protections that must never be turned ON remotely: they cut the
 * device's connectivity, so the command that enables them can be the
 * last one the device ever receives. They are removed from the remote
 * UI; a command to turn one OFF is still accepted as a rescue path for
 * devices where it was enabled locally.
 */
private val remoteConnectivityKillers = setOf(
    "wifi_lock", "mobile_data", "mobile_networks", "vpn", "private_dns",
)

// Strict field accessors: optBoolean/optString silently default a
// missing or mistyped field (enabled -> false would turn a protection
// OFF on a malformed command). Every field a command needs must be
// present with the right JSON type, or the command is rejected whole.
private fun JSONObject.reqBoolean(name: String): Boolean {
    val value = opt(name)
    require(value is Boolean) { "Remote command field '$name' must be a boolean." }
    return value
}

private fun JSONObject.reqString(name: String): String {
    val value = opt(name)
    require(value is String && value.isNotBlank() && value.length <= 512) {
        "Remote command field '$name' must be a non-blank string."
    }
    return value
}

private fun JSONObject.reqLong(name: String): Long {
    val value = opt(name)
    require(value is Number && value.toDouble() % 1.0 == 0.0) {
        "Remote command field '$name' must be a whole number."
    }
    return value.toLong()
}

private const val PROCESSED_COMMANDS_KEY = "supabase_processed_command_hashes"

/**
 * Dedup + dispatch. The server queue can redeliver a command whose ACK
 * was lost (claim timeout / reclaim); applying it twice is not always
 * harmless (schedule pause would overwrite its restore set, maintenance
 * would extend). A hash of the exact payload is recorded after a
 * successful apply, and an identical redelivery is ACKed without
 * re-applying. Failed commands are never recorded, so they can retry.
 */
internal suspend fun applyManagedCommand(
    context: Context,
    app: ManulApplication,
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
    admin: ComponentName,
    payload: JSONObject,
    onUnlinkApproved: () -> Unit,
) {
    val hash = MessageDigest.getInstance("SHA-256")
        .digest(payload.toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    val processed = runCatching {
        preferences.getStringSet(PROCESSED_COMMANDS_KEY, emptySet())
    }.getOrNull().orEmpty()
    if (processed.any { it.substringBefore('|') == hash }) {
        app.recordLog("INFO", "SUPABASE duplicate remote command ignored.")
        return
    }
    applyManagedCommandInternal(context, app, preferences, dpm, admin, payload, onUnlinkApproved)
    // Record only after success; prune to the 48-hour queue window and
    // cap the set so it cannot grow without bound.
    val cutoff = System.currentTimeMillis() - 48 * 60 * 60_000L
    val kept = processed.filter { entry ->
        (entry.substringAfter('|', "0").toLongOrNull() ?: 0L) > cutoff
    }.takeLast(499) + "$hash|${System.currentTimeMillis()}"
    if (!preferences.edit().putStringSet(PROCESSED_COMMANDS_KEY, kept.toSet()).commit()) {
        // Applied but not recorded: log it; a redelivery would re-apply
        // an absolute-value command, which the branches tolerate.
        app.recordLog("WARN", "SUPABASE could not record processed command hash.")
    }
}

private suspend fun applyManagedCommandInternal(
    context: Context,
    app: ManulApplication,
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
    admin: ComponentName,
    payload: JSONObject,
    onUnlinkApproved: () -> Unit,
) {
    val issuedAt = payload.reqLong("issuedAt")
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
    when (payload.reqString("action")) {
        "protection_toggle" -> {
            val key = payload.reqString("key")
            val enabled = payload.reqBoolean("enabled")
            // Device-side hard boundary: even a command queued by an
            // older manager build cannot enable a protection that cuts
            // connectivity, account changes or credential recovery.
            // Turning one OFF remains the rescue path below.
            check(!RemoteManagementSafety.protectionEnableBlocked(key, enabled)) {
                "This protection cannot be enabled remotely because it can block connectivity or account recovery."
            }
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
                check(!enabled || isManulAccessibilityServiceEnabled(context, requiredService)) {
                    "The required Accessibility service must be enabled locally on the managed device."
                }
                check(preferences.edit().putBoolean(key, enabled).commit()) {
                    "Could not save the managed content-control setting."
                }
                app.recordLog("INFO", "SUPABASE content protection $key updated.")
                return
            }
            // Connectivity killers: enabling remotely is refused (it can
            // sever remote control itself); disabling is a rescue path.
            if (key in remoteConnectivityKillers) {
                check(!enabled) {
                    "This protection cuts device connectivity and cannot be enabled remotely."
                }
                check(dpm.isDeviceOwnerApp(context.packageName)) {
                    "Protection commands require Device Owner."
                }
                val restriction = when (key) {
                    "wifi_lock" -> UserManager.DISALLOW_CONFIG_WIFI
                    "vpn" -> UserManager.DISALLOW_CONFIG_VPN
                    "private_dns" -> "disallow_config_private_dns" /* DISALLOW_CONFIG_PRIVATE_DNS, API 29 */
                    else -> UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS
                }
                SettingPolicyEnforcementManager.setManualRestriction(context, restriction, false)
                check(
                    !SettingPolicyEnforcementManager.isManualRestrictionEnabled(context, restriction),
                ) { "Android did not clear the connectivity restriction." }
                if (key == "wifi_lock") {
                    // Best effort: turning Wi-Fi back on is deprecated
                    // for apps; the cleared restriction at least lets
                    // the user re-enable it locally.
                    runCatching {
                        val wifi = context.applicationContext
                            .getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                        if (!wifi.isWifiEnabled) wifi.setWifiEnabled(true)
                    }
                }
                check(preferences.edit().putBoolean(key, false).commit()) {
                    "Could not save the managed protection state."
                }
                app.recordLog("INFO", "SUPABASE connectivity protection $key turned off remotely.")
                return
            }
            // App-info guards: preference enforced by the Settings
            // Accessibility service, exactly like the local toggle.
            if (key in setOf("disable_archive", "force_stop_clear", "open_app")) {
                check(
                    !enabled || isManulAccessibilityServiceEnabled(
                        context, SettingsAndShadeAccessibilityService::class.java,
                    ),
                ) {
                    "The Settings Accessibility service must be enabled locally on the managed device."
                }
                check(preferences.edit().putBoolean(key, enabled).commit()) {
                    "Could not save the managed guard setting."
                }
                app.recordLog("INFO", "SUPABASE app-info guard $key updated.")
                return
            }
            if (key == "block_app_stop_settings") {
                AppStopBlock.setEnabled(context, preferences, enabled)
                check(AppStopBlock.isEnabled(preferences) == enabled) {
                    "Android did not apply the app-stop block."
                }
                app.recordLog("INFO", "SUPABASE app-stop block updated.")
                return
            }
            if (key == "watermark") {
                check(!enabled || android.provider.Settings.canDrawOverlays(context)) {
                    "Overlay permission must be approved locally before enabling the watermark remotely."
                }
                val previous = preferences.getBoolean(key, false)
                check(preferences.edit().putBoolean(key, enabled).commit()) {
                    "Could not save the watermark state."
                }
                try {
                    if (enabled) {
                        check(
                            context.startForegroundService(
                                android.content.Intent(context, WatermarkOverlayService::class.java),
                            ) != null,
                        ) { "Android did not start the watermark overlay." }
                    } else {
                        context.stopService(
                            android.content.Intent(context, WatermarkOverlayService::class.java),
                        )
                    }
                } catch (error: Exception) {
                    runCatching { preferences.edit().putBoolean(key, previous).commit() }
                    throw error
                }
                app.recordLog("INFO", "SUPABASE watermark updated.")
                return
            }
            if (key == "incoming_calls") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val roleManager = context.getSystemService(android.app.role.RoleManager::class.java)
                    val roleHeld = roleManager?.isRoleHeld(
                        android.app.role.RoleManager.ROLE_CALL_SCREENING,
                    ) == true
                    check(!enabled || roleHeld) {
                        "The call-screening role must be approved locally on the managed device."
                    }
                    check(preferences.edit().putBoolean(key, enabled).commit()) {
                        "Could not save the call-screening state."
                    }
                    app.recordLog("INFO", "SUPABASE incoming-call block updated.")
                    return
                } else {
                    error("Call screening requires Android 10 or later.")
                }
            }
            if (key == FactoryResetBlockSync.PROTECTION_KEY) {
                applyFactoryResetBlockRemote(context, preferences, dpm, enabled)
                app.recordLog("INFO", "SUPABASE factory-reset block updated (both layers).")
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
                "auto_rotate" -> {
                    // Same continuing block as the local toggle, including
                    // the observer that turns rotation back off if another
                    // surface re-enables it.
                    if (enabled) {
                        check(android.provider.Settings.System.canWrite(context)) {
                            "Write-settings permission must be approved locally before blocking auto-rotate remotely."
                        }
                        check(AutoRotateBlock.enable(context, preferences)) {
                            "Android did not apply the auto-rotate block."
                        }
                        AutoRotateBlock.startObserving(context, preferences)
                    } else {
                        val result = AutoRotateBlock.disable(context, preferences)
                        check(result.desiredCleared) {
                            "Could not save the auto-rotate state."
                        }
                    }
                }
                "lockscreen_notifications" -> {
                    // Same enforcement as the local toggle: keyguard
                    // disabled-features flag, snapshot restored on
                    // turn-off.
                    val currentFlags = dpm.getKeyguardDisabledFeatures(admin)
                    if (enabled) {
                        if (!preferences.contains(
                                "lockscreen_notifications_restore_flags",
                            )
                        ) {
                            check(
                                preferences.edit().putInt(
                                    "lockscreen_notifications_restore_flags",
                                    currentFlags,
                                ).commit(),
                            ) { "Could not snapshot keyguard flags." }
                        }
                        val targetFlags = resolveKeyguardDisabledFeatures(
                            currentFlags = currentFlags,
                            notificationFlags = lockscreenNotificationFlags(),
                            blocked = true,
                        )
                        dpm.setKeyguardDisabledFeatures(admin, targetFlags)
                        check(dpm.getKeyguardDisabledFeatures(admin) == targetFlags) {
                            "Android did not apply the lockscreen notification policy."
                        }
                        check(preferences.edit().putBoolean(key, true).commit()) {
                            "Could not save lockscreen notification state."
                        }
                    } else {
                        val hadSnapshot = preferences.contains(
                            "lockscreen_notifications_restore_flags",
                        )
                        val targetFlags = if (hadSnapshot) {
                            preferences.getInt(
                                "lockscreen_notifications_restore_flags", 0,
                            )
                        } else {
                            resolveKeyguardDisabledFeatures(
                                currentFlags = currentFlags,
                                notificationFlags = lockscreenNotificationFlags(),
                                blocked = false,
                            )
                        }
                        dpm.setKeyguardDisabledFeatures(admin, targetFlags)
                        check(dpm.getKeyguardDisabledFeatures(admin) == targetFlags) {
                            "Android did not restore the lockscreen notification policy."
                        }
                        check(
                            preferences.edit().putBoolean(key, false)
                                .remove("lockscreen_notifications_restore_flags")
                                .commit(),
                        ) { "Could not save lockscreen notification state." }
                    }
                }
                "camera" -> {
                    val previous = dpm.getCameraDisabled(admin)
                    try {
                        dpm.setCameraDisabled(admin, enabled)
                        check(dpm.getCameraDisabled(admin) == enabled) {
                            "Android did not apply the camera policy."
                        }
                    } catch (error: Exception) {
                        runCatching { dpm.setCameraDisabled(admin, previous) }
                        throw error
                    }
                }
                "screen_capture" -> {
                    val previous = dpm.getScreenCaptureDisabled(admin)
                    try {
                        dpm.setScreenCaptureDisabled(admin, enabled)
                        check(dpm.getScreenCaptureDisabled(admin) == enabled) {
                            "Android did not apply the screen-capture policy."
                        }
                    } catch (error: Exception) {
                        runCatching { dpm.setScreenCaptureDisabled(admin, previous) }
                        throw error
                    }
                }
                "backup_service" -> {
                    val previous = preferences.getBoolean("backup_service", false)
                    try {
                        dpm.setBackupServiceEnabled(admin, !enabled)
                        check(preferences.edit().putBoolean("backup_service", enabled).commit()) {
                            "Could not save the backup policy state."
                        }
                    } catch (error: Exception) {
                        runCatching { dpm.setBackupServiceEnabled(admin, !previous) }
                        runCatching {
                            preferences.edit().putBoolean("backup_service", previous).commit()
                        }
                        throw error
                    }
                }
                "nfc" -> {
                    // Same enforcement as the local toggle: Beam always,
                    // NFC radio on Android 15+, Settings guard below that.
                    check(
                        !enabled || Build.VERSION.SDK_INT >= 35 ||
                            isManulAccessibilityServiceEnabled(
                                context, SettingsAndShadeAccessibilityService::class.java,
                            ),
                    ) {
                        "The Settings Accessibility service must be enabled locally on the managed device."
                    }
                    val restrictions = buildList {
                        add(UserManager.DISALLOW_OUTGOING_BEAM)
                        if (Build.VERSION.SDK_INT >= 35) {
                            add(UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO)
                        }
                    }
                    val previous = restrictions.associateWith {
                        SettingPolicyEnforcementManager.isManualRestrictionEnabled(context, it)
                    }
                    try {
                        restrictions.forEach {
                            SettingPolicyEnforcementManager.setManualRestriction(context, it, enabled)
                            check(
                                SettingPolicyEnforcementManager
                                    .isManualRestrictionEnabled(context, it) == enabled,
                            ) { "Android did not apply the NFC policy." }
                        }
                        check(preferences.edit().putBoolean(key, enabled).commit()) {
                            "Could not save the NFC state."
                        }
                    } catch (error: Exception) {
                        previous.forEach { (restriction, wasEnabled) ->
                            runCatching {
                                SettingPolicyEnforcementManager
                                    .setManualRestriction(context, restriction, wasEnabled)
                            }
                        }
                        throw error
                    }
                }
                "auto_time", "auto_timezone" -> {
                    // Enable-only remotely: turning automatic time off
                    // lets the clock drift, which breaks TLS/Supabase
                    // and therefore remote control itself. Turning it
                    // off stays a local action.
                    check(enabled) {
                        "Automatic time/timezone cannot be turned off remotely."
                    }
                    if (key == "auto_timezone") {
                        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            "Automatic timezone requires Android 11 or later."
                        }
                    }
                    val restoreKey = "${key}_restore_enabled"
                    val globalKey = if (key == "auto_time") {
                        android.provider.Settings.Global.AUTO_TIME
                    } else {
                        android.provider.Settings.Global.AUTO_TIME_ZONE
                    }
                    if (!preferences.contains(restoreKey)) {
                        val current = android.provider.Settings.Global.getInt(
                            context.contentResolver, globalKey, 1,
                        ) == 1
                        check(preferences.edit().putBoolean(restoreKey, current).commit()) {
                            "Could not snapshot the automatic-time state."
                        }
                    }
                    if (key == "auto_time") {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            dpm.setAutoTimeEnabled(admin, true)
                        } else {
                            dpm.setAutoTimeRequired(admin, true)
                        }
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        dpm.setAutoTimeZoneEnabled(admin, true)
                    } else {
                        error("Automatic timezone requires Android 11 or later.")
                    }
                    check(
                        android.provider.Settings.Global.getInt(
                            context.contentResolver, globalKey, 0,
                        ) == 1,
                    ) { "Android did not apply the automatic-time policy." }
                    SettingPolicyEnforcementManager.setManualRestriction(
                        context, UserManager.DISALLOW_CONFIG_DATE_TIME, true,
                    )
                    check(
                        SettingPolicyEnforcementManager.isManualRestrictionEnabled(
                            context, UserManager.DISALLOW_CONFIG_DATE_TIME,
                        ),
                    ) { "Android did not lock date/time settings." }
                    check(preferences.edit().putBoolean(key, true).commit()) {
                        "Could not save the automatic-time state."
                    }
                }
                "keyguard" -> {
                    val previousDesired = preferences.getBoolean(key, false)
                    if (enabled && !preferences.contains("keyguard_restore_disabled")) {
                        check(
                            preferences.edit()
                                .putBoolean("keyguard_restore_disabled", previousDesired)
                                .commit(),
                        ) { "Could not snapshot the keyguard state." }
                    }
                    val target = if (enabled) {
                        true
                    } else {
                        preferences.getBoolean("keyguard_restore_disabled", false)
                    }
                    check(dpm.setKeyguardDisabled(admin, target)) {
                        "Android did not allow the keyguard change."
                    }
                    val editor = preferences.edit().putBoolean(key, enabled)
                    if (!enabled) editor.remove("keyguard_restore_disabled")
                    check(editor.commit()) { "Could not save the keyguard state." }
                }
                "third_party_capture" -> {
                    // Shares the capture policy with screen_capture:
                    // policy stays on while either protection is on.
                    val otherDesired = preferences.getBoolean("screen_capture", false)
                    val previous = dpm.getScreenCaptureDisabled(admin)
                    try {
                        dpm.setScreenCaptureDisabled(admin, enabled || otherDesired)
                        check(
                            dpm.getScreenCaptureDisabled(admin) == (enabled || otherDesired),
                        ) { "Android did not apply the screen-capture policy." }
                        check(preferences.edit().putBoolean(key, enabled).commit()) {
                            "Could not save the capture state."
                        }
                    } catch (error: Exception) {
                        runCatching { dpm.setScreenCaptureDisabled(admin, previous) }
                        throw error
                    }
                }
                else -> {
                    val restriction = requireNotNull(remoteProtectionRestriction(key)) {
                        "Unsupported remote protection."
                    }
                    if (enabled) {
                        val desired = preferences.getStringSet(
                            SettingRestrictionSource.REMOTE_PROTECTION.preferenceKey,
                            emptySet(),
                        ).orEmpty().toMutableSet()
                        desired += restriction
                        SettingPolicyEnforcementManager.setSourceRestrictions(
                            context,
                            SettingRestrictionSource.REMOTE_PROTECTION,
                            desired,
                        )
                        check(SettingPolicyEnforcementManager.isRestrictionEnabled(context, restriction)) {
                            "Android did not apply the protection restriction."
                        }
                    } else {
                        SettingPolicyEnforcementManager.clearRestrictionFromAllManulSources(context, restriction)
                        check(
                            !(context.getSystemService(Context.USER_SERVICE) as UserManager)
                                .hasUserRestriction(restriction),
                        ) { "Android still enforces this restriction from another administrator." }
                    }
                }
            }
            app.recordLog("INFO", "SUPABASE protection $key updated.")
        }
        "guard_toggle" -> {
            val key = payload.reqString("key")
            val rule = stageFiveGuardRules.firstOrNull { it.preferenceKey == key }
                ?: error("Unsupported remote guard setting.")
            val enabled = payload.reqBoolean("enabled")
            check(!RemoteManagementSafety.guardEnableBlocked(rule.id, enabled)) {
                "Self-protection can only be enabled on the device itself, not remotely."
            }
            // Guard rules are enforced by the Settings/shade
            // Accessibility service (keyword guard also by the media
            // service). Enabling one remotely while its service is off
            // would ACK a protection that enforces nothing.
            if (enabled && rule.id !in setOf(
                    "status_bar", "settings_owner_hidden", "reset_options",
                )
            ) {
                check(
                    isManulAccessibilityServiceEnabled(
                        context, SettingsAndShadeAccessibilityService::class.java,
                    ),
                ) {
                    "The Settings Accessibility service must be enabled locally on the managed device."
                }
                if (rule.id == "on_screen_keyword") {
                    check(
                        isManulAccessibilityServiceEnabled(
                            context, MediaAndKeywordAccessibilityService::class.java,
                        ),
                    ) {
                        "The media/keyword Accessibility service must be enabled locally on the managed device."
                    }
                }
            }
            val previousGuardValue = preferences.getBoolean(key, rule.defaultEnabled)
            when (rule.id) {
                "reset_options" -> {
                    // Same switch as factory_reset: apply both layers.
                    applyFactoryResetBlockRemote(context, preferences, dpm, enabled)
                }
                "settings_owner_hidden" -> {
                    check(!enabled) {
                        "Hiding Android Settings is disabled to preserve recovery access."
                    }
                    check(dpm.isDeviceOwnerApp(context.packageName)) {
                        "Restoring Android Settings requires Device Owner."
                    }
                    setManulApplicationHidden(
                        context,
                        "com.android.settings",
                        hidden = false,
                        label = "Settings",
                        source = HiddenAppSources.REMOTE,
                    )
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
            try {
                if (rule.id != "reset_options") {
                    check(preferences.edit().putBoolean(key, enabled).commit()) {
                        "Could not save the managed guard setting."
                    }
                }
            } catch (error: Exception) {
                // Roll the status-bar policy back to the previous guard
                // value so policy and preference never disagree.
                if (rule.id in setOf("status_bar", "settings_owner_hidden") &&
                    dpm.isDeviceOwnerApp(context.packageName)
                ) {
                    runCatching {
                        dpm.setStatusBarDisabled(
                            admin,
                            statusBarDisabled(preferences, key, previousGuardValue),
                        )
                    }
                }
                throw error
            }
            app.recordLog("INFO", "SUPABASE guard $key updated.")
        }
        "preference_toggle" -> {
            val key = payload.reqString("key")
            require(key in setOf("dark_mode", "hebrew", "checkbox_mode", "controls_on_right")) {
                "Unsupported remote appearance preference."
            }
            check(preferences.edit().putBoolean(key, payload.reqBoolean("enabled")).commit()) {
                "Could not save the managed appearance preference."
            }
            app.recordLog("INFO", "SUPABASE appearance preference $key updated.")
        }
        "app_control" -> {
            check(dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName)) {
                "App commands require Device/Profile Owner."
            }
            val packageName = payload.reqString("package_name")
            require(
                packageName != context.packageName &&
                    packageName.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")),
            ) { "Invalid app package." }
            val operation = payload.reqString("operation")
            require(operation in setOf("hide", "unhide", "suspend", "resume")) {
                "Unsupported remote app operation."
            }
            if (operation in setOf("hide", "suspend")) {
                requireNonessentialApp(context, packageName)
            }
            if (operation in setOf("hide", "unhide")) {
                // Snapshot/restore like the local UI: hide remembers the
                // original visibility, unhide restores exactly that
                // instead of blindly forcing visible (which would undo
                // a hide the owner set by other means). No snapshot =
                // refuse rather than guess the original state.
                val currentlyHidden = dpm.isApplicationHidden(admin, packageName)
                val targetHidden = operation == "hide"
                if (targetHidden &&
                    AppStateMemory.originalValue(preferences, packageName, "hidden") == null
                ) {
                    AppStateMemory.rememberOriginalValue(
                        preferences, packageName, "hidden", currentlyHidden.toString(),
                    )
                }
                // Central ledger path: hide is recorded before Android
                // applies it; explicit remote unhide always shows the
                // app and clears the ledger only after verification.
                setManulApplicationHidden(
                    context,
                    packageName,
                    hidden = targetHidden,
                    source = HiddenAppSources.REMOTE,
                )
                AppStateMemory.setHidden(preferences, packageName, targetHidden, currentlyHidden)
                if (operation == "unhide") {
                    AppStateMemory.clearOriginalValue(preferences, packageName, "hidden")
                }
                app.recordLog("INFO", "SUPABASE app visibility updated for $packageName hidden=$targetHidden.")
                return
            }
            val remotePackages = PolicyEnforcementManager.sourcePackages(
                preferences,
                RestrictionSource.REMOTE,
            ).toMutableSet()
            val wasRemotelySuspended = packageName in remotePackages
            val isRemotelySuspended = operation == "suspend"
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
            val previousRemotePackages = remotePackages.toSet()
            if (targetRemoteState) remotePackages += packageName else remotePackages -= packageName
            try {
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
            } catch (error: Exception) {
                // Roll the remote source set back so a half-applied
                // suspend/resume never disagrees with the ACK.
                runCatching {
                    PolicyEnforcementManager.setSourcePackages(
                        context, RestrictionSource.REMOTE, previousRemotePackages,
                    )
                }
                throw error
            }
            if (!isRemotelySuspended) {
                AppStateMemory.clearOriginalValue(preferences, packageName, "remote_suspended")
            }
            app.recordLog("INFO", "SUPABASE app suspension updated for $packageName.")
        }
        "restriction" -> {
            check(dpm.isDeviceOwnerApp(context.packageName)) { "Restriction commands require Device Owner." }
            val parts = payload.reqString("value").split(':')
            require(parts.size == 2 && parts[0] in supabaseRemoteRestrictions && parts[1] in setOf("block", "allow")) {
                "Unsupported remote restriction."
            }
            // Wi-Fi config block can sever remote control itself:
            // enabling it remotely is refused; "allow" stays as rescue.
            check(!(parts[0] == "wifi" && parts[1] == "block")) {
                "Wi-Fi settings cannot be blocked remotely."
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
                // Re-apply the restored state; restoring only the
                // preference would leave enforcement on the new value.
                runCatching { applySupabaseRemoteRestrictions(context, preferences) }
                runCatching { scheduleSupabaseMaintenanceEnd(context, preferences) }
                throw error
            }
            app.recordLog("INFO", "SUPABASE restriction ${parts[0]}=${parts[1]}.")
        }
        "schedule" -> {
            val scheduleValue = payload.reqString("value")
            require(scheduleValue in setOf("pause", "resume")) {
                "Unsupported remote schedule command."
            }
            val pause = scheduleValue == "pause"
            val dao = app.database.weeklyScheduleDao()
            val schedules = withContext(Dispatchers.IO) { dao.getAll() }
            if (pause) {
                // Merge with any existing restore set: a repeated pause
                // must never overwrite the ids saved by the first pause
                // with the (now smaller) still-enabled set.
                val existingRestoreIds = preferences
                    .getStringSet("supabase_remote_schedule_restore_ids", emptySet())
                    .orEmpty()
                val enabledIds = schedules.filter { it.schedule.enabled }
                    .map { it.schedule.id.toString() }.toSet()
                check(
                    preferences.edit().putStringSet(
                        "supabase_remote_schedule_restore_ids",
                        existingRestoreIds + enabledIds,
                    ).commit(),
                ) { "Could not save schedule state." }
                val changed = mutableListOf<Long>()
                try {
                    withContext(Dispatchers.IO) {
                        schedules.filter { it.schedule.enabled }.forEach { stored ->
                            dao.save(stored.schedule.copy(enabled = false), stored.ranges, stored.apps)
                            changed += stored.schedule.id
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Roll back the schedules already paused in this run;
                    // the restore set stays for a clean retry.
                    runCatching {
                        withContext(Dispatchers.IO) {
                            schedules.filter { it.schedule.id in changed }.forEach { stored ->
                                dao.save(stored.schedule.copy(enabled = true), stored.ranges, stored.apps)
                            }
                        }
                    }
                    throw error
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
            check(
                dpm.isDeviceOwnerApp(context.packageName) ||
                    dpm.isProfileOwnerApp(context.packageName),
            ) { "Kiosk commands require Device/Profile Owner." }
            when (payload.reqString("value")) {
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
                "off" -> ManulHomeLauncher.exitForeground(context, preferences)
                else -> error("Unsupported remote Home mode.")
            }
            app.recordLog("INFO", "SUPABASE Home mode changed to ${payload.reqString("value")}.")
        }
        "maintenance" -> {
            val minutes = payload.reqString("value").toIntOrNull()
            check(minutes != null && minutes in 1..MAX_UNLOCK_MINUTES) {
                "Unsupported maintenance duration."
            }
            check(dpm.isDeviceOwnerApp(context.packageName)) { "Maintenance commands require Device Owner." }
            val previousEnd = preferences.getLong("supabase_remote_maintenance_end", 0L)
            val end = System.currentTimeMillis() + minutes * 60_000L
            check(preferences.edit().putLong("supabase_remote_maintenance_end", end).commit()) {
                "Could not save maintenance mode state."
            }
            try {
                SettingPolicyEnforcementManager.setSourceRestrictions(context, SettingRestrictionSource.REMOTE, emptySet())
            } catch (error: Exception) {
                // No maintenance window without the restrictions lifted,
                // and no lifted restrictions without the window.
                runCatching {
                    if (previousEnd > 0L) {
                        preferences.edit().putLong("supabase_remote_maintenance_end", previousEnd).commit()
                    } else {
                        preferences.edit().remove("supabase_remote_maintenance_end").commit()
                    }
                }
                runCatching { applySupabaseRemoteRestrictions(context, preferences) }
                throw error
            }
            scheduleSupabaseMaintenanceEnd(context, preferences)
            app.recordLog("INFO", "SUPABASE $minutes-minute maintenance mode started.")
        }
        "setting_value" -> {
            // Mirrored whole-app setting (see RemoteSettingsMirror catalog).
            val settingId = payload.reqString("setting_id")
            val rawValue = payload.opt("value")
            val value: Any? = when (rawValue) {
                is Boolean, is Number, is String -> rawValue
                else -> error("Unsupported mirrored setting value.")
            }
            RemoteSettingsMirror.apply(context, preferences, settingId, value)
            app.recordLog("INFO", "SUPABASE mirrored setting $settingId updated.")
        }
        "schedule_toggle" -> {
            val scheduleId = payload.reqLong("schedule_id")
            require(scheduleId > 0L) { "Invalid schedule ID." }
            val enabled = payload.reqBoolean("enabled")
            val dao = app.database.weeklyScheduleDao()
            val stored = withContext(Dispatchers.IO) {
                dao.getAll().firstOrNull { it.schedule.id == scheduleId }
            } ?: error("Schedule no longer exists on the device.")
            withContext(Dispatchers.IO) {
                dao.save(stored.schedule.copy(enabled = enabled), stored.ranges, stored.apps)
            }
            app.recordLog("INFO", "SUPABASE schedule $scheduleId enabled=$enabled.")
        }
        "app_lock_password_delete" -> {
            // Remote admin deletes the separate app-lock password (e.g.
            // forgotten on the managed device). No secret is transmitted;
            // only an already paired/approved manager can queue this, and
            // the lock turns off with the password so no app stays gated
            // with no way in. Selection is kept for re-enabling later.
            val passwordManager = PasswordManager(EncryptedPasswordStore(preferences))
            // Atomic disable+delete in one commit (never lock-on with
            // the separate password already gone).
            deleteAppLockPasswordAndDisable(preferences)
            check(!passwordManager.hasAppLockPassword) {
                "App-lock password was not deleted on the device."
            }
            check(!AppLockStore.isEnabled(preferences)) {
                "App lock did not turn off on the device."
            }
            app.recordLog("INFO", "SUPABASE app-lock password deleted remotely; app lock off.")
        }
        // No sender exists in the app and unlinking remotely would cut
        // management with no way back: always refuse.
        "unlink_approve" -> error("Remote unlink is not supported.")
        else -> error("Unsupported remote command.")
    }
}

internal fun maintenanceAlarmTarget(end: Long, now: Long): Long? = end.takeIf { it > now }

internal fun scheduleSupabaseMaintenanceEnd(context: Context, preferences: SharedPreferences) {
    val end = preferences.getLong("supabase_remote_maintenance_end", 0L)
    val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val pending = PendingIntent.getBroadcast(
        context, 1535,
        Intent(context, SupabaseMaintenanceReceiver::class.java)
            .setAction("com.manul.lock.MAINTENANCE_END"),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val target = maintenanceAlarmTarget(end, System.currentTimeMillis())
    if (target == null) {
        alarms.cancel(pending)
        if (end > 0L) restoreExpiredSupabaseMaintenance(context, preferences)
        return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target, pending)
    } else {
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target, pending)
        } catch (error: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target, pending)
        }
    }
}

class SupabaseMaintenanceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? ManulApplication ?: return
        runCatching { restoreExpiredSupabaseMaintenance(context, app.securePreferences) }
        runCatching { scheduleSupabaseMaintenanceEnd(context, app.securePreferences) }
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
