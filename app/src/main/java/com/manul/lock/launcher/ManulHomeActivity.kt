package com.manul.lock.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.manul.lock.BootLaunch
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.manul.lock.ManulApplication
import com.manul.lock.ManulHomeLauncher
import com.manul.lock.MainActivity
import com.manul.lock.ManulHomeScreen
import com.manul.lock.manulHomeTheme

class ManulHomeActivity : ComponentActivity() {
    companion object {
        const val ACTION_STOP_LOCK_TASK = "com.manul.lock.action.STOP_HOME_LOCK_TASK"

        // Same keys as the top-level gate extras in QrGateUi.kt. This
        // activity is exported (launcher), so a QR/NFC pin arriving as
        // an intent extra is never trusted or granted here; gate
        // credentials are presented inside the password gate, where
        // they are verified and consumed like a typed password.
        const val EXTRA_QR_PIN = "com.manul.lock.extra.QR_PIN"
        const val EXTRA_NFC_PIN = "com.manul.lock.extra.NFC_PIN"
        const val EXTRA_FORCE_ANSWER = "com.manul.lock.extra.FORCE_ANSWER"

        // Same call-screening answer key/limit as the top-level
        // constants in ManulCallScreeningConstants.kt.
        const val ANSWER_TEXT = "com.manul.lock.extra.ANSWER_TEXT"
        const val TIMEOUT_MS = 4_000L
    }

    private val stopLockTaskReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_STOP_LOCK_TASK) {
                val preferences = (application as ManulApplication).securePreferences
                // Lock Task belongs to single-app mode only. Switching to
                // the console/minimal launcher releases it and stays in
                // Manul Home; only a full exit finishes to the stock Home.
                if (ManulHomeLauncher.isSingleMode(preferences)) return
                try {
                    stopLockTask()
                } catch (error: IllegalStateException) {
                    android.util.Log.i("ManulHome", "Lock task was already stopped", error)
                } catch (error: SecurityException) {
                    android.util.Log.e("ManulHome", "Could not stop lock task", error)
                }
                if (!ManulHomeLauncher.isActive(preferences)) {
                    // Exit finished: go straight to the normal Home
                    // app, no mode-off question screen. Only when the
                    // device has no other Home app does the fallback
                    // screen appear.
                    if (!forwardToNormalHome()) recreate()
                }
            }
        }
    }
    private var stopReceiverRegistered = false
    private var activeMode: String? = null
    private var activeLaunchConfig: String? = null
    private var homeRolePrompted = false

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        stripGatePinExtras(intent)
        setIntent(intent)
        refreshModeIfChanged()
    }

    private fun stripGatePinExtras(intent: Intent?) {
        intent?.removeExtra(EXTRA_QR_PIN)
        intent?.removeExtra(EXTRA_NFC_PIN)
    }

    override fun onResume() {
        super.onResume()
        // The mode can change while Settings (or a scheduled/remote change)
        // is in front of this activity, and returning with Back delivers no
        // new intent. Without this recheck the previous launcher stayed on
        // screen: after enabling single-app mode and then the kiosk/console
        // (or the reverse) the old screen -- usually the single kiosk app --
        // kept coming back and switching appeared impossible.
        if (!refreshModeIfChanged()) ensureDefaultHome()
    }

    /**
     * A mode can reach this screen without Manul being the default Home
     * app: scheduled/remote activation starts this activity directly,
     * and a missed role dialog left the mode on with Home still going to
     * the stock launcher. Prompt once from here (foreground Activity, as
     * RoleManager requires); a launched pending request that returns
     * unapproved rolls the mode back instead of leaving it half-on.
     */
    private fun ensureDefaultHome() {
        if (isFinishing || isDestroyed) return
        val preferences = (application as ManulApplication).securePreferences
        if (!ManulHomeLauncher.isActive(preferences)) return
        if (ManulHomeLauncher.isDefaultHome(this)) {
            if (ManulHomeLauncher.hasPendingHome(preferences)) {
                runCatching { ManulHomeLauncher.resolvePendingHome(this, preferences) }
            }
            return
        }
        if (ManulHomeLauncher.hasLaunchedPendingHome(preferences)) {
            val rolledBack = runCatching {
                ManulHomeLauncher.resolvePendingHome(this, preferences)
            }.getOrDefault(false)
            if (rolledBack && !ManulHomeLauncher.isActive(preferences)) {
                if (!forwardToNormalHome()) recreate()
            }
            return
        }
        if (homeRolePrompted) return
        homeRolePrompted = true
        runCatching { ManulHomeLauncher.requestHomeRole(this) }
            .onFailure {
                android.util.Log.e("ManulHome", "Could not request Home role", it)
            }
    }

    /** True when this instance is being recreated/finished. */
    private fun refreshModeIfChanged(): Boolean {
        val preferences = (application as ManulApplication).securePreferences
        val mode = ManulHomeLauncher.currentMode(preferences)
        if (activeMode == null) {
            // Mode-off screen is showing; a mode turned on meanwhile
            // (Settings / schedule / remote) replaces it.
            if (mode != null) {
                recreate()
                return true
            }
            return false
        }
        if (mode == null) {
            // The mode was turned off while this activity was behind
            // Settings: return to the normal Home automatically.
            if (!forwardToNormalHome()) recreate()
            return true
        }
        if (mode != activeMode || launchConfig(mode, preferences) != activeLaunchConfig) {
            recreate()
            return true
        }
        return false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BootLaunch.cancelFallback(this)
        stripGatePinExtras(intent)
        val app = application as ManulApplication
        val preferences = app.securePreferences
        ManulHomeLauncher.reconcile(this, preferences)
        val mode = ManulHomeLauncher.currentMode(preferences) ?: run {
            // No launcher mode is on (kiosk/console was exited, or
            // Home was pressed afterwards while Manul is still the
            // default Home app): go straight to the normal Home app
            // automatically, without asking. The explicit off screen
            // is only a fallback for a device with no other Home app.
            if (!forwardToNormalHome()) {
                showModeOffScreen(preferences.getBoolean("hebrew", true))
            }
            return
        }
        activeMode = mode
        activeLaunchConfig = launchConfig(mode, preferences)
        if (mode == "single" &&
            !preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).isNullOrBlank() &&
            !android.provider.Settings.canDrawOverlays(this)
        ) {
            android.widget.Toast.makeText(
                this,
                if (preferences.getBoolean("hebrew", true)) {
                    "לתפריט צף מעל אפליקציית הקיוסק יש לאשר למנעול הצגה מעל אפליקציות במרכז ההרשאות."
                } else {
                    "Allow Manul to display over other apps in the permissions center for the floating menu over the kiosk app."
                },
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
        requestedOrientation = when (mode) {
            ManulHomeLauncher.MODE_CONSOLE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            ManulHomeLauncher.MODE_MULTI -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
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
                        // Floating-menu settings, already password-verified
                        // there. A one-time in-memory token carries the
                        // destination and rights, so the exported
                        // MainActivity cannot be spoofed into an admin or
                        // restricted-kiosk session by another app.
                        onOpenKioskSettings = { restricted ->
                            startActivity(
                                Intent(this, MainActivity::class.java)
                                    .putExtra(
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
                        },
                        onOpenMainSettings = {
                            startActivity(
                                Intent(this, MainActivity::class.java)
                                    .putExtra(
                                        MainActivity.EXTRA_SETTINGS_ACCESS_TOKEN,
                                        MainActivity.issueSettingsAccess(
                                            MainActivity.SettingsAccess.MAIN_ADMIN,
                                        ),
                                    ),
                            )
                        },
                    )
                }
            }
        }
    }

    /**
     * Opens the normal Home app directly and finishes. False only
     * when there is no other Home app to open (or it refused), so the
     * caller can show the fallback screen instead of looping.
     */
    private fun forwardToNormalHome(): Boolean {
        if (ManulHomeLauncher.normalHomeComponent(this) == null &&
            ManulHomeLauncher.isDefaultHome(this)
        ) {
            return false
        }
        return try {
            startActivity(ManulHomeLauncher.stockHomeIntent(this))
            finish()
            true
        } catch (_: android.content.ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun showModeOffScreen(hebrew: Boolean) {
        setContent {
            manulHomeTheme(darkMode = true, hebrew = hebrew) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            if (hebrew) "מנעול מוגדרת כמסך הבית, אבל שום מצב לאונצ'ר לא פעיל."
                            else "Manul is the Home app, but no launcher mode is on.",
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            if (hebrew) {
                                "כדי שהקונסולה תיפתח בלחיצה על בית, הפעילו אותה בהגדרות > לאונצ'ר ומצבי קיוסק. " +
                                    "אפשר גם לבחור אפליקציית בית אחרת."
                            } else {
                                "Turn the console on in Settings > Launcher & kiosk modes so Home opens it, " +
                                    "or choose a different Home app."
                            },
                        )
                        Button(
                            onClick = {
                                startActivity(Intent(this@ManulHomeActivity, MainActivity::class.java))
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (hebrew) "פתיחת הגדרות מנעול" else "Open Manul settings")
                        }
                        OutlinedButton(
                            onClick = {
                                startActivity(
                                    Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (hebrew) "בחירת אפליקציית בית אחרת" else "Choose a different Home app")
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (stopReceiverRegistered) unregisterReceiver(stopLockTaskReceiver)
        super.onDestroy()
    }

    // Only single-app mode depends on the kiosk target/website. Including
    // them for every mode recreated the console/minimal launcher whenever
    // the single-app selection changed in Settings, even though those
    // launchers do not use it.
    private fun launchConfig(mode: String, preferences: android.content.SharedPreferences): String =
        if (mode == ManulHomeLauncher.MODE_SINGLE) {
            "$mode:${preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, "").orEmpty()}:" +
                preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, "").orEmpty()
        } else {
            mode
        }
}
