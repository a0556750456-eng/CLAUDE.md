package com.manul.lock

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Keeps the managed device registered and processes signed-in Supabase commands while in background. */
class SupabaseRemoteManagementService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Supabase remote management", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val hebrew = (application as ManulApplication).securePreferences.getBoolean("hebrew", true)
        startForeground(
            NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_manul)
                .setContentTitle(if (hebrew) "ניהול מרחוק פעיל" else "Remote management active")
                .setContentText(if (hebrew) "המכשיר מסונכרן עם Supabase." else "Device is syncing with Supabase.")
                .setOngoing(true)
                .build(),
        )
        serviceScope.launch { syncLoop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun syncLoop() {
        val app = application as ManulApplication
        val preferences = app.securePreferences
        val repository = SupabaseRemoteRepository(preferences)
        val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = manulAdminComponent(this)
        var lastError = ""
        while (serviceScope.isActive) {
            if (preferences.getString(SUPABASE_REMOTE_ROLE, "") != "managed" || !repository.isSignedIn) {
                stopSelf()
                return
            }
            try {
                val deviceId = preferences.getString(SUPABASE_REMOTE_DEVICE_ID, "").orEmpty()
                check(deviceId.isNotBlank()) { "Managed device ID is missing." }
                val deviceName = preferences.getString("supabase_remote_device_name", Build.MODEL).orEmpty()
                repository.registerDevice(deviceId, deviceName, BuildConfig.VERSION_NAME)
                repository.updateDeviceHeartbeat(deviceId, BuildConfig.VERSION_NAME)
                val lastAppsSync = preferences.getLong("supabase_remote_apps_sync_at", 0L)
                if (System.currentTimeMillis() - lastAppsSync >= APPS_SYNC_INTERVAL_MS) {
                    val appRows = JSONArray()
                    packageManager.getInstalledApplications(android.content.pm.PackageManager.GET_META_DATA)
                        .filter { it.packageName != packageName && it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }
                        .forEach { info ->
                            val appName = runCatching { packageManager.getApplicationLabel(info).toString() }
                                .getOrDefault(info.packageName)
                            val hidden = runCatching { dpm.isApplicationHidden(admin, info.packageName) }.getOrDefault(false)
                            val suspended = runCatching { dpm.isPackageSuspended(admin, info.packageName) }.getOrDefault(false)
                            appRows.put(JSONObject()
                                .put("package_name", info.packageName)
                                .put("app_name", appName)
                                .put("is_hidden", hidden)
                                .put("is_disabled", suspended))
                        }
                    repository.replaceInstalledApps(deviceId, appRows)
                    preferences.edit().putLong("supabase_remote_apps_sync_at", System.currentTimeMillis()).apply()
                }

                val batteryManager = getSystemService(BATTERY_SERVICE) as BatteryManager
                val battery = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                val version = preferences.getLong("supabase_remote_state_version", 0L) + 1L
                val guardRules = JSONObject()
                stageFiveGuardRules.forEach { rule ->
                    guardRules.put(rule.preferenceKey, preferences.getBoolean(rule.preferenceKey, rule.defaultEnabled))
                }
                // Report the same effective protection values used by Manul's native settings screens.
                // The administrator UI renders this target-device snapshot, never local admin preferences.
                val protections = JSONObject()
                devicePolicyProtections.forEach { protection ->
                    protections.put(
                        protection.id,
                        runCatching { protectionIsActive(this, dpm, protection) }.getOrDefault(false),
                    )
                }
                val userManager = getSystemService(USER_SERVICE) as android.os.UserManager
                protections.put("wifi_lock", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_CONFIG_WIFI))
                protections.put("safe_boot", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_SAFE_BOOT))
                protections.put("usb_file_transfer", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_USB_FILE_TRANSFER))
                protections.put("physical_media", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA))
                protections.put("unknown_sources", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES))
                protections.put("uninstall_apps", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_UNINSTALL_APPS))
                protections.put("mobile_networks", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS))
                val settingsSnapshot = JSONObject()
                    .put("guard_rules", guardRules)
                    .put("protections", protections)
                    .put("appearance", JSONObject()
                        .put("dark_mode", preferences.getBoolean("dark_mode", false))
                        .put("hebrew", preferences.getBoolean("hebrew", true))
                        .put("checkbox_mode", preferences.getBoolean("checkbox_mode", false))
                        .put("controls_on_right", preferences.getBoolean("controls_on_right", false)))
                    .put("remote", JSONObject()
                        .put("wifi_blocked", preferences.getBoolean("remote_block_wifi", false))
                        .put("bluetooth_blocked", preferences.getBoolean("remote_block_bluetooth", false))
                        .put("home_mode_active", ManulHomeLauncher.isActive(preferences)))
                val schedulesSnapshot = JSONArray()
                app.database.weeklyScheduleDao().getAll().forEach { stored ->
                    val ranges = JSONArray()
                    stored.ranges.sortedBy { it.position }.forEach { range ->
                        ranges.put(JSONObject()
                            .put("start_minute", range.startMinute)
                            .put("end_minute", range.endMinute))
                    }
                    val packages = JSONArray()
                    stored.apps.forEach { packages.put(it.packageName) }
                    schedulesSnapshot.put(JSONObject()
                        .put("id", stored.schedule.id)
                        .put("name", stored.schedule.name)
                        .put("enabled", stored.schedule.enabled)
                        .put("days_mask", stored.schedule.daysMask)
                        .put("app_policy", stored.schedule.appPolicy)
                        .put("home_mode", stored.schedule.homeMode ?: JSONObject.NULL)
                        .put("ranges", ranges)
                        .put("apps", packages))
                }
                repository.saveState(
                    deviceId,
                    JSONObject()
                        .put("device_model", Build.MODEL)
                        .put("app_version", BuildConfig.VERSION_NAME)
                        .put("battery_percent", battery.takeIf { it in 0..100 } ?: JSONObject.NULL)
                        .put("device_owner", dpm.isDeviceOwnerApp(packageName))
                        .put("settings", settingsSnapshot)
                        .put("weekly_schedules", schedulesSnapshot)
                        .put("reported_at", java.time.Instant.now().toString()),
                    version,
                )
                preferences.edit().putLong("supabase_remote_state_version", version).apply()

                val processedUnlocks = preferences.getStringSet("supabase_processed_unlock_requests", emptySet()).orEmpty().toMutableSet()
                val approvedUnlocks = repository.approvedUnlockRequests(deviceId)
                for (index in 0 until approvedUnlocks.length()) {
                    val unlock = approvedUnlocks.optJSONObject(index) ?: continue
                    val requestId = unlock.optString("id")
                    if (requestId.isBlank() || requestId in processedUnlocks) continue
                    applyManagedCommand(
                        context = this,
                        app = app,
                        preferences = preferences,
                        dpm = dpm,
                        admin = admin,
                        payload = JSONObject()
                            .put("action", "maintenance")
                            .put("value", "15")
                            .put("issuedAt", System.currentTimeMillis()),
                        onUnlinkApproved = {
                            preferences.edit().remove(SUPABASE_REMOTE_ROLE).apply()
                        },
                    )
                    processedUnlocks.add(requestId)
                    check(preferences.edit().putStringSet("supabase_processed_unlock_requests", processedUnlocks).commit()) {
                        "Could not mark the approved unlock request as processed."
                    }
                }

                val commands = repository.pendingCommands(deviceId)
                for (index in 0 until commands.length()) {
                    val command = commands.optJSONObject(index) ?: continue
                    val commandId = command.optString("id")
                    val payload = JSONObject(command.optJSONObject("payload")?.toString() ?: "{}")
                        .put("action", command.optString("command_type"))
                    val result = runCatching {
                        applyManagedCommand(
                            context = this,
                            app = app,
                            preferences = preferences,
                            dpm = dpm,
                            admin = admin,
                            payload = payload,
                            onUnlinkApproved = {
                                preferences.edit().remove(SUPABASE_REMOTE_ROLE).apply()
                            },
                        )
                    }
                    if (result.isSuccess && command.optString("command_type") == "app_control") {
                        val packageName = payload.optString("package_name")
                        if (packageName.isNotBlank()) {
                            runCatching {
                                val appInfo = packageManager.getApplicationInfo(
                                    packageName,
                                    android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES,
                                )
                                val appName = runCatching {
                                    packageManager.getApplicationLabel(appInfo).toString()
                                }.getOrDefault(packageName)
                                repository.updateInstalledAppState(
                                    deviceId = deviceId,
                                    packageName = packageName,
                                    appName = appName,
                                    isHidden = dpm.isApplicationHidden(admin, packageName),
                                    isDisabled = dpm.isPackageSuspended(admin, packageName),
                                )
                            }.onFailure {
                                app.recordLog("WARN", "SUPABASE app inventory refresh failed (${it.javaClass.simpleName}).")
                            }
                        }
                    }
                    repository.acknowledgeCommand(commandId, if (result.isSuccess) "ACK" else "REJECTED")
                    result.exceptionOrNull()?.let {
                        app.recordLog("WARN", "SUPABASE remote command rejected (${it.javaClass.simpleName}).")
                    }
                }
                lastError = ""
            } catch (error: Exception) {
                val message = error.localizedMessage ?: error.javaClass.simpleName
                if (message != lastError) {
                    Log.w("ManulSupabaseRemote", "Remote sync failed", error)
                    app.recordLog("WARN", "SUPABASE remote sync failed (${error.javaClass.simpleName}).")
                    lastError = message
                }
            }
            delay(SYNC_INTERVAL_MS)
        }
    }

    companion object {
        const val ACTION_STOP = "com.manul.lock.action.STOP_SUPABASE_REMOTE"
        private const val CHANNEL_ID = "manul_supabase_remote_management"
        private const val NOTIFICATION_ID = 7632
        private const val SYNC_INTERVAL_MS = 15_000L
        private const val APPS_SYNC_INTERVAL_MS = 5 * 60_000L
    }
}
