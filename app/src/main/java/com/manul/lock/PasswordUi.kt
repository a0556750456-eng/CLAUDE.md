package com.manul.lock

import android.content.SharedPreferences
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.manul.lock.security.AppCenterAccess
import com.manul.lock.security.PasswordManager
import com.manul.lock.security.PasswordCredential
import com.manul.lock.security.PasswordStore
import com.manul.lock.security.QrGateTokenManager
import com.manul.lock.security.nfc.NfcSessionManager
import com.manul.lock.security.nfc.NfcSessionScope
import com.manul.lock.security.nfc.PlainNfcCardStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

internal class EncryptedPasswordStore(private val preferences: SharedPreferences) : PasswordStore {
    override fun getString(key: String): String? = preferences.getString("password_$key", null)
    override fun getBoolean(key: String): Boolean = preferences.getBoolean("password_$key", false)
    override fun putStrings(values: Map<String, String>) {
        val editor = preferences.edit()
        values.forEach { (key, value) -> editor.putString("password_$key", value) }
        check(editor.commit()) { "Could not save password settings." }
    }
    override fun putBoolean(key: String, value: Boolean) {
        check(preferences.edit().putBoolean("password_$key", value).commit()) {
            "Could not save password settings."
        }
    }
    override fun removeStrings(keys: Set<String>) {
        val editor = preferences.edit()
        keys.forEach { editor.remove("password_$it") }
        check(editor.commit()) { "Could not remove password settings." }
    }
    override fun updateAtomically(
        strings: Map<String, String>,
        booleans: Map<String, Boolean>,
        removals: Set<String>,
    ) {
        // Single editor, single commit: all-or-nothing on disk.
        val editor = preferences.edit()
        removals.forEach { editor.remove("password_$it") }
        strings.forEach { (key, value) -> editor.putString("password_$key", value) }
        booleans.forEach { (key, value) -> editor.putBoolean("password_$key", value) }
        check(editor.commit()) { "Could not save password settings." }
    }
}

/**
 * Deletes the separate app-lock password AND turns app lock off in one
 * committed editor. Order/atomicity matter: deleting the password first
 * and disabling second (separate writes) can crash in between and leave
 * apps gated with the separate password gone. Keys mirror
 * [EncryptedPasswordStore]'s "password_" prefix and [AppLockStore].
 */
internal fun deleteAppLockPasswordAndDisable(preferences: SharedPreferences) {
    val editor = preferences.edit()
    listOf("salt", "hash", "kdf_version", "failed_attempts", "locked_until")
        .forEach { editor.remove("password_applock_$it") }
    editor.putBoolean(AppLockStore.KEY_ENABLED, false)
    // Drop any legacy persisted unlock deadlines in the same commit.
    preferences.all.keys
        .filter { it.startsWith("app_lock_unlocked_until_") }
        .forEach { editor.remove(it) }
    check(editor.commit()) { "Could not delete the app-lock password." }
    AppLockStore.relockAll(preferences)
}

@Composable
internal fun PasswordModal(
    title: String,
    hebrew: Boolean,
    setup: Boolean = false,
    initialNumeric: Boolean = true,
    // Optional QR/NFC alternatives rendered inside the dialog; the caller
    // wires them to the same success path as a correct password.
    gateAlternatives: (@Composable () -> Unit)? = null,
    // Overlay windows have no Activity token for a Dialog. Inline mode
    // renders the same gate as a card inside the caller's window.
    inline: Boolean = false,
    onDismiss: () -> Unit,
    onSubmit: (String, String) -> String?,
) {
    var secret by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var numeric by remember { mutableStateOf(initialNumeric) }
    var error by remember { mutableStateOf<String?>(null) }
    val secretFocus = remember { FocusRequester() }
    val confirmationFocus = remember { FocusRequester() }
    fun submit() {
        error = try {
            if (secret.isEmpty()) {
                if (hebrew) "יש להזין סיסמה או קוד." else "Enter a password or PIN."
            } else {
                onSubmit(secret, confirmation)
            }
        } catch (failure: Exception) {
            // A store/KDF failure must surface as an error in the dialog,
            // never crash the gate the user is trying to pass.
            Log.e("PasswordModal", "Password submit failed", failure)
            if (hebrew) "שמירת/בדיקת הסיסמה נכשלה. נסו שוב." else "Password check failed. Try again."
        }
    }
    // Open straight on the numeric keyboard, ready to type.
    LaunchedEffect(Unit) { runCatching { secretFocus.requestFocus() } }
    // Backgrounding wipes whatever was typed: a half-entered (or fully
    // entered but unsubmitted) secret must not still be sitting in the
    // dialog when the app comes back. The dialog itself stays composed
    // so a QR camera/picker round-trip inside gateAlternatives can
    // still deliver its result.
    val modalLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(modalLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                secret = ""
                confirmation = ""
                visible = false
                error = null
            }
        }
        modalLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { modalLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        @Composable
        fun gateContent() {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it; error = null },
                        label = { Text(if (hebrew) "סיסמה או קוד" else "Password or PIN") },
                        singleLine = true,
                        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f).focusRequester(secretFocus),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password,
                            imeAction = if (setup) ImeAction.Next else ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { runCatching { confirmationFocus.requestFocus() } },
                            onDone = { submit() },
                        ),
                        trailingIcon = {
                            IconButton(onClick = { visible = !visible }) {
                                Icon(
                                    if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (visible) {
                                        if (hebrew) "הסתר" else "Hide"
                                    } else if (hebrew) "הצג" else "Show",
                                )
                            }
                        },
                    )
                    IconButton(onClick = { numeric = !numeric }) {
                        Icon(
                            Icons.Default.Keyboard,
                            contentDescription = if (numeric) {
                                if (hebrew) "הסיסמה כוללת אותיות" else "Password has letters"
                            } else {
                                if (hebrew) "מקלדת מספרים" else "Numeric keyboard"
                            },
                        )
                    }
                    }
                    if (setup) {
                        OutlinedTextField(
                            value = confirmation,
                            onValueChange = { confirmation = it; error = null },
                            label = { Text(if (hebrew) "הקלדה חוזרת" else "Enter again") },
                            singleLine = true,
                            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.focusRequester(confirmationFocus),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                        )
                    }
                    if (!setup) gateAlternatives?.invoke()
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
        }
        if (inline) {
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Lock, contentDescription = null)
                            Text(title, Modifier.padding(start = 8.dp))
                        }
                        gateContent()
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = onDismiss) {
                                Text(if (hebrew) "ביטול" else "Cancel")
                            }
                            TextButton(onClick = { submit() }) {
                                Text(if (hebrew) "אישור" else "Confirm")
                            }
                        }
                    }
                }
            }
        } else {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = { Icon(Icons.Default.Lock, contentDescription = null) },
                title = { Text(title) },
                text = { gateContent() },
                confirmButton = {
                    TextButton(onClick = { submit() }) {
                        Text(if (hebrew) "אישור" else "Confirm")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text(if (hebrew) "ביטול" else "Cancel") }
                },
            )
        }
    }
}

internal const val LAUNCHER_MODE_OPTIONS_VISIBLE = "launcher_mode_options_visible"
internal const val CONSOLE_MODE_OPTION_VISIBLE = "console_mode_option_visible"
internal const val MULTI_KIOSK_OPTION_VISIBLE = "multi_kiosk_option_visible"
internal const val SINGLE_KIOSK_OPTION_VISIBLE = "single_kiosk_option_visible"

@Composable
internal fun PasswordSettings(
    manager: PasswordManager,
    preferences: SharedPreferences,
    hebrew: Boolean,
    // True when the entry gate just verified the master password for this
    // visit (password-settings entry block); avoids asking twice in a row.
    entryVerified: Boolean = false,
) {
    var revision by remember { mutableStateOf(0) }
    var authorized by remember { mutableStateOf(!manager.hasMasterPassword || entryVerified) }
    // True only while authorization came from "no master password yet"
    // rather than a verification; a master appearing meanwhile (remote
    // or another screen) must revoke that free pass on resume.
    var authorizedWithoutMaster by remember { mutableStateOf(!manager.hasMasterPassword) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var pendingRemoval by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    // Revision refreshes values read from the encrypted store after a successful change.
    val hasMaster = remember(revision) { manager.hasMasterPassword }
    val hasKiosk = remember(revision) { manager.hasKioskPin }
    val settingsLocked = remember(revision) { manager.settingsLocked }
    val access = remember(revision) { manager.appCenterAccess }
    val protectionListLocked = remember(revision) { preferences.getBoolean("protection_list_requires_password", false) }
    val passwordEntryBlocked = remember(revision) { preferences.getBoolean("password_change", false) }
    val legacyLauncherOptionsVisible = remember(revision) {
        preferences.getBoolean(LAUNCHER_MODE_OPTIONS_VISIBLE, true)
    }
    val consoleModeOptionVisible = remember(revision) {
        preferences.getBoolean(CONSOLE_MODE_OPTION_VISIBLE, legacyLauncherOptionsVisible)
    }
    val multiKioskOptionVisible = remember(revision) {
        preferences.getBoolean(MULTI_KIOSK_OPTION_VISIBLE, legacyLauncherOptionsVisible)
    }
    val singleKioskOptionVisible = remember(revision) {
        preferences.getBoolean(SINGLE_KIOSK_OPTION_VISIBLE, legacyLauncherOptionsVisible)
    }
    // Live state on return: a master password set/deleted remotely (or in
    // another screen) while this screen was open must not leave a stale
    // authorized=true behind, nor stale hasMaster switches.
    // Going to the background (ON_STOP) resets password authentication:
    // a verification done before backgrounding must not still be valid
    // when the app comes back, whoever is holding the phone then. Open
    // dialogs close with it, and the in-memory NFC admin session ends
    // too. ON_PAUSE is deliberately not used: a transient overlay or
    // permission prompt is not leaving the app.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    // The verify dialog stays open across backgrounding:
                    // its QR alternatives launch the camera/image picker,
                    // which stops this activity, and closing the dialog
                    // would dispose the launcher and drop the result.
                    // Authorization is already false while it is open,
                    // and PasswordModal wipes the typed secret itself.
                    if (dialog != "verify") dialog = null
                    pendingRemoval = null
                    NfcSessionManager.shared.clear()
                    if (manager.hasMasterPassword) {
                        authorized = false
                        authorizedWithoutMaster = false
                    } else {
                        // No master password: entry stays free, and the
                        // free pass is marked as such so a master set
                        // meanwhile revokes it on resume.
                        authorizedWithoutMaster = true
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    revision++
                    if (authorizedWithoutMaster && manager.hasMasterPassword) {
                        authorized = false
                        authorizedWithoutMaster = false
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // A dormant entry block must never wake up by surprise: while there
    // is no master password, "password_change" is cleared, not merely
    // shown off. Otherwise a value left behind (master deleted by a path
    // that did not clear it, a restored backup) would suddenly demand
    // verification the moment a new master password is set.
    LaunchedEffect(hasMaster) {
        if (!hasMaster && preferences.getBoolean("password_change", false)) {
            if (preferences.edit().putBoolean("password_change", false).commit()) {
                revision++
            } else {
                failure = if (hebrew) "שמירת ההגדרה נכשלה." else "Could not save the setting."
            }
        }
    }
    Text(if (hebrew) "סיסמאות והרשאות" else "Passwords and access", style = MaterialTheme.typography.titleLarge)
    if (!authorized) {
        OutlinedButton(onClick = { dialog = "verify" }) {
            Text(if (hebrew) "פתיחת הגדרות סיסמה" else "Unlock password settings")
        }
    } else {
        OutlinedButton(onClick = { dialog = "master" }) {
            Text(if (hasMaster) {
                if (hebrew) "שינוי סיסמת מנהל" else "Change master password"
            } else if (hebrew) "הגדרת סיסמת מנהל" else "Set master password")
        }
        OutlinedButton(onClick = { dialog = "kiosk" }, enabled = hasMaster) {
            Text(if (hebrew) "הגדרת קוד קיוסק נפרד" else "Set separate kiosk PIN")
        }
        OutlinedButton(onClick = { dialog = "remove_master" }, enabled = hasMaster) {
            Text(if (hebrew) "מחיקת סיסמת מנהל" else "Remove master password")
        }
        OutlinedButton(
            onClick = {
                if (manager.hasMasterPassword) dialog = "remove_kiosk" else pendingRemoval = "kiosk"
            },
            enabled = hasKiosk,
        ) {
            Text(if (hebrew) "מחיקת קוד קיוסק" else "Remove kiosk PIN")
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "מצב קונסולה" else "Console mode", Modifier.weight(1f))
            Switch(
                colors = manulSwitchColors(),
                checked = consoleModeOptionVisible,
                onCheckedChange = { enabled ->
                    val saved = preferences.edit().putBoolean(CONSOLE_MODE_OPTION_VISIBLE, enabled).commit()
                    if (saved) {
                        revision++
                        failure = null
                    } else {
                        failure = if (hebrew) "שמירת ההגדרה נכשלה." else "Could not save the setting."
                    }
                },
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "לאונצ׳ר לכמה אפליקציות" else "Multi-app launcher", Modifier.weight(1f))
            Switch(
                colors = manulSwitchColors(),
                checked = multiKioskOptionVisible,
                onCheckedChange = { enabled ->
                    val saved = preferences.edit().putBoolean(MULTI_KIOSK_OPTION_VISIBLE, enabled).commit()
                    if (saved) {
                        revision++
                        failure = null
                    } else {
                        failure = if (hebrew) "שמירת ההגדרה נכשלה." else "Could not save the setting."
                    }
                },
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "לאונצ׳ר לאפליקציה אחת" else "Single-app launcher", Modifier.weight(1f))
            Switch(
                colors = manulSwitchColors(),
                checked = singleKioskOptionVisible,
                onCheckedChange = { enabled ->
                    val saved = preferences.edit().putBoolean(SINGLE_KIOSK_OPTION_VISIBLE, enabled).commit()
                    if (saved) {
                        revision++
                        failure = null
                    } else {
                        failure = if (hebrew) "שמירת ההגדרה נכשלה." else "Could not save the setting."
                    }
                },
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (hebrew) "חסימת כניסה להגדרות סיסמאות" else "Block entry to password settings")
                Text(
                    if (hebrew) {
                        if (hasMaster) "כל כניסה לכאן תדרוש שוב סיסמת מנהל, גם אם ההגדרות כבר פתוחות. כיבוי המתג כאן, אחרי אימות מנהל, מחזיר כניסה רגילה — אי אפשר להינעל בחוץ."
                        else "יש להגדיר סיסמת מנהל למעלה לפני הפעלת החסימה, כדי שלא תינעלו בחוץ."
                    } else {
                        if (hasMaster) "Every entry here asks for the master password again, even if settings are already unlocked. Turning this off here, after master verification, restores normal entry — you cannot be locked out."
                        else "Set a master password above before enabling this block, so you cannot be locked out."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                colors = manulSwitchColors(),
                checked = passwordEntryBlocked && hasMaster,
                // Only reachable in the authorized section, and enabling
                // needs a master password to verify against.
                enabled = hasMaster,
                onCheckedChange = { enabled ->
                    try {
                        check(preferences.edit().putBoolean("password_change", enabled).commit())
                        revision++
                        failure = null
                    } catch (error: Exception) {
                        Log.e("PasswordSettings", "Could not save entry block", error)
                        failure = if (hebrew) "שמירת ההגדרה נכשלה." else "Could not save the setting."
                    }
                },
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (hebrew) "דרישת סיסמה לצפייה ברשימת ההגנות" else "Require password to view protection list")
                Text(
                    if (hebrew) "כאשר האפשרות פעילה, רשימת ההגנות במסך הבית תיפתח רק לאחר אימות מנהל." else "When enabled, the dashboard protection list is shown only after master-password verification.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                colors = manulSwitchColors(),
                checked = protectionListLocked,
                enabled = hasMaster,
                onCheckedChange = { enabled ->
                    try {
                        check(preferences.edit().putBoolean("protection_list_requires_password", enabled).commit())
                        revision++
                        failure = null
                    } catch (error: Exception) {
                        Log.e("PasswordSettings", "Could not save protection-list access", error)
                        failure = if (hebrew) "שמירת ההגדרה נכשלה." else "Could not save the setting."
                    }
                },
            )
        }
        Text(if (hebrew) "גישה למרכז האפליקציות" else "App Center access")
        Text(
            if (hebrew) {
                "כניסה למנעול ובדיקה והתקנה של עדכונים תמיד בלי סיסמה. " +
                    "אפשר להגן רק על ניהול מרכז האפליקציות."
            } else {
                "Entering Manul and checking or installing updates never " +
                    "asks for a password. Only App Center management can be protected."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // No fully-locked option: updates must stay reachable without a
        // password. A legacy LOCKED value reads as UPDATES_ONLY.
        listOf(AppCenterAccess.OPEN, AppCenterAccess.UPDATES_ONLY, AppCenterAccess.LOCKED).forEach { mode ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(
                    selected = access == mode,
                    enabled = hasMaster || mode == AppCenterAccess.OPEN,
                    onClick = {
                        try {
                            manager.setAppCenterAccess(mode)
                            revision++
                            failure = null
                        } catch (error: Exception) {
                            Log.e("PasswordSettings", "Could not save App Center access", error)
                            failure = if (hebrew) "שמירת ההגדרה נכשלה." else "Could not save the setting."
                        }
                    },
                )
                Text(when (mode) {
                    AppCenterAccess.OPEN -> if (hebrew) "פתוח, כולל ניהול" else "Open, including management"
                    AppCenterAccess.UPDATES_ONLY ->
                        if (hebrew) "עדכונים בלי סיסמה, ניהול מוגן בסיסמת מנהל"
                        else "Updates without password, management protected"
                    AppCenterAccess.LOCKED ->
                        if (hebrew) "סגור תמיד, כניסה רק עם סיסמת מנהל"
                        else "Always closed, entry only with master password"
                })
            }
        }
    }
    if (authorized) {
        QrGateIssueSection(preferences, hebrew, hasMaster, hasKiosk)
        NfcPasswordSection(preferences, hebrew, hasMaster)
    }
    failure?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp)) }
    dialog?.let { current ->
        PasswordModal(
            title = when (current) {
                "verify" -> if (hebrew) "אימות מנהל" else "Verify master password"
                "master" -> if (hebrew) "סיסמת מנהל חדשה" else "New master password"
                "kiosk" -> if (hebrew) "קוד קיוסק חדש (4 ספרות לפחות)" else "New kiosk PIN (at least 4 digits)"
                "remove_master" -> if (hebrew) "אימות למחיקת סיסמת מנהל" else "Verify to remove master password"
                else -> if (hebrew) "קוד קיוסק או סיסמת מנהל להסרת הקוד" else "Kiosk PIN or master password to remove the PIN"
            },
            hebrew = hebrew,
            setup = current == "master" || current == "kiosk",
            gateAlternatives = if (current == "verify") {
                {
                    GateAlternatives(
                        preferences = preferences,
                        hebrew = hebrew,
                        allowed = setOf(PasswordCredential.MASTER),
                        nfcScope = NfcSessionScope.ADMIN_SETTINGS,
                        onCredential = {
                            authorized = true
                            authorizedWithoutMaster = false
                            dialog = null
                            null
                        },
                    )
                }
            } else {
                null
            },
            onDismiss = { dialog = null },
            onSubmit = { secret, confirmation ->
                // Lockout-aware refusal text: "wrong password" during a
                // lockout sends the user guessing and extending it.
                fun lockedText(remainingMs: Long): String? {
                    if (remainingMs <= 0L) return null
                    val seconds = (remainingMs + 999L) / 1000L
                    return if (hebrew) {
                        "יותר מדי ניסיונות. נסו שוב בעוד $seconds שניות."
                    } else {
                        "Too many attempts. Try again in $seconds seconds."
                    }
                }
                when {
                    current == "verify" && !manager.verifyMasterPassword(secret) ->
                        lockedText(manager.masterLockRemainingMillis())
                            ?: if (hebrew) "סיסמה שגויה." else "Incorrect password."
                    current == "remove_master" && !manager.verifyMasterPassword(secret) ->
                        lockedText(manager.masterLockRemainingMillis())
                            ?: if (hebrew) "סיסמת מנהל שגויה." else "Incorrect master password."
                    // Either credential authorizes kiosk-PIN removal, via
                    // the dual verifier: checking kiosk first and master
                    // second would count a correct master password as a
                    // failed kiosk attempt (and eventually lock the PIN).
                    current == "remove_kiosk" && manager.hasMasterPassword &&
                        manager.verifyMasterOrKiosk(secret) == null ->
                        lockedText(
                            listOf(
                                manager.masterLockRemainingMillis(),
                                manager.kioskLockRemainingMillis(),
                            ).filter { it > 0L }.minOrNull() ?: 0L,
                        ) ?: if (hebrew) {
                            "קוד הקיוסק או סיסמת המנהל שגויים."
                        } else {
                            "Incorrect kiosk PIN or master password."
                        }
                    (current == "master" || current == "kiosk") && secret != confirmation ->
                        if (hebrew) "הערכים אינם תואמים." else "Entries do not match."
                    current == "master" && secret.isBlank() ->
                        if (hebrew) "יש להזין סיסמה." else "Enter a password."
                    current == "kiosk" && (secret.length < 4 || secret.any { it !in '0'..'9' }) ->
                        if (hebrew) "הקוד חייב להכיל לפחות 4 ספרות." else "The PIN must contain at least 4 digits."
                    else -> {
                        try {
                            when (current) {
                                "master" -> {
                                    // A brand-new master password starts
                                    // with a clean entry block: clear any
                                    // dormant "password_change" first, so
                                    // it cannot wake up the moment the
                                    // master exists. Changing an existing
                                    // master keeps the block as set.
                                    if (!manager.hasMasterPassword) {
                                        check(
                                            preferences.edit()
                                                .putBoolean("password_change", false)
                                                .commit(),
                                        ) { "Could not clear the entry block." }
                                    }
                                    manager.setMasterPassword(secret, confirmation)
                                }
                                "kiosk" -> manager.setKioskPin(secret, confirmation)
                                "remove_master" -> pendingRemoval = "master"
                                "remove_kiosk" -> pendingRemoval = "kiosk"
                            }
                            authorized = true
                            if (current == "verify" || current == "master") {
                                authorizedWithoutMaster = false
                            }
                            revision++
                            dialog = null
                            null
                        } catch (error: Exception) {
                            Log.e("PasswordSettings", "Could not save credential", error)
                            if (hebrew) "שמירת הסיסמה נכשלה." else "Could not save the password."
                        }
                    }
                }
            },
        )
    }
    pendingRemoval?.let { credential ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(if (hebrew) "אישור מחיקה" else "Confirm removal") },
            text = {
                Text(
                    if (credential == "master") {
                        if (hebrew) "סיסמת המנהל וקוד הקיוסק יימחקו, וגם כרטיסי NFC רגילים רשומים וקודי QR. נעילת ההגדרות, חסימת הכניסה להגדרות הסיסמאות ודרישת הסיסמה לרשימת ההגנות יכובו, ומרכז האפליקציות יחזור למצב פתוח." else
                            "The master password and the kiosk PIN will be removed, along with registered ordinary NFC cards and QR codes. Settings lock, the password-settings entry block, and the protection-list password gate will turn off, and App Center access will return to Open."
                    } else {
                        if (hebrew) "קוד הקיוסק יימחק, וגם כרטיסי NFC רגילים רשומים וקודי QR של קיוסק — הם פותחים שערי קיוסק ונעילת אפליקציות, ולא יישארו פעילים בלי הקוד. אפשר לרשום כרטיס שוב אחר כך, באישור מנהל." else
                            "The kiosk PIN will be removed, along with registered ordinary NFC cards and kiosk QR codes — they open kiosk and app-lock gates, and must not stay live without the PIN. A card can be registered again later, with master approval."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        if (credential == "master") {
                            // Revoke every alternative credential FIRST,
                            // delete the master password LAST. A failure
                            // or crash in between then leaves the master
                            // password in place (retryable) instead of
                            // leaving live QR/plain-card bearer access
                            // behind after the master is gone.
                            QrGateTokenManager(preferences).revokeAll()
                            check(PlainNfcCardStore(preferences).clear()) {
                                "Could not remove registered NFC cards."
                            }
                            NfcSessionManager.shared.clear()
                            check(
                                preferences.edit()
                                    .putBoolean("protection_list_requires_password", false)
                                    // No master password = no entry block,
                                    // so nobody is locked out.
                                    .putBoolean("password_change", false)
                                    .commit(),
                            )
                            manager.clearMasterPassword()
                            // No master anymore: mark the free pass as
                            // such, so a master set meanwhile (remote /
                            // another screen) revokes it on resume
                            // instead of inheriting this authorization.
                            authorizedWithoutMaster = true
                        } else {
                            // Deleting the kiosk PIN also deletes the
                            // registered ordinary NFC cards (and kiosk
                            // QR codes): they open kiosk/app-lock gates
                            // in place of the PIN, so leaving them live
                            // would keep a cloneable way in after the
                            // owner removed the code. Alternatives are
                            // revoked first, the PIN last, so a failure
                            // leaves the PIN in place and retryable.
                            QrGateTokenManager(preferences)
                                .revokeScope(PasswordCredential.KIOSK)
                            check(PlainNfcCardStore(preferences).clear()) {
                                "Could not remove registered NFC cards."
                            }
                            manager.clearKioskPin()
                        }
                        authorized = true
                        revision++
                        pendingRemoval = null
                        failure = null
                    } catch (error: Exception) {
                        Log.e("PasswordSettings", "Could not remove credential", error)
                        failure = if (hebrew) "מחיקת הסיסמה נכשלה." else "Could not remove the credential."
                        pendingRemoval = null
                    }
                }) { Text(if (hebrew) "מחק" else "Remove") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) { Text(if (hebrew) "ביטול" else "Cancel") }
            },
        )
    }
}
