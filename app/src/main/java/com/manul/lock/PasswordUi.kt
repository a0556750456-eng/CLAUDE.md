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
    override fun removeMasterCredential() {
        check(
            preferences.edit()
                .remove("password_master_salt")
                .remove("password_master_hash")
                .remove("password_master_kdf_version")
                .remove("password_kiosk_salt")
                .remove("password_kiosk_hash")
                .remove("password_kiosk_kdf_version")
                .putBoolean("password_settings_locked", false)
                .putString("password_app_center_access", AppCenterAccess.OPEN.name)
                .putBoolean("protection_list_requires_password", false)
                .commit(),
        ) { "Could not remove the master credential and release its locks." }
    }
    override fun removeKioskCredential() {
        check(
            preferences.edit()
                .remove("password_kiosk_salt")
                .remove("password_kiosk_hash")
                .remove("password_kiosk_kdf_version")
                .commit(),
        ) { "Could not remove the kiosk credential." }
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
internal fun PasswordSettings(manager: PasswordManager, preferences: SharedPreferences, hebrew: Boolean) {
    var revision by remember { mutableStateOf(0) }
    var authorized by remember { mutableStateOf(!manager.hasMasterPassword) }
    var pendingDelete by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    // Revision refreshes values read from the encrypted store after a successful change.
    val hasMaster = remember(revision) { manager.hasMasterPassword }
    val settingsLocked = remember(revision) { manager.settingsLocked }
    val access = remember(revision) { manager.appCenterAccess }
    val protectionListLocked = remember(revision) { preferences.getBoolean("protection_list_requires_password", false) }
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
        if (hasMaster) {
            OutlinedButton(onClick = { dialog = "delete_master" }) {
                Text(if (hebrew) "מחיקת סיסמת מנהל" else "Delete master password")
            }
        }
        if (manager.hasKioskPin) {
            OutlinedButton(onClick = { dialog = "delete_kiosk" }) {
                Text(if (hebrew) "מחיקת סיסמת קיוסק" else "Delete kiosk PIN")
            }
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
                "kiosk" -> if (hebrew) "קוד קיוסק חדש (4 ספרות לפחות)" else "New kiosk PIN (at least 4 digits)"
                "delete_master" -> if (hebrew) "אימות סיסמת מנהל למחיקה" else "Verify master password to delete"
                else -> if (hebrew) "אימות קוד קיוסק למחיקה" else "Verify kiosk PIN to delete"
            },
            hebrew = hebrew,
            setup = current == "master" || current == "kiosk",
            initialNumeric = current == "kiosk" || current == "delete_kiosk",
            onDismiss = { dialog = null },
            onSubmit = { secret, confirmation ->
                when {
                    current == "verify" && !manager.verifyMasterPassword(secret) ->
                        if (hebrew) "סיסמה שגויה." else "Incorrect password."
                    current == "delete_master" && !manager.verifyMasterPassword(secret) ->
                        if (hebrew) "סיסמת מנהל שגויה." else "Incorrect master password."
                    current == "delete_kiosk" && !manager.verifyKioskPin(secret) ->
                        if (hebrew) "קוד קיוסק שגוי." else "Incorrect kiosk PIN."
                    (current == "master" || current == "kiosk") && secret != confirmation ->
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
                                "delete_master", "delete_kiosk" -> pendingDelete = current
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
    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(if (hebrew) "אישור מחיקת סיסמה" else "Confirm password deletion") },
            text = {
                Text(
                    if (target == "delete_master") {
                        if (hebrew) "סיסמת המנהל וגם סיסמת הקיוסק יימחקו. נעילות הגישה התלויות בהן יכובו."
                        else "The master password and kiosk PIN will both be deleted. Dependent access locks will be turned off."
                    } else {
                        if (hebrew) "קוד הקיוסק יימחק בלבד. סיסמת המנהל והגדרותיה לא ישתנו."
                        else "Only the kiosk PIN will be deleted. The master password and its settings will remain unchanged."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        if (target == "delete_master") {
                            manager.removeMasterPassword()
                        } else {
                            manager.removeKioskPin()
                        }
                        authorized = true
                        revision++
                        failure = null
                        pendingDelete = null
                    } catch (error: Exception) {
                        Log.e("PasswordSettings", "Could not delete credential", error)
                        failure = if (hebrew) "מחיקת הסיסמה נכשלה." else "Could not delete the password."
                        pendingDelete = null
                    }
                }) { Text(if (hebrew) "מחק" else "Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(if (hebrew) "ביטול" else "Cancel") }
            },
        )
    }
}
