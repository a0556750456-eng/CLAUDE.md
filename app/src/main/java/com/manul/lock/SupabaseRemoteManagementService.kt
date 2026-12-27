package com.manul.lock

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.Context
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject


internal fun collectInstalledAppsSnapshot(
    context: android.content.Context,
    dpm: DevicePolicyManager,
    admin: android.content.ComponentName,
): JSONArray {
    val packageManager = context.packageManager
    val flags = android.content.pm.PackageManager.GET_META_DATA or
        android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS or
        android.content.pm.PackageManager.MATCH_ALL or
        android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES
    val hiddenRecords = manulHiddenAppRecords(context)
    val hiddenPackages = hiddenRecords.mapTo(mutableSetOf()) { it.packageName }
    return JSONArray().also { rows ->
        val seen = mutableSetOf<String>()
        packageManager.getInstalledApplications(flags)
            .asSequence()
            .filter { it.packageName != context.packageName }
            .sortedBy { it.packageName }
            .forEach { info ->
                val label = runCatching { packageManager.getApplicationLabel(info).toString() }
                    .getOrDefault(info.packageName)
                seen += info.packageName
                val hidden = info.packageName in hiddenPackages ||
                    runCatching { dpm.isApplicationHidden(admin, info.packageName) }.getOrDefault(false)
                val suspended = runCatching { dpm.isPackageSuspended(admin, info.packageName) }.getOrDefault(false)
                rows.put(
                    JSONObject()
                        .put("package_name", info.packageName)
                        .put("app_name", label)
                        .put("is_hidden", hidden)
                        .put("is_disabled", suspended),
                )
            }
        // Synthetic ledger rows reach the manager even when the
        // managed device's PackageManager no longer returns the app.
        hiddenRecords.filter { it.packageName !in seen }.forEach { record ->
            rows.put(
                JSONObject()
                    .put("package_name", record.packageName)
                    .put("app_name", record.label)
                    .put("is_hidden", true)
                    .put("is_disabled", false),
            )
        }
    }
}

/** Keeps the managed device registered and processes signed-in Supabase commands while in background. */
class SupabaseRemoteManagementService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The first start command belongs to creation, whose initial sync in
     * onCreate already covers it; every later start (app open, role switch,
     * push) must trigger a fresh sync even if the service was already
     * running idle — otherwise reopening the app never reconnects. */
    @Volatile private var initialStartConsumed = false

    override fun onCreate() {
        super.onCreate()
        val preferences = (application as ManulApplication).securePreferences
        val hebrew = preferences.getBoolean("hebrew", true)
        RemoteManagementNotifications.createChannels(this, hebrew)
        startForeground(
            NOTIFICATION_ID,
            NotificationCompat.Builder(this, RemoteManagementNotifications.SERVICE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_manul)
                .setContentTitle(if (hebrew) "ניהול מרחוק פעיל" else "Remote management active")
                .setContentText(if (hebrew) "המכשיר מסונכרן עם מנעול." else "Device is syncing with Manul.")
                .setOngoing(true)
                .build(),
        )
        // Event-driven only: one sync on start, then a short idle window
        // for a burst of pushes. After two quiet minutes the foreground
        // service stops instead of staying resident; FCM or opening the
        // app starts it again. No polling and no wake lock.
        serviceScope.launch {
            if (!syncOnce()) return@launch
            while (true) {
                val trigger = withTimeoutOrNull(REMOTE_IDLE_STOP_MS) {
                    RemotePushWakeup.triggers.receive()
                } ?: break
                if (!syncOnce()) return@launch
            }
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!initialStartConsumed) {
            initialStartConsumed = true
        } else {
            RemotePushWakeup.requestSync()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    /** One full sync pass. Returns false when the service should stop. */
    private suspend fun syncOnce(): Boolean {
        val app = application as ManulApplication
        val preferences = app.securePreferences
        val repository = SupabaseRemoteRepository(preferences)
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = manulAdminComponent(this)
        var lastError = ""
        run {
            runCatching { restoreExpiredSupabaseMaintenance(this, preferences) }
                .onFailure { Log.e("SupabaseRemoteManagementService", "Could not restore expired Supabase maintenance state", it) }
            val role = preferences.getString(SUPABASE_REMOTE_ROLE, "").orEmpty()
            if (role !in setOf("managed", "admin") || !repository.isSignedIn) {
                stopSelf()
                return false
            }
            try {
                // Read the current FCM token on each explicit/event-driven sync.
                // Firebase returns its cached token in the normal case; this also
                // repairs upgrades where onNewToken was delivered before sign-in
                // or before the background service was active. This is not polling:
                // syncOnce only runs on service start, push, or an explicit UI action.
                val pushToken = runCatching {
                    com.google.android.gms.tasks.Tasks.await(
                        com.google.firebase.messaging.FirebaseMessaging.getInstance().token,
                        10,
                        java.util.concurrent.TimeUnit.SECONDS,
                    )
                }.onFailure {
                    Log.w("ManulRemotePush", "Could not retrieve current FCM token; using cached token", it)
                }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: preferences.getString(RemotePushWakeup.PREF_FCM_TOKEN, "").orEmpty()
                if (pushToken.isNotBlank() &&
                    pushToken != preferences.getString(RemotePushWakeup.PREF_FCM_TOKEN, "").orEmpty()
                ) {
                    preferences.edit()
                        .putString(RemotePushWakeup.PREF_FCM_TOKEN, pushToken)
                        .remove(RemotePushWakeup.PREF_FCM_TOKEN_REGISTERED)
                        .apply()
                }
                // The registered marker includes account/role/device: the same
                // install token must re-register after signing in as another
                // user or switching role, or pushes keep going to the old
                // account's registration and this device never wakes.
                val pushRegistration = listOf(
                    pushToken,
                    repository.userId,
                    role,
                    if (role == "managed") {
                        preferences.getString(SUPABASE_REMOTE_DEVICE_ID, "").orEmpty()
                    } else {
                        ""
                    },
                ).joinToString("|")
                if (pushToken.isNotBlank() &&
                    pushRegistration != preferences.getString(RemotePushWakeup.PREF_FCM_TOKEN_REGISTERED, "")
                ) {
                    runCatching {
                        repository.registerPushToken(
                            pushToken,
                            preferences.getString(SUPABASE_REMOTE_DEVICE_ID, "").orEmpty()
                                .takeIf { role == "managed" },
                        )
                    }.onSuccess {
                        preferences.edit()
                            .putString(RemotePushWakeup.PREF_FCM_TOKEN_REGISTERED, pushRegistration)
                            .apply()
                    }.onFailure {
                        // Migration 014 / FCM not configured yet: sync still
                        // works on start/app-open; retry on next wake-up.
                        Log.w("ManulSupabaseRemote", "Push token registration failed", it)
                    }
                }
                if (role == "admin") {
                    val approvedDevices = repository.approvedDevices()
                    for (index in 0 until approvedDevices.length()) {
                        val device = approvedDevices.optJSONObject(index) ?: continue
                        val managedDeviceId = device.optString("device_id")
                        if (managedDeviceId.isBlank()) continue
                        val displayName = device.optJSONObject("devices")?.optString("display_name")
                            ?.takeIf { it.isNotBlank() } ?: managedDeviceId
                        // One device's chat failure must not skip the rest.
                        runCatching {
                            notifyIncomingMessages(
                                deviceId = managedDeviceId,
                                messages = repository.messages(managedDeviceId),
                                allowedSenderRoles = setOf("MANAGED"),
                                title = displayName,
                                preferences = preferences,
                                hebrew = preferences.getBoolean("hebrew", true),
                            )
                        }.onFailure {
                            Log.w("ManulSupabaseRemote", "Chat sync failed for a device", it)
                        }
                    }
                } else {
                val deviceId = preferences.getString(SUPABASE_REMOTE_DEVICE_ID, "").orEmpty()
                check(deviceId.isNotBlank()) { "Managed device ID is missing." }
                // Chat is best-effort here: its failure must never block
                // registration, the settings mirror, or queued commands.
                runCatching {
                    notifyIncomingMessages(
                        deviceId = deviceId,
                        messages = repository.messages(deviceId),
                        allowedSenderRoles = setOf("ADMIN"),
                        title = if (preferences.getBoolean("hebrew", true)) "הודעה מהמנהל" else "Administrator message",
                        preferences = preferences,
                        hebrew = preferences.getBoolean("hebrew", true),
                    )
                }.onFailure {
                    Log.w("ManulSupabaseRemote", "Chat sync failed", it)
                }
                val deviceName = validSavedRegistrationName(
                    preferences.getString(PREF_REMOTE_CUSTOM_DEVICE_NAME, null),
                    phoneOwnNames(this),
                )
                check(deviceName.isNotBlank()) {
                    "Custom device registration name is required; phone name is not accepted."
                }
                check(preferences.getBoolean(PREF_ROOT_ADMIN_ACCESS_CHOSEN, false)) {
                    "Root Admin access yes/no choice is required before registration."
                }
                repository.registerDevice(
                    deviceId,
                    deviceName,
                    BuildConfig.VERSION_NAME,
                    preferences.getBoolean(PREF_ROOT_ADMIN_ACCESS_ALLOWED, false),
                )
                repository.updateDeviceHeartbeat(deviceId, BuildConfig.VERSION_NAME)
                // Pairing requests are consent prompts, not remote commands.
                // A push wakes this service; explicitly fetch pending requests
                // and show a local notification so the device owner can decide.
                runCatching {
                    notifyPendingPairingRequests(
                        repository = repository,
                        deviceId = deviceId,
                        preferences = preferences,
                        app = app,
                    )
                }.onFailure {
                    Log.w("ManulSupabaseRemote", "Pairing request notification sync failed", it)
                    app.recordLog("WARN", "SUPABASE pairing request notification failed (${it.javaClass.simpleName}).")
                }
                // App inventory is secondary to the settings/command channel.
                // A slow or malformed inventory must never abort the state snapshot
                // or strand remote setting commands before they are processed.
                val lastAppsSync = preferences.getLong("supabase_remote_apps_sync_at", 0L)
                if (System.currentTimeMillis() - lastAppsSync >= APPS_SYNC_INTERVAL_MS) {
                    try {
                        val appRows = collectInstalledAppsSnapshot(this, dpm, admin)
                        repository.replaceInstalledApps(deviceId, appRows)
                        check(preferences.edit().putLong("supabase_remote_apps_sync_at", System.currentTimeMillis()).commit()) {
                            "Could not save the application inventory sync time."
                        }
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w("ManulSupabaseRemote", "App inventory sync failed; settings sync will continue", error)
                        app.recordLog(
                            "WARN",
                            "SUPABASE app inventory sync failed (${error.javaClass.simpleName}): ${error.message.orEmpty().take(140)}",
                        )
                    }
                }

                val batteryManager = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                val battery = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                // Factory-reset block and its Accessibility guard are
                // one switch: report the same unified value in both
                // places so the manager never sees them disagree.
                val factoryResetDesired =
                    FactoryResetBlockSync.desired(this, preferences)
                val guardRules = JSONObject()
                stageFiveGuardRules.forEach { rule ->
                    guardRules.put(
                        rule.preferenceKey,
                        if (rule.id == "reset_options") {
                            factoryResetDesired
                        } else {
                            preferences.getBoolean(rule.preferenceKey, rule.defaultEnabled)
                        },
                    )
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
                protections.put(
                    FactoryResetBlockSync.PROTECTION_KEY, factoryResetDesired,
                )
                val userManager = getSystemService(Context.USER_SERVICE) as android.os.UserManager
                protections.put("wifi_lock", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_CONFIG_WIFI))
                protections.put("safe_boot", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_SAFE_BOOT))
                protections.put("usb_file_transfer", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_USB_FILE_TRANSFER))
                protections.put("physical_media", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA))
                protections.put("unknown_sources", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES))
                protections.put("uninstall_apps", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_UNINSTALL_APPS))
                protections.put("mobile_networks", userManager.hasUserRestriction(android.os.UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS))
                val settingsSnapshot = JSONObject()
                    // Full settings mirror: every catalog setting as stored
                    // on this device, so the administrator sees the whole
                    // app exactly as it is here (no screen sharing).
                    .put("mirror", RemoteSettingsMirror.snapshot(preferences))
                    .put("guard_rules", guardRules)
                    .put("protections", protections)
                    .put("appearance", JSONObject()
                        // Defaults must match MainActivity, or a fresh
                        // device is mirrored to the admin as Light/LTR-controls.
                        .put("dark_mode", preferences.getBoolean("dark_mode", true))
                        .put("hebrew", preferences.getBoolean("hebrew", true))
                        .put("checkbox_mode", preferences.getBoolean("checkbox_mode", false))
                        .put("controls_on_right", preferences.getBoolean("controls_on_right", true)))
                    .put("remote", JSONObject()
                        .put("wifi_blocked", preferences.getBoolean("remote_block_wifi", false))
                        .put("bluetooth_blocked", preferences.getBoolean("remote_block_bluetooth", false))
                        .put("home_mode_active", ManulHomeLauncher.isActive(preferences)))
                    .put("guard_keywords", JSONArray().apply {
                        preferences.getStringSet("guard_keywords", emptySet()).orEmpty().sorted().forEach(::put)
                    })
                    .put("parental_controls", JSONObject()
                        .put("whatsapp_filter", preferences.getBoolean(ParentalControlPreferences.WHATSAPP_FILTER, false))
                        .put("settings_service_enabled", isManulAccessibilityServiceEnabled(this, SettingsAndShadeAccessibilityService::class.java))
                        .put("whatsapp_service_enabled", isManulAccessibilityServiceEnabled(this, WhatsAppGuardAccessibilityService::class.java))
                        .put("media_service_enabled", isManulAccessibilityServiceEnabled(this, MediaAndKeywordAccessibilityService::class.java))
                        .put("media_packages", JSONArray().apply {
                            preferences.getStringSet(ParentalControlPreferences.MEDIA_PACKAGES, emptySet())
                                .orEmpty().sorted().forEach(::put)
                        })
                        .put("settings_rules", JSONObject().apply {
                            ParentalControlPreferences.settingsActions.forEach { action ->
                                put(action, JSONArray().apply {
                                    preferences.getStringSet(ParentalControlPreferences.SETTINGS_PREFIX + action, emptySet())
                                        .orEmpty().sorted().forEach(::put)
                                })
                            }
                        }))
                    .put("launcher", JSONObject()
                        // Resolved mode and the actual single-app target.
                        // The old shared "stage9_selected_app" key mixed
                        // every launcher's selection into one value.
                        .put("mode", ManulHomeLauncher.currentMode(preferences) ?: "off")
                        .put(
                            "selected_app",
                            preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, "")
                                .orEmpty(),
                        )
                        .put("website_url", preferences.getString("stage9_website_url", "").orEmpty())
                        .put("multi_apps", JSONArray().apply {
                            preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty().sorted().forEach(::put)
                        })
                        .put("pinned_apps", JSONArray().apply {
                            preferences.getStringSet("stage9_pinned_apps", emptySet()).orEmpty().sorted().forEach(::put)
                        })
                        .put("auto_relaunch", preferences.getBoolean("stage9_auto_relaunch_kiosk", false))
                        .put("status_bar_disabled", preferences.getBoolean("stage9_status_bar_disabled", false))
                        .put("button_symbols", preferences.getBoolean("stage9_button_symbols", false))
                        .put("israel_calendar", preferences.getBoolean("stage9_israel_calendar", true)))
                    .put("application", JSONObject()
                        .put("update_channel", preferences.getString("update_channel", "STABLE").orEmpty())
                        .put("updates_disabled", preferences.getBoolean("updates_disabled", false))
                        .put("version_name", BuildConfig.VERSION_NAME))
                val previousSettingsJson = preferences.getString("supabase_remote_last_notified_settings", "").orEmpty()
                var settingsNotificationDelivered = true
                if (previousSettingsJson.isNotBlank()) {
                    val changed = RemoteManagementNotifications.changedSections(
                        JSONObject(previousSettingsJson), settingsSnapshot, preferences.getBoolean("hebrew", true),
                    )
                    if (changed.isNotEmpty()) {
                        val summary = if (preferences.getBoolean("hebrew", true)) {
                            "[DEVICE_SETTING_CHANGE] שינוי בוצע במכשיר: " + changed.joinToString(", ")
                        } else {
                            "[DEVICE_SETTING_CHANGE] A change was made on the device: " + changed.joinToString(", ")
                        }
                        try {
                            repository.sendMessage(deviceId, "MANAGED", summary)
                        } catch (error: kotlinx.coroutines.CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            settingsNotificationDelivered = false
                            app.recordLog(
                                "WARN",
                                "SUPABASE settings-change notification failed (${error.javaClass.simpleName}): ${error.message.orEmpty().take(120)}",
                            )
                        }
                    }
                }
                // A chat/notification outage must not prevent the device-state
                // snapshot from reaching Supabase. Keep the checkpoint pending
                // so the notification can be retried on the next sync.
                if (settingsNotificationDelivered) {
                    if (!preferences.edit()
                            .putString("supabase_remote_last_notified_settings", settingsSnapshot.toString())
                            .commit()
                    ) {
                        app.recordLog("WARN", "SUPABASE settings notification checkpoint could not be saved.")
                    }
                }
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
                val deviceOwner = dpm.isDeviceOwnerApp(packageName)
                val profileOwner = dpm.isProfileOwnerApp(packageName)
                val capabilitiesSnapshot = JSONObject()
                    .put("device_owner", deviceOwner)
                    .put("profile_owner", profileOwner)
                    .put("settings_accessibility", isManulAccessibilityServiceEnabled(this, SettingsAndShadeAccessibilityService::class.java))
                    .put("whatsapp_accessibility", isManulAccessibilityServiceEnabled(this, WhatsAppGuardAccessibilityService::class.java))
                    .put("media_accessibility", isManulAccessibilityServiceEnabled(this, MediaAndKeywordAccessibilityService::class.java))
                    .put("write_settings", android.provider.Settings.System.canWrite(this))
                    .put("overlay_permission", android.provider.Settings.canDrawOverlays(this))
                    .put("call_screening_role", Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        getSystemService(android.app.role.RoleManager::class.java)
                            .isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING))
                    .put("wifi_allowlist_supported", Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                    .put("bluetooth_sharing_supported", Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                    .put("nfc_radio_policy_supported", Build.VERSION.SDK_INT >= 35)
                    // Prerequisites used by the administrator's remote
                    // settings controls. Only booleans are reported; no
                    // password or other secret material leaves the device.
                    .put("vpn_consent", android.net.VpnService.prepare(this) == null)
                    .put(
                        "watchdog_targets_configured",
                        preferences.getStringSet(AccessibilityWatchdogService.TARGETS, emptySet())
                            .orEmpty().isNotEmpty(),
                    )
                    .put(
                        "app_lock_password_available",
                        com.manul.lock.security.PasswordManager(EncryptedPasswordStore(preferences))
                            .let { it.hasAppLockPassword || it.hasMasterPassword },
                    )
                    .put(
                        "master_password_set",
                        com.manul.lock.security.PasswordManager(EncryptedPasswordStore(preferences))
                            .hasMasterPassword,
                    )
                val stateFingerprint = JSONObject()
                    .put("device_model", Build.MODEL)
                    .put("android_api", Build.VERSION.SDK_INT)
                    .put("app_version", BuildConfig.VERSION_NAME)
                    .put("device_owner", deviceOwner)
                    .put("profile_owner", profileOwner)
                    .put("capabilities", capabilitiesSnapshot)
                    .put("settings", settingsSnapshot)
                    .put("weekly_schedules", schedulesSnapshot)
                    .toString()
                val previousFingerprint = preferences.getString("supabase_remote_state_fingerprint", "").orEmpty()
                val localVersion = preferences.getLong("supabase_remote_state_version", 0L)
                val serverVersion = try {
                    repository.state(deviceId).optJSONObject(0)?.optLong("state_version", 0L) ?: 0L
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    app.recordLog(
                        "WARN",
                        "SUPABASE state-version lookup failed (${error.javaClass.simpleName}); using the local checkpoint.",
                    )
                    // A missing/temporarily unavailable state row must not stop
                    // the first snapshot from being written. For a fresh install
                    // use a time-based seed so it cannot overwrite an older
                    // server version with zero/one.
                    if (localVersion > 0L) localVersion else System.currentTimeMillis()
                }
                val previousVersion = localVersion.coerceAtLeast(serverVersion)
                val version = if (previousFingerprint == stateFingerprint && previousVersion > 0L) {
                    previousVersion
                } else {
                    previousVersion + 1L
                }
                repository.saveState(
                    deviceId,
                    JSONObject()
                        .put("schema_version", 1)
                        .put("device_id", deviceId)
                        .put("state_version", version)
                        .put("device_model", Build.MODEL)
                        .put("android_api", Build.VERSION.SDK_INT)
                        .put("app_version", BuildConfig.VERSION_NAME)
                        .put("battery_percent", battery.takeIf { it in 0..100 } ?: JSONObject.NULL)
                        .put("device_owner", deviceOwner)
                        .put("profile_owner", profileOwner)
                        .put("capabilities", capabilitiesSnapshot)
                        .put("settings", settingsSnapshot)
                        .put("weekly_schedules", schedulesSnapshot)
                        .put("reported_at", java.time.Instant.now().toString())
                        .put("apps_reported_at", preferences.getLong("supabase_remote_apps_sync_at", 0L).takeIf { it > 0L }?.let { java.time.Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL),
                    version,
                )
                check(preferences.edit()
                    .putLong("supabase_remote_state_version", version)
                    .putString("supabase_remote_state_fingerprint", stateFingerprint)
                    .commit()) {
                    "Could not save the acknowledged remote state version."
                }

                var appliedAnyChange = false
                val processedUnlocks = preferences.getStringSet("supabase_processed_unlock_requests", emptySet()).orEmpty().toMutableSet()
                val approvedUnlocks = try {
                    repository.approvedUnlockRequests(deviceId)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    app.recordLog(
                        "WARN",
                        "SUPABASE approved-unlock lookup failed (${error.javaClass.simpleName}); settings commands will continue.",
                    )
                    JSONArray()
                }
                for (index in 0 until approvedUnlocks.length()) {
                    val unlock = approvedUnlocks.optJSONObject(index) ?: continue
                    val requestId = unlock.optString("id")
                    if (requestId.isBlank() || requestId in processedUnlocks) continue
                    // One failing unlock (e.g. not Device Owner) must not
                    // block every queued command behind it on every sync.
                    try {
                        applyManagedCommand(
                            context = this,
                            app = app,
                            preferences = preferences,
                            dpm = dpm,
                            admin = admin,
                            payload = JSONObject()
                                .put("action", "maintenance")
                                .put(
                                    "value",
                                    unlock.optInt("duration_minutes", 15)
                                        .coerceIn(1, MAX_UNLOCK_MINUTES).toString(),
                                )
                                .put("issuedAt", System.currentTimeMillis()),
                            onUnlinkApproved = {
                                preferences.edit().remove(SUPABASE_REMOTE_ROLE).apply()
                            },
                        )
                        appliedAnyChange = true
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        app.recordLog("WARN", "SUPABASE approved unlock could not be applied (${error.javaClass.simpleName}).")
                    }
                    // Mark processed even on failure: retrying a request that
                    // cannot apply would re-block the queue until it expires.
                    processedUnlocks.add(requestId)
                    check(preferences.edit().putStringSet("supabase_processed_unlock_requests", processedUnlocks).commit()) {
                        "Could not mark the approved unlock request as processed."
                    }
                }

                val commands = repository.pendingCommands(deviceId)
                for (index in 0 until commands.length()) {
                    val command = commands.optJSONObject(index) ?: continue
                    val commandId = command.optString("id")
                    if (commandId.isBlank()) continue
                    // A claim failure for one command must not strand the rest
                    // of the 48-hour queue behind it.
                    val claimed = try {
                        repository.claimRemoteCommand(commandId)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        app.recordLog("WARN", "SUPABASE remote command claim failed (${error.javaClass.simpleName}).")
                        false
                    }
                    if (!claimed) continue
                    val payload = JSONObject(command.optJSONObject("payload")?.toString() ?: "{}")
                        .put("action", command.optString("command_type"))
                    val result = try {
                        Result.success(
                            if (command.optString("command_type") == "remote_control_request") {
                            // Screen sharing, video, and touch control are retired.
                            // Reject any stale queued request without opening a session.
                            error("Remote screen sharing and touch control are disabled. Use the settings panel.")
                        } else if (command.optString("command_type") == "inventory_refresh") {
                            val issuedAt = payload.optLong("issuedAt", 0L)
                            require(issuedAt in (System.currentTimeMillis() - 48 * 60 * 60_000L)..(System.currentTimeMillis() + 5 * 60_000L)) {
                                "Expired or invalid inventory refresh request."
                            }
                            val appRows = collectInstalledAppsSnapshot(this, dpm, admin)
                            repository.replaceInstalledApps(deviceId, appRows)
                            check(preferences.edit().putLong("supabase_remote_apps_sync_at", System.currentTimeMillis()).commit()) {
                                "Could not save the refreshed application inventory time."
                            }
                            app.recordLog("INFO", "SUPABASE app inventory refreshed (${appRows.length()} apps).")
                        } else {
                            val expectedVersion = command.optLong("expected_state_version", -1L)
                            if (expectedVersion >= 0L) {
                                val currentVersion = preferences.getLong("supabase_remote_state_version", 0L)
                                require(expectedVersion == currentVersion) {
                                    "The device settings changed after this draft was opened. Refresh the device and save the changes again."
                                }
                            }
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
                        )
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Result.failure(error)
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
                    if (result.isSuccess) appliedAnyChange = true
                    // An ACK failure leaves the command PROCESSING (reclaimable
                    // after the server timeout, and commands carry absolute
                    // values), but must not stop the remaining queue.
                    try {
                        repository.acknowledgeCommand(commandId, if (result.isSuccess) "ACK" else "REJECTED")
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        app.recordLog("WARN", "SUPABASE remote command acknowledgement failed (${error.javaClass.simpleName}).")
                    }
                    result.exceptionOrNull()?.let {
                        app.recordLog("WARN", "SUPABASE remote command rejected (${it.javaClass.simpleName}).")
                    }
                }
                if (appliedAnyChange) {
                    // The state snapshot above was saved BEFORE these commands
                    // were applied, so without another pass the administrator's
                    // mirror flips back to the pre-change values right after
                    // ACK and stays stale until some unrelated wake-up. One
                    // extra conflated pass republishes the real state (and
                    // bumps state_version once); it finds no pending commands,
                    // so it cannot loop.
                    RemotePushWakeup.requestSync()
                }
                lastError = ""
                }
            } catch (error: Exception) {
                val message = error.localizedMessage ?: error.javaClass.simpleName
                if (message != lastError) {
                    Log.w("ManulSupabaseRemote", "Remote sync failed", error)
                    app.recordLog(
                        "WARN",
                        "SUPABASE remote sync failed (${error.javaClass.simpleName}): ${message.take(140)}",
                    )
                    lastError = message
                }
            }
        }
        return true
    }


    private suspend fun notifyPendingPairingRequests(
        repository: SupabaseRemoteRepository,
        deviceId: String,
        preferences: android.content.SharedPreferences,
        app: ManulApplication,
    ) {
        val hebrew = preferences.getBoolean("hebrew", true)
        val pending = repository.pairingRequests(deviceId)
        val pendingIds = mutableSetOf<String>()
        val alreadyNotified = preferences.getStringSet(
            RemoteManagementNotifications.PREF_NOTIFIED_PAIRING_REQUESTS,
            emptySet(),
        ).orEmpty().toMutableSet()

        for (index in 0 until pending.length()) {
            val request = pending.optJSONObject(index) ?: continue
            val requestId = request.optString("id").takeIf { it.isNotBlank() } ?: continue
            pendingIds += requestId
            if (requestId in alreadyNotified) continue

            val adminName = request.optString("admin_name")
                .ifBlank { if (hebrew) "מנהל" else "Administrator" }
            val shown = RemoteManagementNotifications.showPairingRequest(
                context = this,
                deviceId = deviceId,
                requestId = requestId,
                adminName = adminName,
                hebrew = hebrew,
            )
            if (shown) {
                alreadyNotified += requestId
                app.recordLog("INFO", "SUPABASE pairing approval notification shown.")
            }
        }

        // Keep only still-pending IDs. A later request can then notify
        // independently, while approved/rejected requests leave no stale state.
        alreadyNotified.retainAll(pendingIds)
        check(preferences.edit()
            .putStringSet(RemoteManagementNotifications.PREF_NOTIFIED_PAIRING_REQUESTS, alreadyNotified)
            .commit()) {
            "Could not save notified pairing request IDs."
        }
    }

    private fun notifyIncomingMessages(
        deviceId: String,
        messages: JSONArray,
        allowedSenderRoles: Set<String>,
        title: String,
        preferences: android.content.SharedPreferences,
        hebrew: Boolean,
    ) {
        if (messages.length() == 0) return
        val markerKey = "supabase_remote_last_notified_message_$deviceId"
        val previousId = preferences.getString(markerKey, "").orEmpty()
        val latestId = messages.optJSONObject(messages.length() - 1)?.optString("id").orEmpty()
        if (previousId.isBlank()) {
            if (latestId.isNotBlank()) preferences.edit().putString(markerKey, latestId).apply()
            return
        }
        // If the marker message itself was pruned (48-hour deletion while
        // this device was offline), everything still inside the 48-hour
        // window arrived after it and must notify; previously such a
        // reconnect silently swallowed every new message. Older pinned
        // survivors are excluded by the same cutoff, so they do not
        // re-notify.
        val markerIndex = (0 until messages.length()).firstOrNull { index ->
            messages.optJSONObject(index)?.optString("id") == previousId
        } ?: -1
        val recentCutoff = java.time.Instant.now().minusSeconds(48 * 60 * 60L)
        var newestId = previousId
        for (index in 0 until messages.length()) {
            val item = messages.optJSONObject(index) ?: continue
            val id = item.optString("id")
            if (id.isBlank() || (markerIndex >= 0 && index <= markerIndex)) continue
            newestId = id
            if (markerIndex < 0) {
                val createdAt = runCatching {
                    java.time.OffsetDateTime.parse(item.optString("created_at")).toInstant()
                }.getOrNull() ?: runCatching {
                    java.time.Instant.parse(item.optString("created_at"))
                }.getOrNull()
                if (createdAt == null || !createdAt.isAfter(recentCutoff)) continue
            }
            val role = item.optString("sender_role")
            if (role !in allowedSenderRoles) continue
            val body = item.optString("message")
            if (body.startsWith("[DEVICE_SETTING_CHANGE]")) {
                val clean = body.removePrefix("[DEVICE_SETTING_CHANGE]").trim()
                RemoteManagementNotifications.showSettingsChange(
                    this, preferences, "settings-$deviceId-$id", title, clean, hebrew,
                )
            } else {
                RemoteManagementNotifications.showChat(
                    this, preferences, "chat-$deviceId-$id", title, body, hebrew,
                )
            }
        }
        if (markerIndex < 0 && latestId.isNotBlank()) newestId = latestId
        if (newestId.isNotBlank()) preferences.edit().putString(markerKey, newestId).apply()
    }

    companion object {
        const val ACTION_STOP = "com.manul.lock.action.STOP_SUPABASE_REMOTE"
        const val ACTION_SYNC = "com.manul.lock.action.SYNC_SUPABASE_REMOTE"
        private const val NOTIFICATION_ID = 7632
        private const val REMOTE_IDLE_STOP_MS = 2 * 60_000L
        private const val APPS_SYNC_INTERVAL_MS = 5 * 60_000L
    }
}
