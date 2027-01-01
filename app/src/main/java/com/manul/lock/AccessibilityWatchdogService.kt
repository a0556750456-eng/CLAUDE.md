package com.manul.lock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AccessibilityWatchdogService : Service() {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
        Log.e(TAG, "Watchdog evaluation failed", error)
        (application as ManulApplication).recordLog("ERROR", "בדיקת שירות הנגישות נכשלה: ${error.message}")
        updateNotification("בדיקת שירות הנגישות נכשלה; בדקו את היומן")
    })
    private lateinit var preferences: SharedPreferences
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = scheduleCheck()
    }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // Battery: unrelated preference writes do not wake the watchdog.
        if (key == null || key == ENABLED || key == TARGETS ||
            key.startsWith("guard_") || key in watchdogPreferenceKeys
        ) {
            scheduleCheck()
        }
    }
    @Volatile private var checkScheduled = false
    @Volatile private var lastNotificationText: String? = null
    private var registered = false

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Manul accessibility watchdog", NotificationManager.IMPORTANCE_LOW),
        )
        try {
            startForeground(NOTIFICATION_ID, notification("ניטור שירותי הנגישות פעיל"))
        } catch (error: SecurityException) {
            Log.e(TAG, "Cannot start foreground watchdog", error)
            (application as ManulApplication).securePreferences.edit().putBoolean(ENABLED, false).apply()
            stopSelf()
            return
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Cannot start foreground watchdog", error)
            (application as ManulApplication).securePreferences.edit().putBoolean(ENABLED, false).apply()
            stopSelf()
            return
        }
        preferences = (application as ManulApplication).securePreferences
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, observer,
        )
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED), false, observer,
        )
        preferences.registerOnSharedPreferenceChangeListener(listener)
        registered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!registered || !preferences.getBoolean(ENABLED, false)) {
            stopSelf()
            return START_NOT_STICKY
        }
        mutableRunning.value = true
        scheduleCheck()
        return START_STICKY
    }

    private fun scheduleCheck() {
        if (!registered || checkScheduled) return
        checkScheduled = true
        scope.launch {
            // Battery: coalesce bursts of settings/preference changes
            // into one evaluation instead of one wake-up per change.
            delay(750L)
            checkScheduled = false
            lock.withLock {
                if (!preferences.getBoolean(ENABLED, false)) return@withLock
                val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                if (!dpm.isDeviceOwnerApp(packageName)) {
                    updateNotification("נדרש בעל מכשיר; ההשעיה אינה פעילה")
                    return@withLock
                }
                val required = watchdogRequirements(preferences.all, Build.VERSION.SDK_INT)
                val accessibilityEnabled = Settings.Secure.getInt(
                    contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0,
                ) == 1
                val available = WatchdogRequirements(
                    settings = accessibilityEnabled && isAccessibilityServiceEnabled(this@AccessibilityWatchdogService, SettingsAndShadeAccessibilityService::class.java),
                    media = accessibilityEnabled && isAccessibilityServiceEnabled(this@AccessibilityWatchdogService, MediaAndKeywordAccessibilityService::class.java),
                    whatsapp = accessibilityEnabled && isAccessibilityServiceEnabled(this@AccessibilityWatchdogService, WhatsAppGuardAccessibilityService::class.java),
                )
                if (!watchdogNeedsSuspension(required, available)) {
                    PolicyEnforcementManager.setSourcePackages(
                        this@AccessibilityWatchdogService,
                        RestrictionSource.ACCESSIBILITY_WATCHDOG,
                        emptySet(),
                    )
                    updateNotification("שירותי הנגישות הנדרשים זמינים")
                    return@withLock
                }
                val admin = manulAdminComponent(this@AccessibilityWatchdogService)
                val targets = preferences.getStringSet(TARGETS, emptySet()).orEmpty().toSet()
                val safeTargets = targets.filterNot { isEssentialPackage(this@AccessibilityWatchdogService, it) }.toSet()
                PolicyEnforcementManager.setSourcePackages(
                    this@AccessibilityWatchdogService,
                    RestrictionSource.ACCESSIBILITY_WATCHDOG,
                    safeTargets,
                )
                var suspended = 0
                var failed = 0
                for (target in safeTargets) {
                    if (!preferences.getBoolean(ENABLED, false)) return@withLock
                    if (target !in preferences.getStringSet(TARGETS, emptySet()).orEmpty()) continue
                    try {
                        if (dpm.isPackageSuspended(admin, target)) {
                            suspended++
                        } else {
                            failed++
                            Log.e(TAG, "Android refused to suspend $target")
                        }
                    } catch (error: PackageManager.NameNotFoundException) {
                        Log.w(TAG, "Package no longer exists: $target", error)
                    } catch (error: SecurityException) {
                        failed++
                        Log.e(TAG, "Cannot suspend $target", error)
                    }
                }
                if (!preferences.getBoolean(ENABLED, false)) return@withLock
                val status = when {
                    failed > 0 -> "נגישות חסרה; השעיית $failed אפליקציות נכשלה"
                    targets.isEmpty() -> "נגישות חסרה; לא נבחרו אפליקציות להשעיה"
                    suspended > 0 -> "נגישות חסרה; הושעו $suspended אפליקציות"
                    else -> "נגישות חסרה; בדקו את האפליקציות שנבחרו"
                }
                if (failed > 0) {
                    (application as ManulApplication).recordLog("ERROR", status)
                }
                updateNotification(status)
            }
        }
    }

    private fun notification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_manul)
            .setContentTitle("מנעול — ניטור נגישות")
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        if (text == lastNotificationText) return
        lastNotificationText = text
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
        } catch (error: SecurityException) {
            Log.e(TAG, "Cannot update watchdog notification", error)
        }
    }

    override fun onDestroy() {
        mutableRunning.value = false
        if (registered) {
            // Clear the flag first: a listener/observer callback
            // racing destroy must not schedule work on a dead service.
            registered = false
            checkScheduled = false
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
            contentResolver.unregisterContentObserver(observer)
        }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private val mutableRunning = MutableStateFlow(false)
        val running = mutableRunning.asStateFlow()
        const val ENABLED = "watchdog_enabled"
        const val TARGETS = "watchdog_targets"
        private const val TAG = "ManulWatchdog"
        private const val CHANNEL_ID = "manul_watchdog"
        private const val NOTIFICATION_ID = 603
        private val watchdogPreferenceKeys = setOf(
            "nfc", "mobile_data", "disable_archive", "force_stop_clear", "open_app",
        )
    }
}
