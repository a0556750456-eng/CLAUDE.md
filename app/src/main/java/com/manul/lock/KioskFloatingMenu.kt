package com.manul.lock

import android.content.SharedPreferences
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import com.manul.lock.security.PasswordCredential
import com.manul.lock.security.PasswordManager

/**
 * Floating kiosk-mode menu shown over every Manul launcher (console,
 * single-app and multi-app), in the approved blue-violet glass style.
 *
 * Security rules: switching mode, opening settings or exiting from this
 * menu ALWAYS requires a password. There is no direct path: tapping an
 * option only opens the password gate, and the action runs solely after a
 * successful verification.
 *
 * Rights differ by credential:
 * - Master (admin) password: switch modes, safe-exit, and a choice of
 *   kiosk settings or the main settings outside the kiosk.
 * - Kiosk PIN: switch between kiosk modes and open kiosk settings ONLY.
 *   It can never safe-exit or reach the main settings.
 *
 * When neither credential is set, the menu refuses every action.
 */
private enum class KioskMenuAction(val modeKey: String?) {
    CONSOLE(ManulHomeLauncher.CONSOLE_ENABLED),
    SINGLE(ManulHomeLauncher.SINGLE_KIOSK_ACTIVE),
    MULTI(ManulHomeLauncher.MULTI_KIOSK_ACTIVE),
    SETTINGS(null),
    EXIT(null),
}

private data class KioskMenuEntry(
    val action: KioskMenuAction,
    val mode: String?,
    val icon: ImageVector,
    val titleHe: String,
    val titleEn: String,
    val detailHe: String,
    val detailEn: String,
)

private val kioskMenuEntries = listOf(
    KioskMenuEntry(
        KioskMenuAction.CONSOLE, ManulHomeLauncher.MODE_CONSOLE, Icons.Default.SportsEsports,
        "מצב קונסולה", "Console mode",
        "שורת אפליקציות ומשחקים במסך מלא", "Full-screen row of apps and games",
    ),
    KioskMenuEntry(
        KioskMenuAction.SINGLE, ManulHomeLauncher.MODE_SINGLE, Icons.Default.PhoneAndroid,
        "קיוסק לאפליקציה אחת", "Single-app kiosk",
        "אפליקציה או אתר אחד נעול", "One locked app or website",
    ),
    KioskMenuEntry(
        KioskMenuAction.MULTI, ManulHomeLauncher.MODE_MULTI, Icons.Default.Apps,
        "קיוסק לכמה אפליקציות", "Multi-app kiosk",
        "רק האפליקציות שאושרו", "Only the approved apps",
    ),
)


/**
 * Icons the admin can add to the floating menu from kiosk settings
 * ("הוספת אייקונים לתפריט הצף") before entering console/kiosk mode.
 * Only icons explicitly enabled there appear in the floating menu inside
 * the mode; anything not enabled is absent. Keys reuse the existing
 * quick-shade tile preferences so the shade and the floating menu agree,
 * and the default is OFF: nothing shows until it is switched on.
 * Tapping an enabled icon is an allowed in-mode control and needs no
 * password; switching mode, settings and exit stay password-gated.
 */
internal data class KioskFloatingIcon(
    val key: String,
    val icon: ImageVector,
    val titleHe: String,
    val titleEn: String,
)

internal val kioskFloatingIcons = listOf(
    KioskFloatingIcon("wifi", Icons.Default.Wifi, "Wi-Fi", "Wi-Fi"),
    KioskFloatingIcon("bluetooth", Icons.Default.Bluetooth, "Bluetooth", "Bluetooth"),
    KioskFloatingIcon("location", Icons.Default.LocationOn, "מיקום", "Location"),
    KioskFloatingIcon("flashlight", Icons.Default.FlashlightOn, "פנס", "Flashlight"),
    KioskFloatingIcon("cellular", Icons.Default.SignalCellularAlt, "רשת סלולרית", "Cellular"),
    KioskFloatingIcon("dnd", Icons.Default.NotificationsOff, "נא לא להפריע", "Do Not Disturb"),
    KioskFloatingIcon("brightness", Icons.Default.Brightness6, "בהירות", "Brightness"),
    KioskFloatingIcon("volume", Icons.Default.VolumeUp, "עוצמת שמע", "Volume"),
    KioskFloatingIcon("media", Icons.Default.MusicNote, "מדיה", "Media"),
)

internal fun kioskFloatingIconEnabled(preferences: SharedPreferences, key: String): Boolean =
    preferences.getBoolean("stage9_qs_tile_$key", false)

internal fun enabledKioskFloatingIcons(preferences: SharedPreferences): List<KioskFloatingIcon> =
    kioskFloatingIcons.filter { kioskFloatingIconEnabled(preferences, it.key) }

@Composable
internal fun KioskFloatingMenu(
    preferences: SharedPreferences,
    hebrew: Boolean,
    currentMode: String?,
    onOpenKioskSettings: (restricted: Boolean) -> Unit,
    onOpenMainSettings: () -> Unit,
    onFloatingIcon: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val passwordManager = remember(preferences) {
        PasswordManager(EncryptedPasswordStore(preferences))
    }
    var expanded by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<KioskMenuAction?>(null) }
    var noPasswordNotice by remember { mutableStateOf(false) }
    var masterSettingsChoice by remember { mutableStateOf(false) }
    var iconsRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key?.startsWith("stage9_qs_tile_") == true) iconsRevision++
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val enabledIcons = remember(iconsRevision) { enabledKioskFloatingIcons(preferences) }

    fun runAction(action: KioskMenuAction) {
        try {
            if (action == KioskMenuAction.SETTINGS) {
                // Settings navigation is handled by the password gate, never here.
                return
            } else if (action == KioskMenuAction.EXIT) {
                ManulHomeLauncher.exitAll(context, preferences)
            } else {
                ManulHomeLauncher.setMode(context, preferences, action.modeKey!!, true)
            }
        } catch (failure: SecurityException) {
            Toast.makeText(context, failure.localizedMessage ?: "Unable to switch kiosk mode.", Toast.LENGTH_LONG).show()
        } catch (failure: IllegalStateException) {
            Toast.makeText(context, failure.localizedMessage ?: "Unable to switch kiosk mode.", Toast.LENGTH_LONG).show()
        } catch (failure: android.content.ActivityNotFoundException) {
            Toast.makeText(context, failure.localizedMessage ?: "No Home app is available.", Toast.LENGTH_LONG).show()
        }
    }

    // Every switch/settings/exit goes through the password gate. Nothing
    // runs on tap. Safe exit is admin-only, so without a master password
    // there is nothing to verify against and the menu refuses outright.
    fun requestAction(action: KioskMenuAction) {
        expanded = false
        if (!passwordManager.hasKioskPin && !passwordManager.hasMasterPassword) {
            noPasswordNotice = true
        } else if (action == KioskMenuAction.EXIT && !passwordManager.hasMasterPassword) {
            Toast.makeText(
                context,
                if (hebrew) "יציאה החוצה אפשרית רק עם סיסמת מנהל, ועדיין לא הוגדרה סיסמת מנהל."
                else "Exiting is only possible with the master password, and none is set yet.",
                Toast.LENGTH_LONG,
            ).show()
        } else {
            pendingAction = action
        }
    }

    BackHandler(enabled = expanded) { expanded = false }

    Box(modifier.fillMaxSize()) {
        if (expanded) {
            Box(
                Modifier.fillMaxSize()
                    .background(ManulPalette.scrim.copy(alpha = 0.55f))
                    .clickable { expanded = false },
            )
        }

        Column(
            Modifier.align(Alignment.BottomEnd).padding(18.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + scaleIn(initialScale = 0.92f) + slideInVertically { it / 4 },
                exit = fadeOut() + scaleOut(targetScale = 0.92f) + slideOutVertically { it / 4 },
            ) {
                KioskMenuPanel(
                    hebrew = hebrew,
                    currentMode = currentMode,
                    enabledIcons = enabledIcons,
                    onFloatingIcon = { key -> expanded = false; onFloatingIcon(key) },
                    onSelect = ::requestAction,
                )
            }

            // Floating glass pill that opens/closes the menu.
            Row(
                Modifier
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
                    .border(1.dp, ManulGlassBorder, ManulShapes.large)
                    .controllerActivation { expanded = !expanded }
                    .stageNineFocusRing()
                    .focusable()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    if (expanded) Icons.Default.Close else Icons.Default.GridView,
                    contentDescription = if (hebrew) "תפריט מצבי קיוסק" else "Kiosk modes menu",
                    tint = ManulPalette.text,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    if (hebrew) "מצבי קיוסק" else "Kiosk modes",
                    color = ManulPalette.text,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                Icon(
                    Icons.Default.Lock,
                    contentDescription = null,
                    tint = ManulPalette.steelLight,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }

    pendingAction?.let { action ->
        PasswordModal(
            title = when (action) {
                KioskMenuAction.EXIT ->
                    if (hebrew) "יציאה מקיוסק — סיסמת מנהל בלבד" else "Exit kiosk — master password only"
                KioskMenuAction.SETTINGS ->
                    if (hebrew) "הגדרות — סיסמת קיוסק או מנהל" else "Settings — kiosk or master password"
                else ->
                    if (hebrew) "מעבר מצב — סיסמת קיוסק או מנהל" else "Switch mode — kiosk or master password"
            },
            hebrew = hebrew,
            initialNumeric = passwordManager.hasKioskPin,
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
                } else when (passwordManager.verifyMasterOrKiosk(secret)) {
                    PasswordCredential.MASTER -> {
                        pendingAction = null
                        when (action) {
                            // Admin chooses: kiosk settings or main settings.
                            KioskMenuAction.SETTINGS -> masterSettingsChoice = true
                            else -> runAction(action)
                        }
                        null
                    }
                    PasswordCredential.KIOSK -> when (action) {
                        // Kiosk PIN goes only to kiosk settings (restricted
                        // session: no main settings, no safe exit inside).
                        KioskMenuAction.SETTINGS -> {
                            pendingAction = null
                            onOpenKioskSettings(true)
                            null
                        }
                        KioskMenuAction.EXIT ->
                            if (hebrew) "סיסמת קיוסק לא יכולה לצאת החוצה. יציאה אפשרית רק עם סיסמת מנהל."
                            else "The kiosk PIN cannot exit. Exiting requires the master password."
                        else -> {
                            pendingAction = null
                            runAction(action)
                            null
                        }
                    }
                    null -> if (hebrew) "סיסמה שגויה." else "Wrong password."
                }
            },
        )
    }

    if (noPasswordNotice) {
        AlertDialog(
            onDismissRequest = { noPasswordNotice = false },
            icon = { Icon(Icons.Default.Lock, contentDescription = null) },
            title = { Text(if (hebrew) "נדרשת סיסמה" else "Password required") },
            text = {
                Text(
                    if (hebrew) {
                        "מהתפריט הצף אי אפשר לעבור מצב, לפתוח הגדרות או לצאת בלי סיסמת קיוסק או מנהל, ועדיין לא הוגדרה סיסמה. הגדירו סיסמה בהגדרות הראשיות ואז נסו שוב."
                    } else {
                        "Switching, opening settings or exiting from the floating menu requires a kiosk or master password, and none is set yet. Set one in the main settings, then try again."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = { noPasswordNotice = false }) {
                    Text(if (hebrew) "הבנתי" else "Got it")
                }
            },
        )
    }

    if (masterSettingsChoice) {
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
}

@Composable
private fun KioskMenuPanel(
    hebrew: Boolean,
    currentMode: String?,
    enabledIcons: List<KioskFloatingIcon>,
    onFloatingIcon: (String) -> Unit,
    onSelect: (KioskMenuAction) -> Unit,
) {
    Column(
        Modifier
            .widthIn(min = 280.dp, max = 340.dp)
            .shadow(24.dp, ManulShapes.extraLarge, clip = false)
            .clip(ManulShapes.extraLarge)
            .background(
                Brush.linearGradient(
                    listOf(
                        ManulPalette.surface.copy(alpha = 0.94f),
                        ManulPalette.primaryContainer.copy(alpha = 0.90f),
                        ManulPalette.navyRaised.copy(alpha = 0.94f),
                    ),
                ),
            )
            .border(1.dp, ManulGlassBorder, ManulShapes.extraLarge)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(ManulPalette.primary, ManulPalette.secondary))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.GridView, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    if (hebrew) "מצבי קיוסק" else "Kiosk modes",
                    color = ManulPalette.text,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (hebrew) "מנהל: הכול · קיוסק: מצבים והגדרות קיוסק בלבד" else "Admin: everything · Kiosk: modes and kiosk settings only",
                    color = ManulPalette.secondaryText,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Icon(Icons.Default.Lock, contentDescription = null, tint = ManulPalette.steelLight, modifier = Modifier.size(18.dp))
        }

        // Only icons enabled in kiosk settings appear here; if none were
        // enabled, this whole section is absent from the floating menu.
        if (enabledIcons.isNotEmpty()) {
            Text(
                if (hebrew) "אייקונים שהופעלו בהגדרות קיוסק" else "Icons enabled in kiosk settings",
                color = ManulPalette.secondaryText,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            enabledIcons.chunked(4).forEach { rowIcons ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowIcons.forEach { item ->
                        Column(
                            Modifier.weight(1f)
                                .clip(ManulShapes.medium)
                                .background(ManulPalette.surfaceSecondary.copy(alpha = 0.55f))
                                .border(1.dp, ManulGlassBorder.copy(alpha = 0.55f), ManulShapes.medium)
                                .controllerActivation { onFloatingIcon(item.key) }
                                .stageNineFocusRing()
                                .focusable()
                                .clickable { onFloatingIcon(item.key) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(item.icon, contentDescription = null, tint = ManulPalette.text, modifier = Modifier.size(24.dp))
                            Text(
                                if (hebrew) item.titleHe else item.titleEn,
                                color = ManulPalette.text,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    repeat(4 - rowIcons.size) { Box(Modifier.weight(1f)) }
                }
            }
            HorizontalDivider(color = ManulGlassBorder.copy(alpha = 0.6f))
        }

        kioskMenuEntries.forEach { entry ->
            KioskMenuRow(
                icon = entry.icon,
                title = if (hebrew) entry.titleHe else entry.titleEn,
                detail = if (hebrew) entry.detailHe else entry.detailEn,
                active = currentMode == entry.mode,
                activeLabel = if (hebrew) "פעיל" else "Active",
                danger = false,
            ) { onSelect(entry.action) }
        }

        HorizontalDivider(color = ManulGlassBorder.copy(alpha = 0.6f))

        KioskMenuRow(
            icon = Icons.Default.Settings,
            title = if (hebrew) "הגדרות" else "Settings",
            detail = if (hebrew) "מנהל בוחר קיוסק או ראשי · קיוסק רק קיוסק"
            else "Admin chooses kiosk or main · Kiosk only kiosk",
            active = false,
            activeLabel = "",
            danger = false,
        ) { onSelect(KioskMenuAction.SETTINGS) }

        KioskMenuRow(
            icon = Icons.Default.ExitToApp,
            title = if (hebrew) "יציאה בטוחה" else "Safe exit",
            detail = if (hebrew) "סיסמת מנהל בלבד · חזרה לבית הרגיל" else "Master password only · Return to normal Home",
            active = false,
            activeLabel = "",
            danger = true,
        ) { onSelect(KioskMenuAction.EXIT) }
    }
}

@Composable
private fun KioskMenuRow(
    icon: ImageVector,
    title: String,
    detail: String,
    active: Boolean,
    activeLabel: String,
    danger: Boolean,
    onClick: () -> Unit,
) {
    val accent = if (danger) ManulPalette.danger else ManulPalette.primary
    Row(
        Modifier.fillMaxWidth()
            .clip(ManulShapes.medium)
            .background(
                if (active) {
                    Brush.linearGradient(
                        listOf(
                            ManulPalette.primary.copy(alpha = 0.38f),
                            ManulPalette.secondary.copy(alpha = 0.30f),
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
                if (active) ManulPalette.primary.copy(alpha = 0.85f) else ManulGlassBorder.copy(alpha = 0.55f),
                ManulShapes.medium,
            )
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
        if (active) {
            Row(
                Modifier.clip(ManulShapes.small)
                    .background(ManulPalette.primary.copy(alpha = 0.30f))
                    .border(1.dp, ManulPalette.primary.copy(alpha = 0.8f), ManulShapes.small)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Default.Check, contentDescription = null, tint = ManulPalette.text, modifier = Modifier.size(14.dp))
                Text(activeLabel, color = ManulPalette.text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
        }
    }
}
