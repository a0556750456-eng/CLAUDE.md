package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun remoteProtectionRestriction(key: String): String? = when (key) {
    "safe_boot" -> UserManager.DISALLOW_SAFE_BOOT
    "usb_file_transfer" -> UserManager.DISALLOW_USB_FILE_TRANSFER
    "physical_media" -> UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA
    "unknown_sources" -> UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES
    "uninstall_apps" -> UserManager.DISALLOW_UNINSTALL_APPS
    "mobile_networks" -> UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS
    else -> null
}

private val supabaseRemoteRestrictions = mapOf(
    "wifi" to UserManager.DISALLOW_CONFIG_WIFI,
    "bluetooth" to UserManager.DISALLOW_CONFIG_BLUETOOTH,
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
    require(issuedAt in (System.currentTimeMillis() - 5 * 60_000L)..(System.currentTimeMillis() + 30_000L)) {
        "Expired or invalid remote command."
    }
    when (payload.optString("action")) {
        "protection_toggle" -> {
            check(dpm.isDeviceOwnerApp(context.packageName)) {
                "Protection commands require Device Owner."
            }
            val key = payload.optString("key")
            val enabled = payload.optBoolean("enabled")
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


/**
 * Local approval queue for state-changing remote actions. The sync service may enqueue
 * commands, but only an explicit action in the managed-device UI can execute them.
 */
internal object SupabaseLocalCommandQueue {
    private const val PREF_KEY = "supabase_local_pending_commands"

    @Synchronized
    fun read(preferences: SharedPreferences): JSONArray =
        runCatching { JSONArray(preferences.getString(PREF_KEY, "[]")) }.getOrDefault(JSONArray())

    @Synchronized
    fun enqueue(preferences: SharedPreferences, command: JSONObject) {
        val id = command.optString("id")
        if (id.isBlank()) return
        val current = read(preferences)
        if ((0 until current.length()).any { current.optJSONObject(it)?.optString("id") == id }) return
        current.put(JSONObject(command.toString()))
        check(preferences.edit().putString(PREF_KEY, current.toString()).commit()) {
            "Could not save the remote command for local approval."
        }
    }

    @Synchronized
    fun update(preferences: SharedPreferences, command: JSONObject) {
        val id = command.optString("id")
        if (id.isBlank()) return
        val current = read(preferences)
        val updated = JSONArray()
        var replaced = false
        for (index in 0 until current.length()) {
            val item = current.optJSONObject(index) ?: continue
            if (item.optString("id") == id) {
                updated.put(JSONObject(command.toString()))
                replaced = true
            } else {
                updated.put(item)
            }
        }
        if (!replaced) updated.put(JSONObject(command.toString()))
        check(preferences.edit().putString(PREF_KEY, updated.toString()).commit()) {
            "Could not update the local command approval state."
        }
    }

    @Synchronized
    fun remove(preferences: SharedPreferences, commandId: String) {
        val current = read(preferences)
        val updated = JSONArray()
        for (index in 0 until current.length()) {
            val item = current.optJSONObject(index) ?: continue
            if (item.optString("id") != commandId) updated.put(item)
        }
        check(preferences.edit().putString(PREF_KEY, updated.toString()).commit()) {
            "Could not update the local approval queue."
        }
    }

    fun markUnlockProcessed(preferences: SharedPreferences, requestId: String) {
        val processed = preferences.getStringSet("supabase_processed_unlock_requests", emptySet())
            .orEmpty().toMutableSet()
        processed += requestId
        check(preferences.edit().putStringSet("supabase_processed_unlock_requests", processed).commit()) {
            "Could not save the unlock request decision."
        }
    }
}
