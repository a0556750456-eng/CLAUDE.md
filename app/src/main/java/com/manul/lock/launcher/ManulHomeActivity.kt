package com.manul.lock.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.manul.lock.ManulApplication
import com.manul.lock.ManulHomeLauncher
import com.manul.lock.MainActivity
import com.manul.lock.ManulHomeScreen
import com.manul.lock.SettingsAndShadeAccessibilityService
import com.manul.lock.isAccessibilityServiceEnabled
import com.manul.lock.manulHomeTheme

class ManulHomeActivity : ComponentActivity() {
    companion object {
        const val ACTION_STOP_LOCK_TASK = "com.manul.lock.action.STOP_HOME_LOCK_TASK"
    }

    private val stopLockTaskReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_STOP_LOCK_TASK) {
                if (ManulHomeLauncher.isActive((application as ManulApplication).securePreferences)) return
                try {
                    stopLockTask()
                } catch (error: IllegalStateException) {
                    android.util.Log.i("ManulHome", "Lock task was already stopped", error)
                } catch (error: SecurityException) {
                    android.util.Log.e("ManulHome", "Could not stop lock task", error)
                }
                if (!MainActivity.settingsVisible) startActivity(ManulHomeLauncher.stockHomeIntent())
                finish()
            }
        }
    }
    private var stopReceiverRegistered = false
    private var initialResumeHandled = false
    private var activeMode: String? = null
    private var activeLaunchConfig: String? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val preferences = (application as ManulApplication).securePreferences
        val mode = currentMode(preferences)
        val launchConfig = launchConfig(mode, preferences)
        if (mode != activeMode || launchConfig != activeLaunchConfig) recreate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ManulApplication
        val preferences = app.securePreferences
        if (!ManulHomeLauncher.reconcile(this, preferences)) {
            if (!MainActivity.settingsVisible) startActivity(ManulHomeLauncher.stockHomeIntent())
            finish()
            return
        }
        val mode = currentMode(preferences)
        activeMode = mode
        activeLaunchConfig = launchConfig(mode, preferences)
        if (mode == "single" &&
            !preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).isNullOrBlank() &&
            !isAccessibilityServiceEnabled(this, SettingsAndShadeAccessibilityService::class.java)
        ) {
            android.widget.Toast.makeText(
                this,
                if (preferences.getBoolean("hebrew", true)) {
                    "למחוות קצה מעל אפליקציית הקיוסק יש להפעיל את שירות הנגישות של מנעול."
                } else {
                    "Enable Manul's Settings accessibility service for edge gestures over the kiosk app."
                },
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
        requestedOrientation = when (mode) {
            "console" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "multi_home" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "single" -> when (preferences.getString(ManulHomeLauncher.SINGLE_ORIENTATION, "auto")) {
                "portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                "landscape" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (mode == "console" &&
            preferences.getBoolean(GlobalLandscapePolicy.ENABLED, false) &&
            !GlobalLandscapePolicy.apply(this, preferences)
        ) {
            android.widget.Toast.makeText(
                this,
                if (preferences.getBoolean("hebrew", true)) {
                    "לא ניתן לאכוף סיבוב מערכת: יש לאפשר למנעול שינוי הגדרות מערכת."
                } else {
                    "System-wide rotation could not be applied. Allow Manul to modify system settings."
                },
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
        if (mode == "single" && preferences.getBoolean(ManulHomeLauncher.SINGLE_KEEP_SCREEN_ON, false)) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val stopFilter = IntentFilter(ACTION_STOP_LOCK_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stopLockTaskReceiver, stopFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(stopLockTaskReceiver, stopFilter)
        }
        stopReceiverRegistered = true
        val hebrew = preferences.getBoolean("hebrew", true)
        setContent {
            manulHomeTheme(
                darkMode = true,
                hebrew = hebrew,
            ) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    ManulHomeScreen(
                        preferences = preferences,
                        hebrew = hebrew,
                        mode = mode,
                        onOpenSettings = {
                            startActivity(
                                Intent(this, MainActivity::class.java)
                                    .putExtra(MainActivity.EXTRA_OPEN_STAGE_NINE, true),
                            )
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyProfileWindowSettings()
        if (activeMode == "single") startAuthorizedLockTaskIfAvailable()
        if (!initialResumeHandled) {
            initialResumeHandled = true
            return
        }
        val preferences = (application as ManulApplication).securePreferences
        if (activeMode != "single" ||
            !preferences.getBoolean("stage9_auto_relaunch_kiosk", true) ||
            MainActivity.settingsVisible
        ) return
        val target = preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).orEmpty()
        if (target.isBlank()) return
        window.decorView.postDelayed({
            if (isFinishing || MainActivity.settingsVisible) return@postDelayed
            val intent = packageManager.getLaunchIntentForPackage(target) ?: return@postDelayed
            try {
                startActivity(
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                )
            } catch (failure: RuntimeException) {
                android.util.Log.e("ManulHome", "Could not relaunch the single-app kiosk target.", failure)
            }
        }, 350L)
    }

    private fun startAuthorizedLockTaskIfAvailable() {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(packageName) || !dpm.isLockTaskPermitted(packageName)) return
        val preferences = (application as ManulApplication).securePreferences
        val target = preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).orEmpty()
        if (target.isNotBlank() && !dpm.isLockTaskPermitted(target)) {
            android.util.Log.w("ManulHome", "Single-app target is not in the Device Owner Lock Task allowlist.")
            return
        }
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        if (manager.lockTaskModeState != android.app.ActivityManager.LOCK_TASK_MODE_NONE) return
        try {
            startLockTask()
        } catch (failure: SecurityException) {
            android.util.Log.e("ManulHome", "Device Owner Lock Task could not be started.", failure)
        } catch (failure: IllegalStateException) {
            android.util.Log.e("ManulHome", "Device Owner Lock Task could not be started.", failure)
        }
    }

    private fun applyProfileWindowSettings() {
        val preferences = (application as ManulApplication).securePreferences
        val immersive = preferences.getBoolean("stage9_immersive_mode", false)
        val controller = androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (immersive) {
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        val keepScreenOn = activeMode == "single" &&
            preferences.getBoolean(ManulHomeLauncher.SINGLE_KEEP_SCREEN_ON, false)
        if (keepScreenOn) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onDestroy() {
        if (stopReceiverRegistered) unregisterReceiver(stopLockTaskReceiver)
        super.onDestroy()
    }

    private fun currentMode(preferences: android.content.SharedPreferences): String = when {
        preferences.getString(ManulHomeLauncher.SCHEDULED_HOME_MODE, null) == "SINGLE_KIOSK" -> "single"
        preferences.getString(ManulHomeLauncher.SCHEDULED_HOME_MODE, null) == "MULTI_KIOSK" -> "multi_home"
        preferences.getString(ManulHomeLauncher.SCHEDULED_HOME_MODE, null) == "CONSOLE" -> "console"
        preferences.getBoolean(ManulHomeLauncher.SINGLE_KIOSK_ACTIVE, false) -> "single"
        preferences.getBoolean(ManulHomeLauncher.MULTI_KIOSK_ACTIVE, false) -> "multi_home"
        else -> "console"
    }

    private fun launchConfig(mode: String, preferences: android.content.SharedPreferences): String =
        "$mode:${preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, "").orEmpty()}:" +
            preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, "").orEmpty()
}
