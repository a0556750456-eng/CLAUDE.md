package com.manul.lock

import android.content.SharedPreferences
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.manul.lock.security.AppCenterAccess
import com.manul.lock.security.PasswordManager
import com.manul.lock.security.PasswordStore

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
}

@Composable
internal fun PasswordModal(
    title: String,
    hebrew: Boolean,
    setup: Boolean = false,
    initialNumeric: Boolean = false,
    onDismiss: () -> Unit,
    onSubmit: (String, String) -> String?,
) {
    var secret by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var numeric by remember { mutableStateOf(initialNumeric) }
    var error by remember { mutableStateOf<String?>(null) }
    CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        AlertDialog(
            onDismissRequest = onDismiss,
            icon = { Icon(Icons.Default.Lock, contentDescription = null) },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it; error = null },
                        label = { Text(if (hebrew) "סיסמה או קוד" else "Password or PIN") },
                        singleLine = true,
                        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password),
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
                    if (setup) {
                        OutlinedTextField(
                            value = confirmation,
                            onValueChange = { confirmation = it; error = null },
                            label = { Text(if (hebrew) "הקלדה חוזרת" else "Enter again") },
                            singleLine = true,
                            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password),
                        )
                    }
                    OutlinedButton(onClick = { numeric = !numeric }) {
                        Text(if (numeric) "ABC" else "123")
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = { error = onSubmit(secret, confirmation) }) {
                    Text(if (hebrew) "אישור" else "Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(if (hebrew) "ביטול" else "Cancel") }
            },
        )
    }
}

@Composable
internal fun rememberMasterPasswordAction(
    preferences: SharedPreferences,
    hebrew: Boolean,
    onAuthorized: () -> Unit,
): () -> Unit {
    val manager = remember(preferences) { PasswordManager(EncryptedPasswordStore(preferences)) }
    var showDialog by remember { mutableStateOf(false) }
    if (showDialog) {
        PasswordModal(
            title = if (manager.hasMasterPassword) {
                if (hebrew) "סיסמת מנהל" else "Master password"
            } else {
                if (hebrew) "הגדרת סיסמת מנהל" else "Set master password"
            },
            hebrew = hebrew,
            setup = !manager.hasMasterPassword,
            onDismiss = { showDialog = false },
            onSubmit = { secret, confirmation ->
                if (manager.hasMasterPassword && !manager.verifyMasterPassword(secret)) {
                    if (hebrew) "סיסמה שגויה." else "Incorrect password."
                } else {
                    try {
                        if (!manager.hasMasterPassword) manager.setMasterPassword(secret, confirmation)
                        onAuthorized()
                        showDialog = false
                        null
                    } catch (failure: IllegalArgumentException) {
                        failure.localizedMessage ?: if (hebrew) "הסיסמה אינה תקינה." else "The password is invalid."
                    } catch (failure: RuntimeException) {
                        failure.localizedMessage ?: if (hebrew) "הפעולה נכשלה." else "The action failed."
                    }
                }
            },
        )
    }
    return remember(manager, onAuthorized) { { showDialog = true } }
}

@Composable
internal fun PasswordSettings(manager: PasswordManager, hebrew: Boolean) {
    var revision by remember { mutableStateOf(0) }
    var authorized by remember { mutableStateOf(!manager.hasMasterPassword) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    // Revision refreshes values read from the encrypted store after a successful change.
    val hasMaster = remember(revision) { manager.hasMasterPassword }
    val settingsLocked = remember(revision) { manager.settingsLocked }
    val access = remember(revision) { manager.appCenterAccess }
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "נעילת הגדרות בסיסמת מנהל" else "Lock settings with master password", Modifier.weight(1f))
            Switch(
                checked = settingsLocked,
                enabled = hasMaster,
                onCheckedChange = {
                    try {
                        manager.setSettingsLocked(it)
                        revision++
                        failure = null
                    } catch (error: Exception) {
                        Log.e("PasswordSettings", "Could not save setting", error)
                        failure = if (hebrew) "שמירת ההגדרה נכשלה." else "Could not save the setting."
                    }
                },
            )
        }
        Text(if (hebrew) "גישה למרכז האפליקציות" else "App Center access")
        AppCenterAccess.entries.forEach { mode ->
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
                    AppCenterAccess.OPEN -> if (hebrew) "פתוח" else "Open"
                    AppCenterAccess.UPDATES_ONLY -> if (hebrew) "עדכונים בלבד ללא סיסמה" else "Updates only without password"
                    AppCenterAccess.LOCKED -> if (hebrew) "נעול בסיסמת מנהל" else "Fully locked with master password"
                })
            }
        }
    }
    failure?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp)) }
    dialog?.let { current ->
        PasswordModal(
            title = when (current) {
                "verify" -> if (hebrew) "אימות מנהל" else "Verify master password"
                "master" -> if (hebrew) "סיסמת מנהל חדשה" else "New master password"
                else -> if (hebrew) "קוד קיוסק חדש (4 ספרות לפחות)" else "New kiosk PIN (at least 4 digits)"
            },
            hebrew = hebrew,
            setup = current != "verify",
            initialNumeric = current == "kiosk",
            onDismiss = { dialog = null },
            onSubmit = { secret, confirmation ->
                when {
                    current == "verify" && !manager.verifyMasterPassword(secret) ->
                        if (hebrew) "סיסמה שגויה." else "Incorrect password."
                    current != "verify" && secret != confirmation ->
                        if (hebrew) "הערכים אינם תואמים." else "Entries do not match."
                    current == "master" && secret.isBlank() ->
                        if (hebrew) "יש להזין סיסמה." else "Enter a password."
                    current == "kiosk" && (secret.length < 4 || secret.any { it !in '0'..'9' }) ->
                        if (hebrew) "הקוד חייב להכיל לפחות 4 ספרות." else "The PIN must contain at least 4 digits."
                    else -> {
                        try {
                            when (current) {
                                "master" -> manager.setMasterPassword(secret, confirmation)
                                "kiosk" -> manager.setKioskPin(secret, confirmation)
                            }
                            authorized = true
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
}
