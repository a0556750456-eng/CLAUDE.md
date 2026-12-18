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
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.manul.lock.security.PasswordManager

/**
 * Floating kiosk-mode menu shown over every Manul launcher (console,
 * single-app and multi-app), in the approved blue-violet glass style.
 *
 * Security rule: switching mode or exiting from this menu ALWAYS requires
 * the kiosk PIN or the master password. There is no direct path: tapping an
 * option only opens the password gate, and the action runs solely after a
 * successful verification. When neither credential is set, the menu refuses
 * to switch/exit and points to Settings to set one first.
 */
private enum class KioskMenuAction(val modeKey: String?) {
    CONSOLE(ManulHomeLauncher.CONSOLE_ENABLED),
    SINGLE(ManulHomeLauncher.SINGLE_KIOSK_ACTIVE),
    MULTI(ManulHomeLauncher.MULTI_KIOSK_ACTIVE),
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

@Composable
internal fun KioskFloatingMenu(
    preferences: SharedPreferences,
    hebrew: Boolean,
    currentMode: String?,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val passwordManager = remember(preferences) {
        PasswordManager(EncryptedPasswordStore(preferences))
    }
    var expanded by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<KioskMenuAction?>(null) }
    var noPasswordNotice by remember { mutableStateOf(false) }

    fun runAction(action: KioskMenuAction) {
        try {
            if (action == KioskMenuAction.EXIT) {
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

    // Every switch/exit goes through the password gate. Nothing runs on tap.
    fun requestAction(action: KioskMenuAction) {
        expanded = false
        if (!passwordManager.hasKioskPin && !passwordManager.hasMasterPassword) {
            noPasswordNotice = true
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
                    if (hebrew) "יציאה מקיוסק — סיסמת קיוסק או מנהל" else "Exit kiosk — kiosk or master password"
                else ->
                    if (hebrew) "מעבר מצב — סיסמת קיוסק או מנהל" else "Switch mode — kiosk or master password"
            },
            hebrew = hebrew,
            initialNumeric = passwordManager.hasKioskPin,
            onDismiss = { pendingAction = null },
            onSubmit = { secret, _ ->
                val lockMillis = minOf(
                    if (passwordManager.hasKioskPin) passwordManager.kioskLockRemainingMillis() else Long.MAX_VALUE,
                    if (passwordManager.hasMasterPassword) passwordManager.masterLockRemainingMillis() else Long.MAX_VALUE,
                )
                when {
                    lockMillis > 0L -> {
                        val seconds = (lockMillis + 999L) / 1000L
                        if (hebrew) "יותר מדי ניסיונות. נסו שוב בעוד $seconds שניות."
                        else "Too many attempts. Try again in $seconds seconds."
                    }
                    (passwordManager.hasKioskPin && passwordManager.verifyKioskPin(secret)) ||
                        (passwordManager.hasMasterPassword && passwordManager.verifyMasterPassword(secret)) -> {
                        pendingAction = null
                        runAction(action)
                        null
                    }
                    else -> if (hebrew) "סיסמה שגויה." else "Wrong password."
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
                        "מהתפריט הצף אי אפשר לעבור מצב או לצאת בלי סיסמת קיוסק או מנהל, ועדיין לא הוגדרה סיסמה. הגדירו סיסמה בהגדרות ואז נסו שוב."
                    } else {
                        "Switching or exiting from the floating menu requires a kiosk or master password, and none is set yet. Set one in Settings, then try again."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = { noPasswordNotice = false; onOpenSettings() }) {
                    Text(if (hebrew) "פתיחת הגדרות" else "Open Settings")
                }
            },
            dismissButton = {
                TextButton(onClick = { noPasswordNotice = false }) {
                    Text(if (hebrew) "ביטול" else "Cancel")
                }
            },
        )
    }
}

@Composable
private fun KioskMenuPanel(
    hebrew: Boolean,
    currentMode: String?,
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
                    if (hebrew) "מעבר ויציאה עם סיסמת קיוסק או מנהל" else "Switch and exit with kiosk or master password",
                    color = ManulPalette.secondaryText,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Icon(Icons.Default.Lock, contentDescription = null, tint = ManulPalette.steelLight, modifier = Modifier.size(18.dp))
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
            icon = Icons.Default.ExitToApp,
            title = if (hebrew) "יציאה בטוחה" else "Safe exit",
            detail = if (hebrew) "שחרור הצמדה וחזרה לבית הרגיל" else "Release pinning and return to normal Home",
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
