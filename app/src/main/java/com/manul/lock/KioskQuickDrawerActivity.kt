package com.manul.lock

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat

class KioskQuickDrawerActivity : ComponentActivity() {
    private lateinit var preferences: SharedPreferences
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        runOnUiThread {
            if (!ManulHomeLauncher.isSingleMode(preferences) ||
                preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).isNullOrBlank()
            ) finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferences = (application as ManulApplication).securePreferences
        if (!ManulHomeLauncher.isSingleMode(preferences) ||
            preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).isNullOrBlank()
        ) {
            finish()
            return
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        sendDrawerVisibility(true)
        val hebrew = preferences.getBoolean("hebrew", true)
        val strings = StageNineStrings(hebrew)
        setContent {
            var radioPanel by remember { mutableStateOf<String?>(null) }
            var flashlightOn by remember { mutableStateOf(false) }
            val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) flashlightOn = setFlashlight(this, true, strings)
            }
            DisposableEffect(flashlightOn) {
                onDispose { if (flashlightOn) setFlashlight(this@KioskQuickDrawerActivity, false, strings) }
            }
            BackHandler { if (radioPanel != null) radioPanel = null else finish() }
            manulHomeTheme(darkMode = true, hebrew = hebrew) {
                CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    KioskFloatingMenu(
                        preferences = preferences,
                        hebrew = hebrew,
                        flashlightOn = flashlightOn,
                        onToggleFlashlight = {
                            if (!flashlightOn && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                                permission.launch(Manifest.permission.CAMERA)
                            } else {
                                flashlightOn = setFlashlight(this, !flashlightOn, strings)
                            }
                        },
                        onWifi = { radioPanel = "wifi" },
                        onBluetooth = { radioPanel = "bluetooth" },
                        onOpenKioskSettings = { restricted -> openSettings(restricted) },
                        onOpenMainSettings = { openMainSettings() },
                        showTopSettingsGear = false,
                        expandRequest = 1,
                        showFloatingPill = false,
                    )
                    when (radioPanel) {
                        "wifi" -> ManulWifiPopupDialog(preferences, hebrew) { radioPanel = null }
                        "bluetooth" -> ManulBluetoothPopupDialog(hebrew) { radioPanel = null }
                    }
                    LauncherPairingPrompt(hebrew)
                }
            }
        }
    }

    private fun openSettings(restricted: Boolean) {
        startActivity(
            Intent(this, MainActivity::class.java).putExtra(
                MainActivity.EXTRA_SETTINGS_ACCESS_TOKEN,
                MainActivity.issueSettingsAccess(
                    if (restricted) {
                        MainActivity.SettingsAccess.KIOSK_RESTRICTED
                    } else {
                        MainActivity.SettingsAccess.KIOSK_ADMIN
                    },
                ),
            ),
        )
        finish()
    }

    private fun openMainSettings() {
        startActivity(
            Intent(this, MainActivity::class.java).putExtra(
                MainActivity.EXTRA_SETTINGS_ACCESS_TOKEN,
                MainActivity.issueSettingsAccess(MainActivity.SettingsAccess.MAIN_ADMIN),
            ),
        )
        finish()
    }

    private fun sendDrawerVisibility(visible: Boolean) {
        sendBroadcast(
            Intent(KioskEdgeOverlay.ACTION_DRAWER_VISIBILITY)
                .setPackage(packageName)
                .putExtra(KioskEdgeOverlay.EXTRA_DRAWER_VISIBLE, visible),
        )
    }

    override fun onDestroy() {
        if (::preferences.isInitialized) {
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
            sendDrawerVisibility(false)
        }
        super.onDestroy()
    }
}
