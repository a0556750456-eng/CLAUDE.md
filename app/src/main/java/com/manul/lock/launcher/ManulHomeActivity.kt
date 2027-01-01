package com.manul.lock.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.manul.lock.BootLaunch
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.manul.lock.ManulApplication
import com.manul.lock.ManulHomeLauncher
import com.manul.lock.MainActivity
import com.manul.lock.ManulHomeScreen
import com.manul.lock.PocoHomePressSignal
import com.manul.lock.manulHomeTheme

class ManulHomeActivity : ComponentActivity() {
    companion object {
        const val ACTION_STOP_LOCK_TASK = "com.manul.lock.action.STOP_HOME_LOCK_TASK"
        // Fast-boot shell only: show a Manul screen immediately, then load
        // encrypted preferences/reconcile on the next frame. This extra
        // grants nothing; the real mode is always re-read from preferences.
        const val EXTRA_BOOT_FAST = "com.manul.lock.extra.BOOT_FAST"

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
                // Lock Task now covers every Manul mode with ownership.
                // Only a full exit releases it and finishes to stock Home.
                if (ManulHomeLauncher.isActive(preferences)) return
                try {
                    stopLockTask()
                } catch (error: IllegalStateException) {
                    android.util.Log.i("ManulHome", "Lock task was already stopped", error)
                } catch (error: SecurityException) {
                    android.util.Log.e("ManulHome", "Could not stop lock task", error)
                }
                if (!ManulHomeLauncher.isActive(preferences)) {
                    // Exit finished: regular/separate Home underneath
                    // returns first; original only when all layers off.
                    if (ManulHomeLauncher.applyRegularHomeIfDesired(
                            this@ManulHomeActivity, preferences,
                        )
                    ) {
                        finish()
                        return
                    }
                    // Owner restores normal Home silently;
                    // without ownership, if Manul is still default the
                    // exact Home selection screen opens instead of leaving
                    // Manul as default behind the stock launcher.
                    if (ManulHomeLauncher.goHomeAfterExit(this@ManulHomeActivity, preferences)) {
                        finish()
                    } else {
                        recreate()
                    }
                }
            }
        }
    }
    private var stopReceiverRegistered = false
    private var activeMode: String? = null
    private var activeLaunchConfig: String? = null
    private var homeRolePrompted = false
    private var homeRoleRefused by mutableStateOf(false)
    private var homeGateRequired by mutableStateOf(false)
    private var realContentLoaded = false

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        stripGatePinExtras(intent)
        setIntent(intent)
        // HOME pressed while Manul is already Home: the stock launcher
        // closes drawer/folder/search/edit and returns to the default
        // page. Signal the full launcher to do the same.
        if (intent.action == Intent.ACTION_MAIN &&
            intent.hasCategory(Intent.CATEGORY_HOME)
        ) {
            PocoHomePressSignal.count++
        }
        applyImmersiveIfActive()
        refreshModeIfChanged()
    }

    private fun stripGatePinExtras(intent: Intent?) {
        intent?.removeExtra(EXTRA_QR_PIN)
        intent?.removeExtra(EXTRA_NFC_PIN)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Returning from an approved app, the system shade or a role dialog
        // can restore the bars; re-hide them whenever this launcher regains
        // focus while a mode is active.
        if (hasFocus) applyImmersiveIfActive()
    }

    /**
     * Full immersive launcher: status bar and navigation buttons hidden.
     * A swipe from the edge shows them only transiently (Android behavior),
     * and the floating menu/password gate remain the intentional exit.
     * This is window-local and does not change the regular/launcher
     * status-bar guard settings.
     */
    private fun applyImmersiveIfActive() {
        val cachedActive = activeMode != null ||
            ManulHomeLauncher.bootCachedMode(this) != null
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (cachedActive) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveIfActive()
        // The mode can change while Settings (or a scheduled/remote change)
        // is in front of this activity, and returning with Back delivers no
        // new intent. Without this recheck the previous launcher stayed on
        // screen: after enabling single-app mode and then the kiosk/console
        // (or the reverse) the old screen -- usually the single kiosk app --
        // kept coming back and switching appeared impossible.
        if (!refreshModeIfChanged()) {
            ensureDefaultHome()
            val preferences = (application as ManulApplication).securePreferences
            if (ManulHomeLauncher.isActive(preferences) &&
                ManulHomeLauncher.isOwner(this) &&
                ManulHomeLauncher.isDefaultHome(this)
            ) {
                ManulHomeLauncher.reconcile(this, preferences)
                if (!ManulHomeLauncher.startLockTaskVerified(this)) {
                    homeGateRequired = true
                    recreate()
                }
            }
        }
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
        if (isFinishing || isDestroyed || !realContentLoaded) return
        val preferences = (application as ManulApplication).securePreferences
        if (!ManulHomeLauncher.isActive(preferences)) {
            homeGateRequired = false
            return
        }
        if (ManulHomeLauncher.isOwner(this)) {
            // Re-enforce on every return to the launcher: persistent
            // preferred Home + app-control/uninstall lock, in case
            // anything changed it outside Manul.
            runCatching { ManulHomeLauncher.applyOwnerHomeState(this, active = true) }
        }
        if (ManulHomeLauncher.isDefaultHome(this)) {
            homeGateRequired = false
            homeRoleRefused = false
            homeRolePrompted = false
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
                if (ManulHomeLauncher.goHomeAfterExit(this, preferences)) finish() else recreate()
            } else {
                // Scheduled/remote/boot without verified Home: gate
                // screen only, never kiosk content presented as locked.
                homeRoleRefused = true
                homeGateRequired = true
            }
            return
        }
        if (homeRolePrompted) {
            homeRoleRefused = true
            homeGateRequired = true
            return
        }
        homeRolePrompted = true
        runCatching { ManulHomeLauncher.requestHomeRole(this) }
            .onSuccess { granted -> if (granted) homeRoleRefused = false }
            .onFailure {
                homeRoleRefused = true
                homeGateRequired = true
                android.util.Log.e("ManulHome", "Could not request Home role", it)
            }
    }

    /** True when this instance is being recreated/finished. */
    private fun refreshModeIfChanged(): Boolean {
        if (!realContentLoaded) return false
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
            // Turned off behind Settings/schedule/remote: the layer
            // underneath returns (regular/separate Home, else original).
            if (ManulHomeLauncher.goHomeAfterExit(this, preferences)) finish() else recreate()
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
        applyImmersiveIfActive()
        if (intent?.getBooleanExtra(EXTRA_BOOT_FAST, false) == true) {
            // First frame first: a plain Manul shell from the
            // device-protected boot cache, before encrypted preferences,
            // reconcile, schedule/database work or app scanning. The real
            // launcher loads on the next frame and corrects the mode if a
            // schedule window changed while the device was off.
            val hebrew = ManulHomeLauncher.bootCachedHebrew(this)
            setContent {
                manulHomeTheme(darkMode = true, hebrew = hebrew) {
                    Box(Modifier.fillMaxSize().padding(24.dp)) {
                        Text(
                            if (hebrew) "מנעול" else "Manul",
                            style = MaterialTheme.typography.headlineLarge,
                        )
                    }
                }
            }
            window.decorView.post {
                if (!isFinishing && !isDestroyed) loadRealContent()
            }
            return
        }
        loadRealContent()
    }

    private fun loadRealContent() {
        if (realContentLoaded) return
        realContentLoaded = true
        val app = application as ManulApplication
        val preferences = app.securePreferences
        ManulHomeLauncher.reconcile(this, preferences)
        val mode = ManulHomeLauncher.currentMode(preferences) ?: run {
            // No internal mode: regular/separate Home underneath
            // returns; original only when every layer is off.
            if (ManulHomeLauncher.applyRegularHomeIfDesired(this, preferences)) {
                finish()
                return
            }
            // Owner restore already ran in reconcile. If Manul
            // is still default without ownership, open the exact Home
            // selection screen and keep the explanation behind it; only
            // when normal Home really is default do we forward silently.
            activeMode = null
            applyImmersiveIfActive()
            if (ManulHomeLauncher.isDefaultHome(this)) {
                runCatching { ManulHomeLauncher.openNormalHomeSelection(this) }
                showModeOffScreen(preferences.getBoolean("hebrew", true))
            } else if (!forwardToNormalHome()) {
                showModeOffScreen(preferences.getBoolean("hebrew", true))
            }
            return
        }
        activeMode = mode
        // Internal mode is the one foreground: close any separate
        // regular Home task left over it (scheduled/boot entry too).
        ManulHomeLauncher.finishSeparateHomeTask(this)
        activeLaunchConfig = launchConfig(mode, preferences)
        applyImmersiveIfActive()
        if (mode == "single" &&
            ManulHomeLauncher.effectiveSingleKioskTarget(preferences).isNotBlank() &&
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
        ContextCompat.registerReceiver(
            this, stopLockTaskReceiver, stopFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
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
                    Box(Modifier.fillMaxSize()) {
                    if (homeGateRequired) {
                        androidx.activity.compose.BackHandler { }
                        Column(
                            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                                .padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                if (hebrew) "מנעול עדיין לא מסך הבית" else "Manul is not the Home app yet",
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                if (hebrew) {
                                    "בלי אישור מסך בית, Android עלולה להוציא אתכם למסך הבית הרגיל, " +
                                        "ולכן תוכן הקיוסק לא מוצג כנעול. אשרו את מנעול כמסך בית, " +
                                        "או פתחו הגדרות עם סיסמת מנהל כדי לכבות את המצב."
                                } else {
                                    "Without Home approval Android may leave to the stock launcher, " +
                                        "so kiosk content is not shown as locked. Approve Manul as Home, " +
                                        "or open Settings with the master password to turn the mode off."
                                },
                            )
                            Button(
                                onClick = {
                                    homeRolePrompted = true
                                    runCatching { ManulHomeLauncher.requestHomeRole(this@ManulHomeActivity) }
                                        .onFailure { homeRoleRefused = true }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (hebrew) "אישור מנעול כמסך בית" else "Approve Manul as Home app")
                            }
                            OutlinedButton(
                                onClick = {
                                    startActivity(
                                        Intent(this@ManulHomeActivity, MainActivity::class.java),
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (hebrew) "פתיחת הגדרות מנעול" else "Open Manul settings")
                            }
                        }
                    } else ManulHomeScreen(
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
                                Intent(this@ManulHomeActivity, MainActivity::class.java)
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
                                Intent(this@ManulHomeActivity, MainActivity::class.java)
                                    .putExtra(
                                        MainActivity.EXTRA_SETTINGS_ACCESS_TOKEN,
                                        MainActivity.issueSettingsAccess(
                                            MainActivity.SettingsAccess.MAIN_ADMIN,
                                        ),
                                    ),
                            )
                        },
                    )
                    if (homeRoleRefused) {
                        Column(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                if (hebrew) {
                                    "מנעול עדיין לא מסך הבית, ולכן בית/חזרה עלולים לצאת למסך הבית הרגיל. " +
                                        "אשרו את מנעול כמסך בית כדי שהמצב יעבוד באמת."
                                } else {
                                    "Manul is not the Home app yet, so Home/Back may leave to the stock launcher. " +
                                        "Approve Manul as Home so this mode really works."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Button(
                                onClick = {
                                    homeRolePrompted = true
                                    runCatching { ManulHomeLauncher.requestHomeRole(this@ManulHomeActivity) }
                                        .onFailure { homeRoleRefused = true }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (hebrew) "אישור מנעול כמסך בית" else "Approve Manul as Home app")
                            }
                        }
                    }
                    }
                }
            }
        }
        ensureDefaultHome()
        if (ManulHomeLauncher.isOwner(this) && ManulHomeLauncher.isDefaultHome(this)) {
            // Owner Lock Task for console/multi/single alike; allowlist
            // and LOCK_TASK_FEATURE_NONE were reconciled above.
            ManulHomeLauncher.startLockTaskVerified(this)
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
            "$mode:${ManulHomeLauncher.effectiveSingleKioskTarget(preferences)}:" +
                preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, "").orEmpty()
        } else {
            mode
        }
}
