package com.manul.lock.launcher

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import com.manul.lock.StageNineScreen
import com.manul.lock.manulAdminComponent
import com.manul.lock.manulHomeTheme

class ManulHomeActivity : ComponentActivity() {
    companion object {
        const val ACTION_STOP_LOCK_TASK = "com.manul.lock.action.STOP_HOME_LOCK_TASK"
    }

    private val stopLockTaskReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_STOP_LOCK_TASK) {
                try {
                    stopLockTask()
                } catch (_: IllegalStateException) {}
            }
        }
    }
    private var stopReceiverRegistered = false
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
            startActivity(ManulHomeLauncher.stockHomeIntent())
            finish()
            return
        }
        val mode = currentMode(preferences)
        activeMode = mode
        activeLaunchConfig = launchConfig(mode, preferences)
        val stopFilter = IntentFilter(ACTION_STOP_LOCK_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stopLockTaskReceiver, stopFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(stopLockTaskReceiver, stopFilter)
        }
        stopReceiverRegistered = true
        val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = manulAdminComponent(this)
        if (preferences.getBoolean("stage9_strict_kiosk", false) && dpm.isDeviceOwnerApp(packageName)) {
            dpm.setLockTaskPackages(
                admin,
                arrayOf(packageName) +
                    preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null)
                        .orEmpty().takeIf(String::isNotBlank).orEmpty() +
                    preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty(),
            )
        }
        if (mode == "single" || mode == "multi_home" ||
            (preferences.getBoolean("stage9_strict_kiosk", false) && dpm.isDeviceOwnerApp(packageName))
        ) {
            startLockTask()
        }
        val hebrew = preferences.getBoolean("hebrew", true)
        setContent {
            manulHomeTheme(
                darkMode = preferences.getBoolean("dark_mode", true),
                hebrew = hebrew,
            ) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    StageNineScreen(
                        preferences = preferences,
                        hebrew = hebrew,
                        checkboxMode = preferences.getBoolean("checkbox_mode", false),
                        controlsOnRight = preferences.getBoolean("controls_on_right", true),
                        devicePolicyManager = dpm,
                        adminComponent = admin,
                        initialPage = mode,
                        homeLauncher = true,
                        onOpenSettings = {
                            startActivity(
                                Intent(this, MainActivity::class.java)
                                    .putExtra(MainActivity.EXTRA_OPEN_STAGE_NINE, true),
                            )
                        },
                    )
                }

                override fun onDestroy() {
                    if (stopReceiverRegistered) unregisterReceiver(stopLockTaskReceiver)
                    super.onDestroy()
                }

                private fun currentMode(preferences: android.content.SharedPreferences): String = when {
                    preferences.getBoolean(ManulHomeLauncher.SINGLE_KIOSK_ACTIVE, false) -> "single"
                    preferences.getBoolean(ManulHomeLauncher.MULTI_KIOSK_ACTIVE, false) -> "multi_home"
                    else -> "console"
                }

                private fun launchConfig(mode: String, preferences: android.content.SharedPreferences): String =
                    "$mode:${preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, "").orEmpty()}:" +
                        preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, "").orEmpty()
            }
        }
    }
}
