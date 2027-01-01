package com.manul.lock

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.UserManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoNotDisturb
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.HighlightOff
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.PortableWifiOff
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.manul.lock.security.PasswordCredential
import com.manul.lock.security.PasswordManager
import com.manul.lock.security.nfc.NfcSessionScope

/**
 * Floating Quick Settings shade shown over every Manul launcher (console,
 * single-app and multi-app), in the approved blue-violet glass style.
 *
 * This is Manul's own independent shade, not a mode switcher: there is no
 * mode switching here. Mode changes live in kiosk settings only. The shade
 * holds only the quick controls switched on in kiosk settings before
 * entering the mode (`stage9_qs_tile_*`, off by default; anything left
 * off never appears): every tile is a direct on/off toggle inside this
 * popup shade — tapping Wi-Fi, Bluetooth, cellular, hotspot, location,
 * Do Not Disturb or flashlight switches it immediately (Wi-Fi/Bluetooth
 * also keep a small secondary link to their radio panel for network /
 * device selection). Do Not
 * Disturb, flashlight, media, volume and brightness sliders, close-app,
 * and power/reboot (only when `stage9_qs_tile_power` is on; there is no
 * legacy power preference).
 *
 * Tiles that Android can only change from its own Settings (cellular,
 * location, Do Not Disturb without policy access, brightness without
 * write access, media without listener access) never open Android
 * Settings from the kiosk shade: they report "unavailable in kiosk"
 * instead, so an admin must grant access outside the kiosk first.
 *
 * Security rules: opening settings or exiting from this shade ALWAYS
 * requires a password. There is no direct path: tapping an option only
 * opens the password gate, and the action runs solely after a successful
 * verification. Quick controls themselves need no password, exactly like
 * the system Quick Settings.
 *
 * Rights differ by credential:
 * - Master (admin) password: safe-exit, and a choice of kiosk settings or
 *   the main settings outside the kiosk.
 * - Kiosk PIN: kiosk settings ONLY. It can never safe-exit or reach the
 *   main settings.
 *
 * When no master password is set, exit is free (never trap the user)
 * but settings are refused.
 */
private enum class KioskGatedAction { SETTINGS, EXIT }

/**
 * Quick controls that can be added to the floating shade from kiosk
 * settings ("Add icons to the floating menu"). Shared with the settings
 * dialog in StageNineScreens so both sides use the same keys and titles.
 * Opt-in: a control appears in the shade only when switched on there.
 */
internal data class KioskFloatingIcon(
    val key: String,
    val titleHe: String,
    val titleEn: String,
)

internal val kioskFloatingIcons = listOf(
    KioskFloatingIcon("wifi", "Wi-Fi", "Wi-Fi"),
    KioskFloatingIcon("bluetooth", "Bluetooth", "Bluetooth"),
    KioskFloatingIcon("cellular", "רשת סלולרית", "Cellular"),
    KioskFloatingIcon("hotspot", "נקודה חמה", "Hotspot"),
    KioskFloatingIcon("airplane", "מצב טיסה", "Airplane mode"),
    KioskFloatingIcon("rotation", "סיבוב מסך", "Auto-rotate"),
    KioskFloatingIcon("battery_saver", "חיסכון סוללה", "Battery saver"),
    KioskFloatingIcon("screenshot", "צילום מסך", "Screenshot"),
    KioskFloatingIcon("location", "מיקום", "Location"),
    KioskFloatingIcon("dnd", "נא לא להפריע", "Do Not Disturb"),
    KioskFloatingIcon("flashlight", "פנס", "Flashlight"),
    KioskFloatingIcon("brightness", "בהירות", "Brightness"),
    KioskFloatingIcon("volume", "עוצמת שמע", "Volume"),
    KioskFloatingIcon("media", "מדיה", "Media"),
    KioskFloatingIcon("notifications", "התראות", "Notifications"),
    KioskFloatingIcon("close_app", "סגירת אפליקציה", "Close app"),
    KioskFloatingIcon("power", "כיבוי / אתחול", "Power / reboot"),
)

/** Per-mode floating-button selection key suffix. */
internal fun kioskFloatingModeKey(mode: String?): String = when (mode) {
    ManulHomeLauncher.MODE_SINGLE, "SINGLE_KIOSK" -> "single"
    ManulHomeLauncher.MODE_MULTI, "MULTI_KIOSK" -> "multi"
    ManulHomeLauncher.MODE_CONSOLE, "CONSOLE" -> "console"
    else -> "console"
}

internal fun kioskFloatingIconKey(mode: String?, key: String): String =
    "stage9_qs_tile_${kioskFloatingModeKey(mode)}_$key"

/**
 * A saved per-mode choice wins; the legacy shared key is only a
 * first-time fallback when this mode has no choice yet. A button
 * switched off for the running mode therefore never appears in it,
 * while regular-mode settings still show every button for choosing.
 */
internal fun resolveKioskFloatingIconEnabled(
    modeChoice: Boolean?,
    legacyChoice: Boolean,
): Boolean = modeChoice ?: legacyChoice

internal fun isKioskFloatingIconEnabled(
    preferences: SharedPreferences,
    mode: String?,
    key: String,
): Boolean {
    val modeKey = kioskFloatingIconKey(mode, key)
    return resolveKioskFloatingIconEnabled(
        modeChoice = if (preferences.contains(modeKey)) {
            preferences.getBoolean(modeKey, false)
        } else {
            null
        },
        legacyChoice = preferences.getBoolean("stage9_qs_tile_$key", false),
    )
}

internal fun enabledKioskFloatingIcons(
    preferences: SharedPreferences,
    mode: String? = ManulHomeLauncher.currentMode(preferences),
): List<KioskFloatingIcon> =
    kioskFloatingIcons.filter { isKioskFloatingIconEnabled(preferences, mode, it.key) }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun KioskFloatingMenu(
    preferences: SharedPreferences,
    hebrew: Boolean,
    flashlightOn: Boolean,
    onToggleFlashlight: () -> Unit,
    onWifi: () -> Unit,
    onBluetooth: () -> Unit,
    onOpenKioskSettings: (restricted: Boolean) -> Unit,
    onOpenMainSettings: () -> Unit,
    modifier: Modifier = Modifier,
    showTopSettingsGear: Boolean = true,
    settingsRequest: Int = 0,
    // Independent admin path: a radio-panel error can request the
    // safe-exit password gate directly, without depending on the
    // shade/handle opening first.
    exitRequest: Int = 0,
    // External shade gestures/keys (edge drag, triple-tap, MODE, START)
    // route here instead of the removed legacy control shade.
    expandRequest: Int = 0,
    // Hosts that already have their own chrome (StageNine settings) can
    // hide the pill and open the shade only via expandRequest.
    showFloatingPill: Boolean = true,
    // True when hosted in the single-kiosk overlay window above the
    // locked app: no Activity-backed dialogs/back dispatcher there.
    overlayMode: Boolean = false,
    initiallyExpanded: Boolean = false,
    onExpandedChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val passwordManager = remember(preferences) {
        PasswordManager(EncryptedPasswordStore(preferences))
    }
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var pendingAction by remember { mutableStateOf<KioskGatedAction?>(null) }
    var masterSettingsChoice by remember { mutableStateOf(false) }
    var powerChoice by remember { mutableStateOf(false) }
    // Tile visibility follows kiosk settings live, without reopening.
    var prefsRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            prefsRevision++
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val tileEnabled = remember(prefsRevision) {
        val runningMode = ManulHomeLauncher.currentMode(preferences)
        // Pre-checked grants: a tile Android would refuse (missing
        // installer/write-settings/owner grant) never appears in the
        // shade as a dead button; kiosk settings warn about it instead.
        val grants = readKioskTileGrants(context)
        kioskFloatingIcons.associate {
            it.key to (isKioskFloatingIconEnabled(preferences, runningMode, it.key) &&
                !kioskTileHiddenInShade(kioskTileMissingGrant(it.key, grants)))
        }
    }
    // Settings/exit go through the password gate. Nothing runs on tap.
    // Safe exit is admin-only, so without a master password there is
    // nothing to verify against and the shade refuses outright.
fun exitKiosk() {
        try {
            ManulHomeLauncher.exitForeground(context, preferences)
        } catch (failure: SecurityException) {
            Toast.makeText(context, failure.localizedMessage ?: "Unable to exit kiosk.", Toast.LENGTH_LONG).show()
        } catch (failure: IllegalStateException) {
            Toast.makeText(context, failure.localizedMessage ?: "Unable to exit kiosk.", Toast.LENGTH_LONG).show()
        } catch (failure: ActivityNotFoundException) {
            Toast.makeText(context, failure.localizedMessage ?: "No Home app is available.", Toast.LENGTH_LONG).show()
        }
    }

    fun requestAction(action: KioskGatedAction) {
        // In the overlay window, collapsing here would remove the whole
        // panel before the password gate can appear. Keep the shade
        // composed behind the inline gate; closing the gate returns to
        // the shade, and closing the shade returns to the locked app.
        if (!overlayMode) expanded = false
        if (!passwordManager.hasKioskPin && !passwordManager.hasMasterPassword) {
            // No credential exists to verify against: never trap the
            // user. New activations require a password first (guard in
            // ManulHomeLauncher.setMode); already-active modes exit free.
            when (action) {
                KioskGatedAction.EXIT -> exitKiosk()
                // Without a master password there is free exit only:
                // settings must not open unauthenticated just because no
                // credential was ever set.
                KioskGatedAction.SETTINGS -> Toast.makeText(
                    context,
                    if (hebrew) {
                        "לא הוגדרה סיסמת מנהל. אפשר לצאת חופשי, אבל הגדרות דורשות סיסמת מנהל."
                    } else {
                        "No master password is set. Exit is free, but settings require a master password."
                    },
                    Toast.LENGTH_LONG,
                ).show()
            }
        } else if (action == KioskGatedAction.EXIT && !passwordManager.hasMasterPassword) {
            // Only a kiosk PIN exists and exit is master-only, so there
            // is no credential that could ever authorize exit. Free exit
            // instead of a permanent trap; activation now requires master.
            exitKiosk()
        } else {
            pendingAction = action
        }
    }

    // External top-row settings icon (console) uses this same gate.
    LaunchedEffect(settingsRequest) {
        if (settingsRequest > 0) requestAction(KioskGatedAction.SETTINGS)
    }

    LaunchedEffect(expandRequest) {
        if (expandRequest > 0) expanded = true
    }

    LaunchedEffect(exitRequest) {
        if (exitRequest > 0) requestAction(KioskGatedAction.EXIT)
    }


    // One success path for every credential kind: typed password, one-time
    // QR token, or verified NFC tag. Master chooses kiosk/main settings and
    // may exit; kiosk reaches only restricted kiosk settings, never exit.
    fun onGateCredential(credential: PasswordCredential, action: KioskGatedAction): String? =
        when (credential) {
            PasswordCredential.MASTER -> {
                pendingAction = null
                when (action) {
                    KioskGatedAction.SETTINGS -> masterSettingsChoice = true
                    KioskGatedAction.EXIT -> exitKiosk()
                }
                null
            }
            PasswordCredential.KIOSK -> when (action) {
                KioskGatedAction.SETTINGS -> {
                    pendingAction = null
                    onOpenKioskSettings(true)
                    null
                }
                KioskGatedAction.EXIT ->
                    if (hebrew) "סיסמת קיוסק לא יכולה לצאת החוצה. יציאה אפשרית רק עם סיסמת מנהל."
                    else "The kiosk PIN cannot exit. Exiting requires the master password."
            }
        }

    LaunchedEffect(expanded, pendingAction, masterSettingsChoice, powerChoice) {
        // The quick-drawer host finishes when the shade closes; a
        // pending password gate/choice is still open UI, not a close.
        onExpandedChanged(
            expanded || pendingAction != null || masterSettingsChoice || powerChoice,
        )
    }
    if (!overlayMode) {
        BackHandler(enabled = expanded) { expanded = false }
    }

    Box(modifier.fillMaxSize()) {
        if (expanded) {
            Box(
                Modifier.fillMaxSize()
                    .background(ManulPalette.scrim.copy(alpha = 0.55f))
                    .clickable { expanded = false },
            )
        }

        // The shade itself: slides down from the top like Quick Settings.
        // This is the only quick-settings shade; the legacy control shade
        // that bypassed the password gate was removed.
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + slideInVertically { -it / 3 },
            exit = fadeOut() + slideOutVertically { -it / 3 },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            QuickSettingsShade(
                preferences = preferences,
                hebrew = hebrew,
                tileEnabled = tileEnabled,
                flashlightOn = flashlightOn,
                onToggleFlashlight = onToggleFlashlight,
                onWifi = { if (!overlayMode) expanded = false; onWifi() },
                onBluetooth = { if (!overlayMode) expanded = false; onBluetooth() },
                onPower = { powerChoice = true },
                onSettings = { requestAction(KioskGatedAction.SETTINGS) },
                onExit = { requestAction(KioskGatedAction.EXIT) },
                onClose = { expanded = false },
            )
        }

        // Settings gear at the top of every kiosk/console mode (console,
        // single-app, multi-app), per spec. It never opens settings
        // directly: it goes through the same password gate as the shade —
        // master chooses kiosk or main settings, kiosk PIN reaches only
        // restricted kiosk settings, and with no password set it refuses.
        if (!expanded && showTopSettingsGear) {
            IconButton(
                onClick = { requestAction(KioskGatedAction.SETTINGS) },
                modifier = Modifier.align(Alignment.TopEnd).padding(14.dp).size(40.dp)
                    .shadow(18.dp, CircleShape, clip = false)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                ManulPalette.primaryContainer.copy(alpha = 0.92f),
                                ManulPalette.surface.copy(alpha = 0.88f),
                                ManulPalette.secondary.copy(alpha = 0.55f),
                            ),
                        ),
                    )
                    .border(1.5.dp, ManulGlassBorder, CircleShape)
                    .controllerActivation { requestAction(KioskGatedAction.SETTINGS) }
                    .combinedClickable(
                        onClick = { requestAction(KioskGatedAction.SETTINGS) },
                        onLongClick = { requestAction(KioskGatedAction.EXIT) },
                    )
                    .stageNineFocusRing()
                    .focusable(),
            ) {
                Icon(
                    Icons.Default.Settings,
                    contentDescription = if (hebrew) "הגדרות" else "Settings",
                    tint = ManulPalette.text,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // Floating glass pill that opens/closes the shade.
        if (showFloatingPill) Row(
            Modifier.align(Alignment.BottomEnd).padding(18.dp)
                .shadow(18.dp, ManulShapes.large, clip = false)
                .clip(ManulShapes.large)
                .background(
                    Brush.linearGradient(
                        listOf(
                            ManulPalette.primaryContainer.copy(alpha = 0.92f),
                            ManulPalette.surface.copy(alpha = 0.88f),
                            ManulPalette.secondary.copy(alpha = 0.55f),
                        ),
                    ),
                )
                .border(1.5.dp, ManulGlassBorder, ManulShapes.large)
                .controllerActivation { expanded = !expanded }
                .stageNineFocusRing()
                .focusable()
                .combinedClickable(
                    onClick = { expanded = !expanded },
                    // Admin fallback that does not depend on the shade
                    // opening: long-press always reaches the exit gate.
                    onLongClick = { requestAction(KioskGatedAction.EXIT) },
                )
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                if (expanded) Icons.Default.Close else Icons.Default.Tune,
                contentDescription = if (hebrew) "הגדרות מהירות" else "Quick settings",
                tint = ManulPalette.text,
                modifier = Modifier.size(24.dp),
            )
            Text(
                if (hebrew) "הגדרות מהירות" else "Quick settings",
                color = ManulPalette.text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }

    pendingAction?.let { action ->
        PasswordModal(
            title = when (action) {
                KioskGatedAction.EXIT ->
                    if (hebrew) "יציאה מקיוסק — סיסמת מנהל בלבד" else "Exit kiosk — master password only"
                KioskGatedAction.SETTINGS ->
                    if (hebrew) "הגדרות — סיסמת קיוסק או מנהל" else "Settings — kiosk or master password"
            },
            hebrew = hebrew,
            inline = overlayMode,
            gateAlternatives = if (overlayMode) null else {
                {
                GateAlternatives(
                    preferences = preferences,
                    hebrew = hebrew,
                    allowed = if (action == KioskGatedAction.EXIT) {
                        setOf(PasswordCredential.MASTER)
                    } else {
                        setOf(PasswordCredential.MASTER, PasswordCredential.KIOSK)
                    },
                    nfcScope = if (action == KioskGatedAction.EXIT) {
                        NfcSessionScope.KIOSK_EXIT
                    } else {
                        NfcSessionScope.ADMIN_SETTINGS
                    },
                    onCredential = { credential -> onGateCredential(credential, action) },
                )
                }
            },
            onDismiss = { pendingAction = null },
            onSubmit = { secret, _ ->
                // Locked out only when every set credential is locked; one
                // lockout must not block the other credential.
                val lockMillis = listOfNotNull(
                    if (passwordManager.hasKioskPin) passwordManager.kioskLockRemainingMillis() else null,
                    if (passwordManager.hasMasterPassword) passwordManager.masterLockRemainingMillis() else null,
                ).filter { it > 0L }
                val allLocked = lockMillis.isNotEmpty() &&
                    (!passwordManager.hasKioskPin || passwordManager.kioskLockRemainingMillis() > 0L) &&
                    (!passwordManager.hasMasterPassword || passwordManager.masterLockRemainingMillis() > 0L)
                if (allLocked) {
                    val seconds = (lockMillis.min() + 999L) / 1000L
                    if (hebrew) "יותר מדי ניסיונות. נסו שוב בעוד $seconds שניות."
                    else "Too many attempts. Try again in $seconds seconds."
                } else when (val credential = passwordManager.verifyMasterOrKiosk(secret)) {
                    null -> if (hebrew) "סיסמה שגויה." else "Wrong password."
                    else -> onGateCredential(credential, action)
                }
            },
        )
    }

    if (masterSettingsChoice && overlayMode) {
        OverlayChoiceCard(
            title = if (hebrew) "לאן לעבור?" else "Where to?",
            text = if (hebrew) {
                "סיסמת מנהל מאפשרת לעבור להגדרות הקיוסק או להגדרות הראשיות בחוץ."
            } else {
                "The master password can open kiosk settings or the main settings outside."
            },
            primaryLabel = if (hebrew) "הגדרות ראשיות" else "Main settings",
            onPrimary = { masterSettingsChoice = false; onOpenMainSettings() },
            secondaryLabel = if (hebrew) "הגדרות קיוסק" else "Kiosk settings",
            onSecondary = { masterSettingsChoice = false; onOpenKioskSettings(false) },
            onDismiss = { masterSettingsChoice = false },
        )
    }
    if (masterSettingsChoice && !overlayMode) {
        AlertDialog(
            onDismissRequest = { masterSettingsChoice = false },
            icon = { Icon(Icons.Default.Settings, contentDescription = null) },
            title = { Text(if (hebrew) "לאן לעבור?" else "Where to?") },
            text = {
                Text(
                    if (hebrew) "סיסמת מנהל מאפשרת לעבור להגדרות הקיוסק או להגדרות הראשיות בחוץ."
                    else "The master password can open kiosk settings or the main settings outside.",
                )
            },
            confirmButton = {
                TextButton(onClick = { masterSettingsChoice = false; onOpenMainSettings() }) {
                    Text(if (hebrew) "הגדרות ראשיות" else "Main settings")
                }
            },
            dismissButton = {
                TextButton(onClick = { masterSettingsChoice = false; onOpenKioskSettings(false) }) {
                    Text(if (hebrew) "הגדרות קיוסק" else "Kiosk settings")
                }
            },
        )
    }

    if (powerChoice && overlayMode) {
        OverlayChoiceCard(
            title = if (hebrew) "כיבוי / אתחול" else "Power / reboot",
            text = if (hebrew) {
                "אתחול אפשרי רק כשמנעול הוא מנהל המכשיר (Device Owner). כיבוי מלא נשלט על ידי Android ויצרן המכשיר — לחיצה ארוכה על כפתור ההפעלה."
            } else {
                "Reboot is only possible when Manul is Device Owner. Full power-off is controlled by Android and the device maker — long-press the power button."
            },
            primaryLabel = if (hebrew) "אתחול" else "Reboot",
            onPrimary = {
                powerChoice = false
                expanded = false
                rebootDevice(context, hebrew)
            },
            secondaryLabel = if (hebrew) "ביטול" else "Cancel",
            onSecondary = { powerChoice = false },
            onDismiss = { powerChoice = false },
        )
    }
    if (powerChoice && !overlayMode) {
        AlertDialog(
            onDismissRequest = { powerChoice = false },
            icon = { Icon(Icons.Default.PowerSettingsNew, contentDescription = null) },
            title = { Text(if (hebrew) "כיבוי / אתחול" else "Power / reboot") },
            text = {
                Text(
                    if (hebrew) {
                        "אתחול אפשרי רק כשמנעול הוא מנהל המכשיר (Device Owner). כיבוי מלא נשלט על ידי Android ויצרן המכשיר — לחיצה ארוכה על כפתור ההפעלה."
                    } else {
                        "Reboot is only possible when Manul is Device Owner. Full power-off is controlled by Android and the device maker — long-press the power button."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    powerChoice = false
                    expanded = false
                    rebootDevice(context, hebrew)
                }) {
                    Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(if (hebrew) " אתחול" else " Reboot")
                }
            },
            dismissButton = {
                TextButton(onClick = { powerChoice = false }) {
                    Text(if (hebrew) "ביטול" else "Cancel")
                }
            },
        )
    }
}


@Composable
private fun OverlayChoiceCard(
    title: String,
    text: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier.fillMaxSize().background(ManulPalette.scrim.copy(alpha = 0.72f))
            .clickable { onDismiss() }.padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(Modifier.fillMaxWidth().clickable { }) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(text)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onSecondary) { Text(secondaryLabel) }
                    TextButton(onClick = onPrimary) { Text(primaryLabel) }
                }
            }
        }
    }
}

internal fun kioskUnavailableMessage(hebrew: Boolean): String =
    if (hebrew) "לא זמין בקיוסק. נדרש מנהל כדי לפתוח הגדרות Android."
    else "Unavailable in kiosk. An admin is required to open Android Settings."

private fun rebootDevice(context: Context, hebrew: Boolean) {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    if (!dpm.isDeviceOwnerApp(context.packageName)) {
        Toast.makeText(
            context,
            if (hebrew) "אתחול דורש שמנעול יהיה מנהל המכשיר (Device Owner)."
            else "Reboot requires Manul to be Device Owner.",
            Toast.LENGTH_LONG,
        ).show()
        return
    }
    try {
        dpm.reboot(manulAdminComponent(context))
    } catch (failure: SecurityException) {
        Toast.makeText(context, failure.localizedMessage ?: "Reboot denied", Toast.LENGTH_LONG).show()
    } catch (failure: IllegalStateException) {
        Toast.makeText(context, failure.localizedMessage ?: "Reboot unavailable", Toast.LENGTH_LONG).show()
    }
}

private data class QsTile(
    val icon: ImageVector,
    val title: String,
    val detail: String,
    val active: Boolean,
    val onClick: () -> Unit,
    val secondaryLabel: String? = null,
    val onSecondary: (() -> Unit)? = null,
)

/**
 * Wi-Fi/Bluetooth pairing and connection prompts are OS-level notices.
 * They must remain visible even when the user filters ordinary app alerts.
 */
private fun isBluetoothPairingNotification(item: android.service.notification.StatusBarNotification): Boolean {
    val pkg = item.packageName.lowercase()
    val bluetoothSystemPackage = pkg == "android" ||
        pkg == "com.android.systemui" ||
        pkg.contains("bluetooth")
    if (!bluetoothSystemPackage) return false

    val extras = item.notification.extras
    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
    val content = "$title $text".lowercase()
    val pairingTerms = listOf(
        "pair", "pairing", "bluetooth", "connect", "connection request",
        "צימוד", "התאמה", "בלוטות", "bluetooth", "אישור חיבור", "בקשת חיבור",
    )
    return pairingTerms.any { content.contains(it) }
}

private fun isBluetoothApprovalAction(title: CharSequence?): Boolean {
    val label = title?.toString()?.lowercase().orEmpty()
    return listOf(
        "pair", "allow", "accept", "connect", "yes",
        "צמד", "צימוד", "אישור", "אשר", "התחבר", "אפשר", "כן",
    ).any { label.contains(it) }
}

private fun isAlwaysVisibleRadioNotification(context: Context, packageName: String): Boolean {
    val pkg = packageName.lowercase()
    val knownRadioPackages = setOf(
        "android",
        "com.android.systemui",
        "com.android.bluetooth",
        "com.android.settings",
        "com.android.wifi.resources",
        "com.android.networkstack",
        "com.google.android.networkstack",
        "com.google.android.bluetooth",
    )
    if (pkg in knownRadioPackages) return true
    if (pkg.contains("bluetooth") || pkg.contains("wifi") || pkg.contains("networkstack")) {
        val isSystemApp = runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (info.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        }.getOrDefault(false)
        return isSystemApp
    }
    return false
}

@SuppressLint("MissingPermission")
@Composable
private fun QuickSettingsShade(
    preferences: SharedPreferences,
    hebrew: Boolean,
    tileEnabled: Map<String, Boolean>,
    flashlightOn: Boolean,
    onToggleFlashlight: () -> Unit,
    onWifi: () -> Unit,
    onBluetooth: () -> Unit,
    onPower: () -> Unit,
    onSettings: () -> Unit,
    onExit: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var showNotificationCenter by remember { mutableStateOf(false) }
    var notificationRevision by remember { mutableIntStateOf(0) }
    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    // Cellular/location/DND can only be changed in Android Settings, and
    // opening Android Settings from the kiosk without an admin is an
    // escape hatch. Report unavailable instead of leaving the kiosk.
    fun unavailableInKiosk() = toast(kioskUnavailableMessage(hebrew))
    fun onOff(active: Boolean) = if (hebrew) {
        if (active) "מופעל" else "כבוי"
    } else {
        if (active) "On" else "Off"
    }
    fun onOffUnknown(active: Boolean?) = when (active) {
        null -> if (hebrew) "לא ידוע" else "Unknown"
        else -> onOff(active)
    }

    // Live state: refresh on the same system broadcasts the radio panels use.
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        // Device/Profile Owner: silently grant the declared runtime
        // permissions the tiles need (Bluetooth, location, camera,
        // nearby Wi-Fi, phone state) so tiles work without a prompt.
        if (runCatching { grantRuntimePermissionsIfOwner(context) }.getOrNull()?.owner == true) {
            revision++
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { revision++ }
        }
        val filter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            // Hotspot AP up/down (hidden WifiManager action string).
            addAction("android.net.wifi.WIFI_AP_STATE_CHANGED")
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                addAction(LocationManager.MODE_CHANGED_ACTION)
            }
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }

    val wifi = remember(context) {
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    }
    val wifiOn = remember(revision) {
        runCatching { wifi.isWifiEnabled }.getOrDefault(false)
    }

    val bluetoothAdapter = remember(context) {
        context.getSystemService(BluetoothManager::class.java)?.adapter
    }
    val bluetoothPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Manifest.permission.BLUETOOTH_CONNECT
    } else {
        Manifest.permission.ACCESS_FINE_LOCATION
    }
    val bluetoothGranted = ContextCompat.checkSelfPermission(
        context, bluetoothPermission,
    ) == PackageManager.PERMISSION_GRANTED
    val bluetoothOn = remember(revision, bluetoothGranted) {
        bluetoothAdapter != null && bluetoothGranted &&
            runCatching { bluetoothAdapter.isEnabled }.getOrDefault(false)
    }

    val notificationManager = remember(context) {
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }
    val dndAccess = remember(revision) {
        runCatching { notificationManager.isNotificationPolicyAccessGranted }
            .getOrDefault(false)
    }
    val dndOn = remember(revision) {
        runCatching {
            val filter = notificationManager.currentInterruptionFilter
            filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }.getOrDefault(false)
    }

    val locationOn = remember(revision) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager).isLocationEnabled
            } else {
                @Suppress("DEPRECATION")
                Settings.Secure.getInt(
                    context.contentResolver, Settings.Secure.LOCATION_MODE,
                ) != Settings.Secure.LOCATION_MODE_OFF
            }
        }.getOrDefault(false)
    }
    val cellularOn = remember(revision) {
        runCatching {
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            connectivity.allNetworks.any { network ->
                connectivity.getNetworkCapabilities(network)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
            }
        }.getOrDefault(false)
    }

    // Null = unknown. A failed probe must not be shown as "off", and a
    // tap then tries to turn it on and verifies by read-back.
    val hotspotOn: Boolean? = remember(revision) { HotspotToggle.read(context) }
    var hotspotBusy by remember { mutableStateOf(false) }
    val mobileDataOn = remember(revision) {
        runCatching {
            (context.getSystemService(Context.TELEPHONY_SERVICE)
                as? android.telephony.TelephonyManager)?.isDataEnabled
        }.getOrNull() ?: cellularOn
    }

    val airplaneOn: Boolean? = remember(revision) {
        SystemQuickToggles.readAirplane(context)
    }
    var airplaneBusy by remember { mutableStateOf(false) }
    val rotationOn = remember(revision) {
        runCatching {
            Settings.System.getInt(
                context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1,
            ) != 0
        }.getOrDefault(true)
    }
    val rotationBlocked = remember(revision) {
        runCatching {
            AutoRotateBlock.desired(
                (context.applicationContext as ManulApplication).securePreferences,
            )
        }.getOrDefault(false)
    }
    val batterySaverOn: Boolean? = remember(revision) {
        SystemQuickToggles.readBatterySaver(context)
    }
    var batterySaverBusy by remember { mutableStateOf(false) }

    val tiles = buildList {
        if (tileEnabled["wifi"] == true) add(
            QsTile(
                icon = if (wifiOn) Icons.Default.Wifi else Icons.Default.WifiOff,
                title = "Wi-Fi",
                detail = onOff(wifiOn),
                active = wifiOn,
                // Android 10+ blocks silent Wi-Fi toggles for apps
                // targeting it; Device/Profile Owner and installer
                // grants do not change that. The official path is
                // Android's floating Wi-Fi Settings Panel above Manul
                // outside Lock Task. Inside Lock Task the Settings
                // package is deliberately not allowlisted, so explain
                // the exact limit immediately instead of polling a
                // setWifiEnabled call Android is guaranteed to refuse.
                onClick = {
                    val target = !wifiOn
                    // Device/Profile Owner is exempt from the Android 10
                    // silent Wi-Fi block, so try the direct toggle first
                    // and verify; only if Android refuses, fall back to
                    // its floating panel (outside Lock Task).
                    val silent = (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                        QuickTileSupport.isOwner(context)) && runCatching {
                        @Suppress("DEPRECATION")
                        wifi.setWifiEnabled(target)
                    }.getOrDefault(false)
                    if (silent) {
                        Thread {
                            val deadline = System.currentTimeMillis() + 5_000L
                            while (System.currentTimeMillis() < deadline &&
                                wifi.isWifiEnabled != target
                            ) {
                                Thread.sleep(250L)
                            }
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                if (wifi.isWifiEnabled != target) {
                                    QuickTileSupport.logFailure(
                                        context, "Wi-Fi", target,
                                        "setWifiEnabled לא שינה מצב (owner=${QuickTileSupport.isOwner(context)})",
                                    )
                                    if (!QuickTileSupport.openConnectivityPanel(context, wifiOnly = true)) {
                                        toast(
                                            if (hebrew) "Android חוסמת Wi-Fi מכאן. צא עם סיסמת מנהל ונסה שוב."
                                            else "Android blocks Wi-Fi here. Exit with the master password and retry.",
                                        )
                                    }
                                }
                                revision++
                            }
                        }.apply { isDaemon = true }.start()
                    } else if (!QuickTileSupport.openConnectivityPanel(context, wifiOnly = true)) {
                        QuickTileSupport.logFailure(
                            context, "Wi-Fi", target,
                            "הדלקה שקטה חסומה ופאנל Wi-Fi לא נפתח בתוך Lock Task",
                        )
                        toast(
                            if (hebrew) "Android חוסמת Wi-Fi מכאן. צא עם סיסמת מנהל ונסה שוב."
                            else "Android blocks Wi-Fi here. Exit with the master password and retry.",
                        )
                    }
                    revision++
                },
                secondaryLabel = if (hebrew) "רשתות ›" else "Networks ›",
                onSecondary = onWifi,
            ),
        )
        if (tileEnabled["bluetooth"] == true) add(
            QsTile(
                icon = if (bluetoothOn) Icons.Default.Bluetooth else Icons.Default.BluetoothDisabled,
                title = "Bluetooth",
                detail = when {
                    bluetoothAdapter == null -> if (hebrew) "לא זמין" else "Unavailable"
                    !bluetoothGranted -> if (hebrew) "נדרשת הרשאה" else "Permission required"
                    else -> onOff(bluetoothOn)
                },
                active = bluetoothOn,
                // Tap = on/off right here in the popup. The small
                // secondary link opens the Bluetooth-only panel (devices).
                // Without permission the panel opens instead, because the
                // permission request lives inside it.
                onClick = {
                    when {
                        bluetoothAdapter == null ->
                            toast(if (hebrew) "Bluetooth אינו זמין במכשיר." else "Bluetooth is unavailable.")
                        !bluetoothGranted && run {
                            // Owner grants BLUETOOTH_CONNECT silently first;
                            // only if still missing does the panel open to
                            // request it in context.
                            runCatching { grantRuntimePermissionsIfOwner(context) }
                            ContextCompat.checkSelfPermission(
                                context, bluetoothPermission,
                            ) != PackageManager.PERMISSION_GRANTED
                        } -> onBluetooth()
                        else -> {
                            val target = !bluetoothOn
                            val bluetoothBlocked = runCatching {
                                (context.getSystemService(Context.USER_SERVICE) as? UserManager)
                                    ?.hasUserRestriction(UserManager.DISALLOW_BLUETOOTH) == true
                            }.getOrDefault(false)
                            if (target && bluetoothBlocked) {
                                toast(
                                    if (hebrew) "Bluetooth חסום בהגנה. כבה אותה בהגדרות."
                                    else "Bluetooth is blocked by an active protection. Turn the block off in settings with the master password.",
                                )
                                revision++
                            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !QuickTileSupport.isOwner(context)
                            ) {
                                // Android 13+ removed silent Bluetooth
                                // enable()/disable() for ordinary apps,
                                // but Device Owner, Profile Owner and
                                // system apps are explicitly exempt.
                                // Without ownership, turning on goes to
                                // the panel for ACTION_REQUEST_ENABLE;
                                // turning off is explained exactly.
                                if (target) {
                                    onBluetooth()
                                } else {
                                    toast(
                                        if (hebrew) "באנדרואיד זה אפליקציה לא יכולה לכבות Bluetooth בעצמה."
                                        else "On this Android version an app cannot turn Bluetooth off itself.",
                                    )
                                }
                                revision++
                            } else {
                            try {
                                @Suppress("DEPRECATION")
                                if (target) bluetoothAdapter.enable()
                                else bluetoothAdapter.disable()
                            } catch (security: SecurityException) {
                                toast(
                                    if (hebrew) "Android דחתה את שינוי ה־Bluetooth. נסו שוב מהחלון."
                                    else "Android denied the Bluetooth change. Retry from the panel.",
                                )
                            } catch (failure: RuntimeException) {
                                toast(
                                    if (hebrew) "Android דחתה את שינוי ה־Bluetooth. נסו שוב מהחלון."
                                    else "Android denied the Bluetooth change. Retry from the panel.",
                                )
                            }
                            Thread {
                                val deadline = System.currentTimeMillis() + 5_000L
                                while (System.currentTimeMillis() < deadline &&
                                    runCatching { bluetoothAdapter.isEnabled }.getOrDefault(!target) != target
                                ) {
                                    Thread.sleep(250L)
                                }
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    if (runCatching { bluetoothAdapter.isEnabled }.getOrDefault(!target) != target) {
                                        toast(
                                            if (hebrew) "Android דחתה את שינוי ה־Bluetooth. בדקו שאין מדיניות שחוסמת Bluetooth."
                                            else "Android denied the Bluetooth change. Check for a policy blocking Bluetooth.",
                                        )
                                    }
                                    revision++
                                }
                            }.apply { isDaemon = true }.start()
                            }
                        }
                    }
                    revision++
                },
                secondaryLabel = if (hebrew) "מכשירים ›" else "Devices ›",
                onSecondary = {
                    if (bluetoothAdapter == null) {
                        toast(if (hebrew) "Bluetooth אינו זמין במכשיר." else "Bluetooth is unavailable.")
                    } else {
                        onBluetooth()
                    }
                },
            ),
        )
        if (tileEnabled["cellular"] == true) add(
            QsTile(
                icon = Icons.Default.SignalCellularAlt,
                title = if (hebrew) "רשת סלולרית" else "Cellular",
                detail = onOff(mobileDataOn),
                active = mobileDataOn,
                // Tap = mobile data on/off right here, through the same
                // request path as the mobile-data protection. Android
                // Settings never opens from the kiosk.
                onClick = {
                    val target = !mobileDataOn
                    val blocked = preferences.getBoolean("mobile_data", false) ||
                        QuickTileSupport.hasRestriction(
                            context, UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
                        )
                    if (blocked && target) {
                        toast(
                            if (hebrew) "נתונים סלולריים חסומים בהגנה."
                            else "Mobile data is blocked by an active protection. Turn it off in settings with the master password.",
                        )
                    } else {
                        val attempt = runCatching {
                            if (mobileDataOn) requestMobileDataOff(context)
                            else requestMobileDataOn(context)
                        }.getOrDefault(MobileDataAttempt.UNAVAILABLE)
                        when (attempt) {
                            MobileDataAttempt.DISABLED -> toast(
                                if (hebrew) "הנתונים הסלולריים עודכנו." else "Mobile data updated.",
                            )
                            MobileDataAttempt.REQUESTED -> toast(
                                if (hebrew) "נשלחה בקשת שינוי נתונים; ודאו במכשיר."
                                else "Mobile data change requested; verify on the device.",
                            )
                            MobileDataAttempt.UNAVAILABLE -> {
                                // setDataEnabled needs the signature
                                // MODIFY_PHONE_STATE permission; owner
                                // cannot grant it. Outside Lock Task
                                // open Android's connectivity panel.
                                QuickTileSupport.logFailure(
                                    context, "רשת סלולרית", target,
                                    "setDataEnabled נדחה (חסרה MODIFY_PHONE_STATE)",
                                )
                                if (!QuickTileSupport.openConnectivityPanel(context, wifiOnly = false)) {
                                    toast(
                                        if (hebrew) "Android חוסמת נתונים סלולריים מכאן."
                                        else "Android does not let an app toggle mobile data. Outside the kiosk Android's connectivity panel opens; inside, exit with the master password.",
                                    )
                                }
                            }
                        }
                    }
                    revision++
                },
            ),
        )
        if (tileEnabled["hotspot"] == true) add(
            QsTile(
                icon = if (hotspotOn == true) Icons.Default.WifiTethering else Icons.Default.PortableWifiOff,
                title = if (hebrew) "נקודה חמה" else "Hotspot",
                detail = if (hotspotBusy) {
                    if (hebrew) "מפעיל…" else "Working…"
                } else {
                    onOffUnknown(hotspotOn)
                },
                active = hotspotOn == true,
                // Tap = hotspot on/off right here. Starting an AP is
                // asynchronous, so HotspotToggle tries every request
                // path Android/OEMs expose and only reports failure
                // after polling the real AP state; the old immediate
                // read-back reported accepted requests as denied.
                onClick = {
                    if (!hotspotBusy) {
                        hotspotBusy = true
                        HotspotToggle.toggle(context, hotspotOn != true) { result ->
                            hotspotBusy = false
                            when (result) {
                                HotspotToggleResult.SUCCESS -> Unit
                                HotspotToggleResult.BLOCKED_BY_RESTRICTION -> toast(
                                    if (hebrew) {
                                        "נקודה חמה חסומה בהגנה. כבה אותה בהגדרות."
                                    } else {
                                        "Hotspot is blocked by an active protection (lock hotspot settings / block hotspot). Turn it off in settings to enable."
                                    },
                                )
                                HotspotToggleResult.MISSING_WRITE_SETTINGS -> toast(
                                    if (hebrew) "חסרה הרשאה. צא עם סיסמה > כל ההרשאות > שינוי הגדרות מערכת."
                                    else "Manul lacks Modify system settings, so Android blocks the hotspot. Exit with the master password > All permissions > Modify system settings, grant it and return.",
                                )
                                HotspotToggleResult.DENIED -> {
                                    // Android refused a programmatic
                                    // toggle (API 36+ requires a system
                                    // permission Manul cannot hold, or
                                    // carrier/OEM provisioning). Not a
                                    // dead button: outside Lock Task
                                    // open the system hotspot settings
                                    // so it can be switched there; inside
                                    // the kiosk Settings stays closed and
                                    // the exit path is named honestly.
                                    if (QuickTileSupport.openTetherSettings(context)) {
                                        toast(
                                            if (hebrew) "Android לא מאפשרת להפעיל מכאן. פתחתי את הגדרות הנקודה החמה."
                                            else "Android does not allow toggling it from here. Opened the system hotspot settings.",
                                        )
                                    } else {
                                        toast(
                                            if (hebrew) "Android חסמה נקודה חמה מכאן. צא עם סיסמת המנהל והפעל בהגדרות הטלפון. נרשם ביומן."
                                            else "Android blocked the hotspot from here. Exit with the master password and switch it in phone Settings. Details were logged.",
                                        )
                                    }
                                }
                            }
                            revision++
                        }
                    }
                },
            ),
        )
        if (tileEnabled["location"] == true) add(
            QsTile(
                icon = if (locationOn) Icons.Default.LocationOn else Icons.Default.LocationOff,
                title = if (hebrew) "מיקום" else "Location",
                detail = onOff(locationOn),
                active = locationOn,
                // Tap = location on/off right here when Manul is Device
                // Owner / Profile Owner (setLocationEnabled). Without
                // ownership Android only allows it in its Settings, which
                // must not open from the kiosk without an admin.
                onClick = {
                    val target = !locationOn
                    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
                        as? DevicePolicyManager
                    when {
                        QuickTileSupport.hasRestriction(
                            context, UserManager.DISALLOW_CONFIG_LOCATION,
                        ) -> toast(
                            if (hebrew) "מיקום נעול בהגנה. כבה אותה בהגדרות."
                            else "Location settings are locked by an active protection. Turn the location lock off in settings with the master password.",
                        )
                        // setLocationEnabled is Device Owner only; a
                        // Profile Owner call throws, which the old code
                        // surfaced as a generic denial.
                        dpm != null && dpm.isDeviceOwnerApp(context.packageName) -> {
                            try {
                                dpm.setLocationEnabled(manulAdminComponent(context), target)
                                Thread {
                                    val deadline = System.currentTimeMillis() + 5_000L
                                    var nowOn = locationOn
                                    while (System.currentTimeMillis() < deadline) {
                                        nowOn = runCatching {
                                            (context.getSystemService(Context.LOCATION_SERVICE)
                                                as LocationManager).isLocationEnabled
                                        }.getOrDefault(locationOn)
                                        if (nowOn == target) break
                                        Thread.sleep(250L)
                                    }
                                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                                        if (nowOn != target) {
                                            QuickTileSupport.logFailure(
                                                context, "מיקום", target,
                                                "setLocationEnabled לא שינה מצב",
                                            )
                                            toast(
                                                if (hebrew) "Android לא אישרה את שינוי המיקום. הפרטים נרשמו ביומן התקלות."
                                                else "Android did not apply the location change. Details were logged.",
                                            )
                                        }
                                        revision++
                                    }
                                }.apply { isDaemon = true }.start()
                            } catch (security: SecurityException) {
                                QuickTileSupport.logFailure(
                                    context, "מיקום", target,
                                    "setLocationEnabled נדחה", security,
                                )
                                toast(
                                    if (hebrew) "Android דחתה את שינוי המיקום. הפרטים נרשמו ביומן התקלות."
                                    else "Android denied the location change. Details were logged.",
                                )
                            }
                        }
                        else -> toast(
                            if (hebrew) "מיקום מכאן דורש Device Owner."
                            else "Toggling location here requires Manul to be Device Owner. Otherwise exit with the master password and toggle in Android Settings.",
                        )
                    }
                    revision++
                },
            ),
        )
        if (tileEnabled["dnd"] == true) add(
            QsTile(
                icon = Icons.Default.DoNotDisturb,
                title = if (hebrew) "נא לא להפריע" else "Do Not Disturb",
                detail = if (dndAccess) onOff(dndOn)
                else if (hebrew) "חסרה גישה" else "Access missing",
                active = dndOn,
                onClick = {
                    if (!dndAccess) {
                        QuickTileSupport.logFailure(
                            context, "נא לא להפריע", !dndOn,
                            "חסרה גישת מדיניות התראות (Notification Policy Access)",
                        )
                        toast(
                            if (hebrew) "חסרה גישת נא לא להפריע. אשר אותה בכל ההרשאות."
                            else "Manul lacks Do Not Disturb access. Exit with the master password > All permissions > Do Not Disturb access, grant it and return.",
                        )
                    } else try {
                        val targetFilter = if (dndOn) {
                            NotificationManager.INTERRUPTION_FILTER_ALL
                        } else {
                            NotificationManager.INTERRUPTION_FILTER_PRIORITY
                        }
                        // With policy access this is the official path.
                        // On Android 15+ / targetSdk 35 Android applies
                        // it through Manul's implicit AutomaticZenRule
                        // instead of changing the global filter directly.
                        notificationManager.setInterruptionFilter(targetFilter)
                        if (notificationManager.currentInterruptionFilter != targetFilter) {
                            QuickTileSupport.logFailure(
                                context, "נא לא להפריע", !dndOn,
                                "setInterruptionFilter לא אומת (נוכחי=${notificationManager.currentInterruptionFilter}, יעד=$targetFilter)",
                            )
                            toast(
                                if (hebrew) "Android לא אישרה את שינוי נא לא להפריע. הפרטים נרשמו ביומן התקלות."
                                else "Android did not apply the Do Not Disturb change. Details were logged.",
                            )
                        }
                    } catch (security: SecurityException) {
                        toast(security.localizedMessage ?: "Do Not Disturb change denied")
                    }
                    revision++
                },
            ),
        )
        if (tileEnabled["flashlight"] == true) add(
            QsTile(
                icon = if (flashlightOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                title = if (hebrew) "פנס" else "Flashlight",
                detail = onOff(flashlightOn),
                active = flashlightOn,
                onClick = onToggleFlashlight,
            ),
        )
        if (tileEnabled["airplane"] == true) add(
            QsTile(
                icon = Icons.Default.Flight,
                title = if (hebrew) "מצב טיסה" else "Airplane mode",
                detail = if (airplaneBusy) {
                    if (hebrew) "מפעיל…" else "Working…"
                } else {
                    onOffUnknown(airplaneOn)
                },
                active = airplaneOn == true,
                // Tap = airplane mode on/off right here through the
                // installer WRITE_SECURE_SETTINGS write; owner
                // setGlobalSetting cannot set AIRPLANE_MODE_ON. Success
                // only after polling the real state.
                // Manul's own airplane lock is reported, never bypassed,
                // and Android Settings never opens from the kiosk.
                onClick = {
                    if (!airplaneBusy) {
                        airplaneBusy = true
                        SystemQuickToggles.toggleAirplane(
                            context, airplaneOn != true,
                        ) { result ->
                            airplaneBusy = false
                            when (result) {
                                QuickToggleResult.SUCCESS -> Unit
                                QuickToggleResult.BLOCKED_BY_RESTRICTION -> toast(
                                    if (hebrew) {
                                        "מצב טיסה חסום בהגנה. כבה אותה בהגדרות."
                                    } else {
                                        "Airplane mode is blocked by an active protection (lock airplane mode). Turn it off in settings to change."
                                    },
                                )
                                QuickToggleResult.MISSING_WRITE_SECURE_SETTINGS -> toast(
                                    if (hebrew) "חסרה הרשאת מתקין. הרץ מתקין מנעול פעם אחת."
                                    else "Manul lacks the installer system grant, so Android blocks airplane mode here. Run the Manul installer or toggle from Android's panel outside the kiosk.",
                                )
                                QuickToggleResult.DENIED -> toast(
                                    if (hebrew) "Android לא שינתה מצב טיסה. נרשם ביומן."
                                    else "Android did not change airplane mode. Details were logged.",
                                )
                            }
                            revision++
                        }
                    }
                },
            ),
        )
        if (tileEnabled["rotation"] == true) add(
            QsTile(
                icon = Icons.Default.ScreenRotation,
                title = if (hebrew) "סיבוב מסך" else "Auto-rotate",
                detail = if (rotationBlocked) {
                    if (hebrew) "חסום במנעול" else "Blocked by Manul"
                } else {
                    onOff(rotationOn)
                },
                active = rotationOn,
                // Tap = auto-rotate on/off right here, unless the
                // auto-rotate protection is on; that block wins and the
                // tile explains why instead of appearing broken.
                onClick = {
                    if (rotationBlocked) {
                        runCatching {
                            AutoRotateBlock.enforce(
                                context,
                                (context.applicationContext as ManulApplication)
                                    .securePreferences,
                            )
                        }
                        toast(
                            if (hebrew) {
                                "סיבוב אוטומטי חסום במנעול. כבו את חסימת הסיבוב בהגדרות כדי להדליק אותו."
                            } else {
                                "Auto-rotate is blocked by Manul. Turn off the auto-rotate block in Settings to enable it."
                            },
                        )
                    } else {
                        val changed = QuickTileSupport.ensureWriteSettings(context) && runCatching {
                            Settings.System.putInt(
                                context.contentResolver,
                                Settings.System.ACCELEROMETER_ROTATION,
                                if (rotationOn) 0 else 1,
                            ) && Settings.System.getInt(
                                context.contentResolver,
                                Settings.System.ACCELEROMETER_ROTATION, -1,
                            ) == if (rotationOn) 0 else 1
                        }.getOrDefault(false)
                        if (!changed) {
                            QuickTileSupport.logFailure(
                                context, "סיבוב מסך", !rotationOn,
                                "חסרה הרשאת שינוי הגדרות מערכת או שהכתיבה לא אומתה",
                            )
                            toast(
                                if (hebrew) "חסרה הרשאה. צא עם סיסמה > כל ההרשאות > שינוי הגדרות מערכת."
                                else "Manul lacks Modify system settings. Exit with the master password > All permissions > Modify system settings, grant it and return.",
                            )
                        }
                    }
                    revision++
                },
            ),
        )
        if (tileEnabled["battery_saver"] == true) add(
            QsTile(
                icon = Icons.Default.BatterySaver,
                title = if (hebrew) "חיסכון סוללה" else "Battery saver",
                detail = if (batterySaverBusy) {
                    if (hebrew) "מפעיל…" else "Working…"
                } else {
                    onOffUnknown(batterySaverOn)
                },
                active = batterySaverOn == true,
                // Tap = battery saver on/off right here. The hidden
                // PowerManager call alone always failed (signature
                // permission + hidden-API block); the low_power global
                // setting the system observes is the working path, with
                // success only after polling isPowerSaveMode.
                onClick = {
                    if (!batterySaverBusy) {
                        batterySaverBusy = true
                        SystemQuickToggles.toggleBatterySaver(
                            context, batterySaverOn != true,
                        ) { result ->
                            batterySaverBusy = false
                            when (result) {
                                QuickToggleResult.SUCCESS -> Unit
                                QuickToggleResult.MISSING_WRITE_SECURE_SETTINGS -> toast(
                                    if (hebrew) "חסרה הרשאת מתקין. הרץ מתקין מנעול פעם אחת."
                                    else "Manul lacks the installer system grant, so Android blocks battery saver here. Run the Manul installer to grant it.",
                                )
                                else -> toast(
                                    if (hebrew) "Android לא שינתה חיסכון סוללה. נרשם ביומן."
                                    else "Android did not change battery saver. Details were logged.",
                                )
                            }
                            revision++
                        }
                    }
                },
            ),
        )
        if (tileEnabled["screenshot"] == true) add(
            QsTile(
                icon = Icons.Default.Screenshot,
                title = if (hebrew) "צילום מסך" else "Screenshot",
                detail = if (hebrew) "לחיצה לצילום" else "Tap to capture",
                active = false,
                // Action tile: close the shade first so it is not in
                // the shot, then capture via the accessibility service.
                onClick = {
                    onClose()
                    if (!runCatching { AppLockAccessibilityService.takeScreenshot() }
                            .getOrDefault(false)
                    ) {
                        QuickTileSupport.logFailure(
                            context, "צילום מסך", true,
                            "שירות הנגישות של מנעול לא פעיל או דחה את הצילום",
                        )
                        toast(
                            if (hebrew) "צילום מסך דורש נגישות פעילה."
                            else "Screenshot requires Manul's accessibility service to be on.",
                        )
                    }
                },
            ),
        )
    }

    Column(
        Modifier.padding(12.dp)
            .widthIn(min = 320.dp, max = 560.dp)
            .fillMaxWidth()
            .heightIn(max = 720.dp)
            .shadow(24.dp, ManulShapes.extraLarge, clip = false)
            .clip(ManulShapes.extraLarge)
            .background(
                Brush.linearGradient(
                    listOf(
                        ManulPalette.surface.copy(alpha = 0.96f),
                        ManulPalette.primaryContainer.copy(alpha = 0.92f),
                        ManulPalette.navyRaised.copy(alpha = 0.96f),
                    ),
                ),
            )
            .border(1.5.dp, ManulGlassBorder, ManulShapes.extraLarge)
            .clickable(onClick = {})
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(ManulPalette.primary, ManulPalette.secondary))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Tune, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    if (hebrew) "הגדרות מהירות" else "Quick settings",
                    color = ManulPalette.text,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (hebrew) "הבקרות שהופעלו בהגדרות הקיוסק" else "Controls enabled in kiosk settings",
                    color = ManulPalette.secondaryText,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            // Settings and Safe exit are small top buttons next to the
            // quick-settings title, before the X -- not half-screen rows.
            // Both stay password-gated exactly as before.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(
                    onClick = onSettings,
                    modifier = Modifier.size(38.dp).stageNineFocusRing().focusable(),
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = if (hebrew) "הגדרות" else "Settings",
                        tint = ManulPalette.text,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    if (hebrew) "הגדרות" else "Settings",
                    color = ManulPalette.secondaryText,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(
                    onClick = onExit,
                    modifier = Modifier.size(38.dp).stageNineFocusRing().focusable(),
                ) {
                    Icon(
                        Icons.Default.ExitToApp,
                        contentDescription = if (hebrew) "יציאה בטוחה" else "Safe exit",
                        tint = ManulPalette.danger,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    if (hebrew) "יציאה בטוחה" else "Safe exit",
                    color = ManulPalette.secondaryText,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.stageNineFocusRing().focusable()) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = if (hebrew) "סגירה" else "Close",
                    tint = ManulPalette.text,
                )
            }
        }

        // Admin access is first and always visible: a tile/radio error
        // below can never push Settings/Safe-exit off-screen or trap
        // the admin behind scrolling.
        HorizontalDivider(color = ManulGlassBorder.copy(alpha = 0.6f))

        if (tileEnabled["media"] == true) {
            QsMediaCard(hebrew)
        }

        if (tileEnabled["notifications"] == true) {
            QsActionRow(
                icon = Icons.Default.NotificationsActive,
                title = if (hebrew) "מרכז התראות" else "Notification center",
                detail = if (ManulMediaNotificationListener.hasAccess(context)) {
                    val count = ManulMediaNotificationListener.activeSnapshot().size
                    if (hebrew) "$count התראות פעילות" else "$count active notifications"
                } else {
                    if (hebrew) "נדרשת הרשאת גישה להתראות" else "Notification access required"
                },
                danger = false,
                locked = false,
                onClick = {
                    if (ManulMediaNotificationListener.hasAccess(context)) {
                        notificationRevision++
                        showNotificationCenter = true
                    } else {
                        toast(
                            if (hebrew) "יש לאשר למנעול גישה להתראות בהגדרות Android מחוץ לקיוסק."
                            else "Allow Manul notification access in Android Settings outside kiosk mode.",
                        )
                    }
                },
            )
        }

        if (tiles.isEmpty() && tileEnabled["volume"] != true && tileEnabled["brightness"] != true &&
            tileEnabled["media"] != true && tileEnabled["notifications"] != true &&
            tileEnabled["close_app"] != true && tileEnabled["power"] != true
        ) {
            Text(
                if (hebrew) "כל הבקרות כבויות בהגדרות הקיוסק."
                else "All controls are turned off in kiosk settings.",
                color = ManulPalette.secondaryText,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        tiles.chunked(2).forEach { rowTiles ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowTiles.forEach { tile ->
                    Box(Modifier.weight(1f)) { QsTileView(tile) }
                }
                if (rowTiles.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        if (tileEnabled["volume"] == true) {
            QsVolumeSlider(hebrew)
        }
        if (tileEnabled["brightness"] == true) {
            QsBrightnessSlider(hebrew)
        }

        if (tileEnabled["close_app"] == true || tileEnabled["power"] == true) {
            HorizontalDivider(color = ManulGlassBorder.copy(alpha = 0.6f))
        }

        if (tileEnabled["close_app"] == true) {
            QsActionRow(
                icon = Icons.Default.HighlightOff,
                title = if (hebrew) "סגירת אפליקציה" else "Close app",
                detail = closeAppDetail(context, preferences, hebrew),
                danger = false,
                locked = false,
            ) { closeKioskApp(context, preferences, hebrew) }
        }

        if (tileEnabled["power"] == true) {
            QsActionRow(
                icon = Icons.Default.PowerSettingsNew,
                title = if (hebrew) "כיבוי / אתחול" else "Power / reboot",
                detail = if (hebrew) "אתחול במנהל מכשיר · כיבוי בכפתור ההפעלה"
                else "Reboot as Device Owner · Power-off via power button",
                danger = false,
                locked = false,
                onClick = onPower,
            )
        }

    }

    if (showNotificationCenter) {
        val allActive = remember(notificationRevision) {
            ManulMediaNotificationListener.activeSnapshot()
                .filter { it.packageName != context.packageName }
                .sortedByDescending { it.postTime }
        }
        var allowedPackages by remember(notificationRevision) {
            mutableStateOf(preferences.getStringSet("stage9_notification_allowed_packages", emptySet()).orEmpty())
        }
        var filterConfigured by remember(notificationRevision) {
            mutableStateOf(preferences.getBoolean("stage9_notification_filter_configured", false))
        }
        // Radio/system prompts bypass the app filter and are not offered as
        // removable filter entries. This keeps pairing and Wi-Fi approval
        // notices visible even when the selected-app list is empty.
        val alwaysVisibleRadio = allActive.filter {
            isAlwaysVisibleRadioNotification(context, it.packageName)
        }
        val filterableNotifications = allActive.filterNot {
            isAlwaysVisibleRadioNotification(context, it.packageName)
        }
        val knownPackages = filterableNotifications.map { it.packageName }.distinct()
        val active = (alwaysVisibleRadio + filterableNotifications.filter {
            !filterConfigured || it.packageName in allowedPackages
        }).distinctBy { it.key }.sortedByDescending { it.postTime }
        AlertDialog(
            onDismissRequest = { showNotificationCenter = false },
            title = { Text(if (hebrew) "מרכז התראות" else "Notification center") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (knownPackages.isNotEmpty()) {
                        Text(if (hebrew) "סינון לפי אפליקציה" else "Filter by app")
                        knownPackages.forEach { packageName ->
                            val appLabel = runCatching {
                                context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(packageName, 0)).toString()
                            }.getOrDefault(packageName)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(appLabel, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Switch(
                                    checked = !filterConfigured || packageName in allowedPackages,
                                    onCheckedChange = { enabled ->
                                        val current = if (filterConfigured) allowedPackages else knownPackages.toSet()
                                        val next = if (enabled) current + packageName else current - packageName
                                        allowedPackages = next
                                        filterConfigured = true
                                        preferences.edit()
                                            .putStringSet("stage9_notification_allowed_packages", next)
                                            .putBoolean("stage9_notification_filter_configured", true)
                                            .apply()
                                    },
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                    if (active.isEmpty()) {
                        Text(if (hebrew) "אין התראות פעילות מהאפליקציות שנבחרו." else "No active notifications from selected apps.")
                    } else active.forEach { item ->
                        val extras = item.notification.extras
                        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                            ?.takeIf { it.isNotBlank() } ?: item.packageName
                        val body = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                        val bluetoothApproval = isBluetoothPairingNotification(item)
                        val approvalActions = item.notification.actions.orEmpty()
                            .filter { isBluetoothApprovalAction(it.title) }
                        Column(
                            Modifier.fillMaxWidth().clip(ManulShapes.small)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .then(
                                    if (bluetoothApproval && item.notification.contentIntent != null) {
                                        Modifier.clickable {
                                            runCatching { item.notification.contentIntent?.send() }
                                        }
                                    } else Modifier
                                )
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(title, fontWeight = FontWeight.SemiBold)
                            if (body.isNotBlank()) Text(body, style = MaterialTheme.typography.bodySmall)
                            Text(
                                runCatching {
                                    context.packageManager.getApplicationLabel(
                                        context.packageManager.getApplicationInfo(item.packageName, 0),
                                    ).toString()
                                }.getOrDefault(item.packageName),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                            )
                            if (bluetoothApproval && approvalActions.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    approvalActions.forEach { action ->
                                        TextButton(onClick = {
                                            runCatching { action.actionIntent.send() }
                                        }) {
                                            Text(action.title?.toString().orEmpty())
                                        }
                                    }
                                }
                            } else if (bluetoothApproval && item.notification.contentIntent != null) {
                                Text(
                                    if (hebrew) "לחץ לפתיחת אישור החיבור" else "Tap to open the connection approval",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showNotificationCenter = false }) {
                    Text(if (hebrew) "סגירה" else "Close")
                }
            },
        )
    }
}

internal const val LAST_LAUNCHED_PACKAGE = "stage9_last_launched_package"

/** Records the app most recently opened from a Manul launcher. */
internal fun recordLastLaunched(preferences: SharedPreferences, packageName: String) {
    if (packageName.isNotBlank()) {
        preferences.edit().putString(LAST_LAUNCHED_PACKAGE, packageName).apply()
    }
}

private fun closeAppTarget(context: Context, preferences: SharedPreferences): String {
    // The target depends on the running mode: the single-app target only
    // in single mode; in console/multi the last app opened from the
    // launcher. Previously the (possibly stale) single-app target was
    // closed from every mode.
    val target = if (ManulHomeLauncher.isSingleMode(preferences)) {
        ManulHomeLauncher.effectiveSingleKioskTarget(preferences)
    } else {
        preferences.getString(LAST_LAUNCHED_PACKAGE, null).orEmpty()
    }
    return target.takeIf { it.isNotBlank() && it != context.packageName }.orEmpty()
}

private fun closeAppDetail(context: Context, preferences: SharedPreferences, hebrew: Boolean): String {
    val target = closeAppTarget(context, preferences)
    if (target.isBlank()) {
        return if (hebrew) "אין אפליקציית קיוסק פעילה לסגירה" else "No active kiosk app to close"
    }
    val label = runCatching {
        val info = context.packageManager.getApplicationInfo(target, 0)
        context.packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(target)
    return if (hebrew) "סגירת $label" else "Close $label"
}

private fun closeKioskApp(context: Context, preferences: SharedPreferences, hebrew: Boolean) {
    val target = closeAppTarget(context, preferences)
    if (target.isBlank()) {
        Toast.makeText(
            context,
            if (hebrew) "אין אפליקציית קיוסק פעילה לסגירה." else "No active kiosk app to close.",
            Toast.LENGTH_LONG,
        ).show()
        return
    }
    try {
        // The shade sits over the launcher, so the kiosk app is in the
        // background; this is the strongest close a regular app may do.
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
            .killBackgroundProcesses(target)
        Toast.makeText(
            context,
            if (hebrew) "בקשת סגירה נשלחה לאפליקציה." else "Close requested for the app.",
            Toast.LENGTH_SHORT,
        ).show()
    } catch (security: SecurityException) {
        QuickTileSupport.logFailure(
            context, "סגירת אפליקציה", false,
            "killBackgroundProcesses נדחה", security,
        )
        Toast.makeText(
            context,
            if (hebrew) "Android דחתה את סגירת האפליקציה. הפרטים נרשמו ביומן התקלות."
            else "Android denied closing the app. Details were logged.",
            Toast.LENGTH_LONG,
        ).show()
    }
}

@Composable
private fun QsTileView(tile: QsTile) {
    Column(
        Modifier.fillMaxWidth()
            .clip(ManulShapes.large)
            .background(
                if (tile.active) {
                    Brush.linearGradient(
                        listOf(
                            ManulPalette.primary.copy(alpha = 0.55f),
                            ManulPalette.secondary.copy(alpha = 0.45f),
                        ),
                    )
                } else {
                    Brush.linearGradient(
                        listOf(
                            ManulPalette.surfaceSecondary.copy(alpha = 0.55f),
                            ManulPalette.surface.copy(alpha = 0.45f),
                        ),
                    )
                },
            )
            .border(
                1.dp,
                if (tile.active) ManulPalette.primary.copy(alpha = 0.9f)
                else ManulGlassBorder,
                ManulShapes.large,
            )
            .controllerActivation(tile.onClick)
            .stageNineFocusRing()
            .focusable()
            .clickable(onClick = tile.onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .background(
                        if (tile.active) {
                            Brush.linearGradient(listOf(ManulPalette.primary, ManulPalette.secondary))
                        } else {
                            Brush.linearGradient(listOf(ManulPalette.steel, ManulPalette.surfaceSecondary))
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(tile.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(21.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    tile.title,
                    color = ManulPalette.text,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    tile.detail,
                    color = ManulPalette.secondaryText,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (tile.secondaryLabel != null && tile.onSecondary != null) {
            Text(
                tile.secondaryLabel,
                color = ManulPalette.steelLight,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(ManulShapes.small)
                    .controllerActivation(tile.onSecondary)
                    .stageNineFocusRing()
                    .focusable()
                    .clickable(onClick = tile.onSecondary)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun QsActionRow(
    icon: ImageVector,
    title: String,
    detail: String,
    danger: Boolean,
    locked: Boolean,
    onClick: () -> Unit,
) {
    val accent = if (danger) ManulPalette.danger else ManulPalette.primary
    Row(
        Modifier.fillMaxWidth()
            .clip(ManulShapes.medium)
            .background(
                Brush.linearGradient(
                    listOf(
                        ManulPalette.surfaceSecondary.copy(alpha = 0.55f),
                        ManulPalette.surface.copy(alpha = 0.45f),
                    ),
                ),
            )
            .border(1.5.dp, ManulGlassBorder, ManulShapes.medium)
            .controllerActivation(onClick)
            .stageNineFocusRing()
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(Brush.linearGradient(listOf(accent, ManulPalette.secondary))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(23.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                color = ManulPalette.text,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(detail, color = ManulPalette.secondaryText, style = MaterialTheme.typography.bodySmall)
        }
        if (locked) {
            Icon(
                Icons.Default.Lock,
                contentDescription = null,
                tint = ManulPalette.steelLight,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun QsSliderRow(
    icon: ImageVector,
    label: String,
    value: Float,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = ManulPalette.steelLight, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                color = ManulPalette.text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            Slider(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                valueRange = 0f..100f,
                modifier = Modifier.stageNineFocusRing().focusable(),
            )
        }
        Text(
            "${value.toInt()}%",
            color = ManulPalette.secondaryText,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun QsVolumeSlider(hebrew: Boolean) {
    val context = LocalContext.current
    val audio = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val maxVolume = remember(audio) {
        audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    }
    var volume by remember {
        mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / maxVolume)
    }
    QsSliderRow(
        icon = Icons.Default.VolumeUp,
        label = if (hebrew) "עוצמת שמע" else "Volume",
        value = volume,
        enabled = true,
    ) { value ->
        val target = (value * maxVolume / 100f).toInt().coerceIn(0, maxVolume)
        if (QuickTileSupport.hasRestriction(context, UserManager.DISALLOW_ADJUST_VOLUME)) {
            QuickTileSupport.logFailure(
                context, "עוצמת שמע", null,
                "DISALLOW_ADJUST_VOLUME פעיל (נעילת עוצמת קול)",
            )
            Toast.makeText(
                context,
                if (hebrew) "שינוי עוצמת קול נעול בהגנה פעילה. כבו את נעילת העוצמה בהגדרות עם סיסמת מנהל."
                else "Volume adjustment is locked by an active protection. Turn the volume lock off in settings with the master password.",
                Toast.LENGTH_LONG,
            ).show()
        } else {
            val applied = runCatching {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            }.onFailure { error ->
                QuickTileSupport.logFailure(
                    context, "עוצמת שמע", null, "setStreamVolume נדחה", error,
                )
            }.getOrNull()
            if (applied != null && applied != target) {
                QuickTileSupport.logFailure(
                    context, "עוצמת שמע", null,
                    "העוצמה לא אומתה אחרי השינוי ($applied במקום $target)",
                )
            }
            volume = if (applied != null) applied * 100f / maxVolume else volume
        }
    }
}

private fun restoreBrightnessSnapshot(context: Context, mode: Int?, value: Int?) {
    // Restore through the same owner path that may have written the
    // snapshot; Settings.System.putInt alone silently fails for an owner
    // without the WRITE_SETTINGS app-op.
    val ownerRestored = QuickTileSupport.isOwner(context) && runCatching {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as DevicePolicyManager
        if (value != null) {
            dpm.setSystemSetting(
                manulAdminComponent(context),
                Settings.System.SCREEN_BRIGHTNESS,
                value.coerceIn(1, 255).toString(),
            )
        }
        if (mode != null) {
            dpm.setSystemSetting(
                manulAdminComponent(context),
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                mode.toString(),
            )
        }
        true
    }.getOrDefault(false)
    if (!ownerRestored) {
        runCatching {
            if (value != null) {
                Settings.System.putInt(
                    context.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    value.coerceIn(1, 255),
                )
            }
            if (mode != null) {
                Settings.System.putInt(
                    context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, mode,
                )
            }
        }
    }
}

@Composable
private fun QsBrightnessSlider(hebrew: Boolean) {
    val context = LocalContext.current
    var brightness by remember {
        mutableFloatStateOf(
            runCatching {
                Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100f / 255f
            }.getOrDefault(50f),
        )
    }
    // Brightness is in the DevicePolicyManager.setSystemSetting
    // whitelist, so an owner can set it with no WRITE_SETTINGS grant.
    // The old tile only tried to grant itself WRITE_SETTINGS (a special
    // app-op the owner API cannot give) and stayed disabled.
    var canWrite by remember {
        mutableStateOf(
            Settings.System.canWrite(context) || QuickTileSupport.isOwner(context),
        )
    }
    LaunchedEffect(Unit) {
        if (!canWrite) {
            canWrite = QuickTileSupport.ensureWriteSettings(context) ||
                QuickTileSupport.isOwner(context)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        QsSliderRow(
            icon = Icons.Default.BrightnessMedium,
            label = if (hebrew) "בהירות" else "Brightness",
            value = brightness,
            enabled = canWrite,
        ) { value ->
            if (Settings.System.canWrite(context) || QuickTileSupport.isOwner(context)) {
                // Snapshot mode+value first: forcing manual mode and then
                // failing the brightness write used to leave auto
                // brightness permanently off with no way back.
                val previousMode = runCatching {
                    Settings.System.getInt(
                        context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    )
                }.getOrNull()
                val previousValue = runCatching {
                    Settings.System.getInt(
                        context.contentResolver, Settings.System.SCREEN_BRIGHTNESS,
                    )
                }.getOrNull()
                try {
                    val target = (value * 255f / 100f).toInt().coerceIn(1, 255)
                    val ownerWrite = QuickTileSupport.isOwner(context) && runCatching {
                        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
                            as DevicePolicyManager
                        dpm.setSystemSetting(
                            manulAdminComponent(context),
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL.toString(),
                        )
                        dpm.setSystemSetting(
                            manulAdminComponent(context),
                            Settings.System.SCREEN_BRIGHTNESS,
                            target.toString(),
                        )
                        true
                    }.getOrDefault(false)
                    if (!ownerWrite) {
                        // Manual mode, or auto-brightness would immediately
                        // override the slider — same as system Quick Settings.
                        check(
                            Settings.System.putInt(
                                context.contentResolver,
                                Settings.System.SCREEN_BRIGHTNESS_MODE,
                                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
                            ),
                        ) { "Brightness mode not applied" }
                        check(
                            Settings.System.putInt(
                                context.contentResolver,
                                Settings.System.SCREEN_BRIGHTNESS,
                                target,
                            ),
                        ) { "Brightness not applied" }
                    }
                    // Read-back before claiming the new value.
                    check(
                        Settings.System.getInt(
                            context.contentResolver, Settings.System.SCREEN_BRIGHTNESS,
                        ) == target,
                    ) { "Brightness not applied" }
                    brightness = value
                } catch (security: SecurityException) {
                    restoreBrightnessSnapshot(context, previousMode, previousValue)
                    Toast.makeText(
                        context,
                        security.localizedMessage ?: "Brightness change denied",
                        Toast.LENGTH_LONG,
                    ).show()
                } catch (failure: IllegalStateException) {
                    restoreBrightnessSnapshot(context, previousMode, previousValue)
                    Toast.makeText(
                        context,
                        failure.localizedMessage ?: "Brightness not applied",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
        if (!canWrite) {
            // Granting write access lives in Android Settings; never open
            // it from the kiosk without an admin.
            Text(
                if (hebrew) "חסרה הרשאת שינוי הגדרות מערכת. צאו עם סיסמת מנהל > כל ההרשאות > שינוי הגדרות מערכת, אשרו וחזרו."
                else "Modify system settings is missing. Exit with the master password > All permissions > Modify system settings, grant it and return.",
                color = ManulPalette.secondaryText,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun qsHasMediaListenerAccess(context: Context, component: ComponentName): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        "enabled_notification_listeners",
    ).orEmpty()
    return enabled.split(':').any { ComponentName.unflattenFromString(it) == component }
}

/** Compact media card for the floating shade. */
@Composable
private fun QsMediaCard(hebrew: Boolean) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mediaComponent = remember(context) {
        ComponentName(context, ManulMediaNotificationListener::class.java)
    }
    var mediaAccess by remember(mediaComponent) {
        mutableStateOf(qsHasMediaListenerAccess(context, mediaComponent))
    }
    var mediaController by remember { mutableStateOf<MediaController?>(null) }
    var mediaRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner, mediaComponent) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                mediaAccess = qsHasMediaListenerAccess(context, mediaComponent)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(context, mediaAccess, mediaComponent) {
        if (!mediaAccess) {
            mediaController = null
            onDispose { }
        } else {
            val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            var registered = false
            val listener = MediaSessionManager.OnActiveSessionsChangedListener { sessions ->
                mediaController = sessions
                    ?.firstOrNull {
                        val state = it.playbackState?.state
                        state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
                    }
                    ?: sessions?.firstOrNull()
            }
            try {
                manager.addOnActiveSessionsChangedListener(listener, mediaComponent)
                registered = true
                mediaController = manager.getActiveSessions(mediaComponent).firstOrNull()
            } catch (security: SecurityException) {
                mediaAccess = false
                mediaController = null
            }
            onDispose {
                if (registered) manager.removeOnActiveSessionsChangedListener(listener)
            }
        }
    }
    DisposableEffect(mediaController) {
        val controller = mediaController
        val callback = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) { mediaRevision++ }
            override fun onPlaybackStateChanged(state: PlaybackState?) { mediaRevision++ }
        }
        runCatching { controller?.registerCallback(callback) }
        onDispose { runCatching { controller?.unregisterCallback(callback) } }
    }
    val title = remember(mediaController, mediaRevision) {
        mediaController?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
    }
    val artist = remember(mediaController, mediaRevision) {
        mediaController?.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
    }

    Column(
        Modifier.fillMaxWidth()
            .clip(ManulShapes.large)
            .background(
                Brush.linearGradient(
                    listOf(
                        ManulPalette.surfaceSecondary.copy(alpha = 0.65f),
                        ManulPalette.surface.copy(alpha = 0.55f),
                    ),
                ),
            )
            .border(1.5.dp, ManulGlassBorder, ManulShapes.large)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Default.MusicNote, contentDescription = null, tint = ManulPalette.steelLight, modifier = Modifier.size(22.dp))
            Text(
                if (hebrew) "נגן מדיה" else "Media player",
                color = ManulPalette.text,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
        }
        if (!mediaAccess) {
            Text(
                if (hebrew) "חסרה גישת התראות למדיה. צאו עם סיסמת מנהל > כל ההרשאות > גישת התראות, אשרו את מנעול וחזרו."
                else "Notification access for media is missing. Exit with the master password > All permissions > Notification access, grant Manul and return.",
                color = ManulPalette.secondaryText,
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            val controller = mediaController
            if (controller == null) {
                Text(
                    if (hebrew) "אין כרגע נגן פעיל." else "No active media session.",
                    color = ManulPalette.secondaryText,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    title.ifBlank { if (hebrew) "ניגון פעיל" else "Now playing" },
                    color = ManulPalette.text,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (artist.isNotBlank()) {
                    Text(
                        artist,
                        color = ManulPalette.secondaryText,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { runCatching { controller.transportControls.skipToPrevious() } },
                        modifier = Modifier.stageNineFocusRing().focusable(),
                    ) {
                        Icon(
                            Icons.Default.SkipPrevious,
                            contentDescription = if (hebrew) "הקודם" else "Previous",
                            tint = ManulPalette.text,
                        )
                    }
                    IconButton(
                        onClick = {
                            runCatching {
                                if (playing) controller.transportControls.pause()
                                else controller.transportControls.play()
                            }
                        },
                        modifier = Modifier.stageNineFocusRing().focusable(),
                    ) {
                        Icon(
                            if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (playing) {
                                if (hebrew) "השהיה" else "Pause"
                            } else {
                                if (hebrew) "ניגון" else "Play"
                            },
                            tint = ManulPalette.text,
                        )
                    }
                    IconButton(
                        onClick = { runCatching { controller.transportControls.skipToNext() } },
                        modifier = Modifier.stageNineFocusRing().focusable(),
                    ) {
                        Icon(
                            Icons.Default.SkipNext,
                            contentDescription = if (hebrew) "הבא" else "Next",
                            tint = ManulPalette.text,
                        )
                    }
                }
            }
        }
    }
}
