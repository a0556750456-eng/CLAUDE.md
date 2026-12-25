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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat

class KioskQuickDrawerActivity : ComponentActivity() {
    companion object {
        // Same keys as the top-level gate extras in QrGateUi.kt. The
        // values are one-time QR tokens / server-verified NFC grants,
        // never a static PIN, and grant nothing until verified and
        // consumed by the password gate like a typed password.
        const val EXTRA_QR_PIN = "com.manul.lock.extra.QR_PIN"
        const val EXTRA_NFC_PIN = "com.manul.lock.extra.NFC_PIN"
        const val EXTRA_FORCE_ANSWER = "com.manul.lock.extra.FORCE_ANSWER"
        const val EXTRA_RADIO_PANEL = "com.manul.lock.extra.RADIO_PANEL"

        // Same call-screening answer key/limit as the top-level
        // constants in ManulCallScreeningConstants.kt.
        const val ANSWER_TEXT = "com.manul.lock.extra.ANSWER_TEXT"
        const val TIMEOUT_MS = 4_000L
    }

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
        stripGatePinExtras(intent)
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
            var exitRequest by remember { mutableIntStateOf(0) }
            var radioPanel by remember {
                mutableStateOf(intent?.getStringExtra(EXTRA_RADIO_PANEL))
            }
            var flashlightOn by remember { mutableStateOf(false) }
            val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) flashlightOn = setFlashlight(this, true, strings)
            }
            // Keyed on Unit, not flashlightOn, so switching the flashlight
            // off does not re-run onDispose with the old "on" value and issue
            // a redundant torch-off that some devices reject with an error.
            val flashlightOnNow by rememberUpdatedState(flashlightOn)
            DisposableEffect(Unit) {
                onDispose { if (flashlightOnNow) setFlashlight(this@KioskQuickDrawerActivity, false, strings) }
            }
            BackHandler { if (radioPanel != null) radioPanel = null else finish() }
            var shadeExpanded by remember { mutableStateOf(false) }
            var shadeWasExpanded by remember { mutableStateOf(false) }
            // Closing the shade/panel must finish this translucent
            // activity; otherwise it stays as an invisible touch-blocking
            // window over the locked app with no visible exit.
            LaunchedEffect(shadeExpanded, radioPanel) {
                if (shadeWasExpanded && !shadeExpanded && radioPanel == null) finish()
            }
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
                        exitRequest = exitRequest,
                        showFloatingPill = false,
                        onExpandedChanged = { expanded ->
                            shadeExpanded = expanded
                            if (expanded) shadeWasExpanded = true
                        },
                    )
                    when (radioPanel) {
                        "wifi" -> ManulWifiPopupDialog(preferences, hebrew, onClose = { radioPanel = null }, onSafeExit = { radioPanel = null; exitRequest++ })
                        "bluetooth" -> ManulBluetoothPopupDialog(
                            hebrew,
                            onClose = { radioPanel = null },
                            onSafeExit = { radioPanel = null; exitRequest++ },
                        )
                    }
                    ManulPairingPrompt(hebrew)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        stripGatePinExtras(intent)
    }

    /**
     * Gate credentials must be presented inside the password gate
     * (scan/tap), where they are verified and consumed. A QR/NFC pin
     * arriving as an intent extra is not trusted here — it is removed
     * so it cannot linger in the retained intent or bypass the gate.
     */
    private fun stripGatePinExtras(intent: Intent?) {
        intent?.removeExtra(EXTRA_QR_PIN)
        intent?.removeExtra(EXTRA_NFC_PIN)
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
