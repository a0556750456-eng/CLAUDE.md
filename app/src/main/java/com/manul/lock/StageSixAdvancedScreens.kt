package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.app.admin.FactoryResetProtectionPolicy
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun FrpAccountsScreen(
    dpm: DevicePolicyManager,
    admin: ComponentName,
    verifiedGoogleEmail: String?,
    hebrew: Boolean,
    onBack: () -> Unit,
    // Same desired state + applyProtection path as the former
    // Protection switch; turning on snapshots the old policy and the
    // accounts below are then applied, turning off restores it.
    frpEnabled: Boolean = false,
    onFrpToggle: (Boolean) -> Unit = {},
    onPolicyApplied: () -> Unit = {},
) {
    val context = LocalContext.current
    var accountInput by remember { mutableStateOf("") }
    var accounts by remember { mutableStateOf<Set<String>>(emptySet()) }
    var status by remember { mutableStateOf("") }
    var policyLoaded by remember { mutableStateOf(false) }
    var confirmApply by remember { mutableStateOf(false) }

    LaunchedEffect(dpm, admin) {
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            status = if (hebrew) "נדרשת הרשאת בעל מכשיר." else "Device Owner is required."
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            status = if (hebrew) "FRP מותאם דורש Android 11 ומעלה." else "Custom FRP requires Android 11 or newer."
        } else {
            try {
                accounts = dpm.getFactoryResetProtectionPolicy(admin)
                    ?.factoryResetProtectionAccounts.orEmpty().toSet()
                policyLoaded = true
            } catch (error: SecurityException) {
                status = error.localizedMessage ?: "Android rejected the FRP policy query."
            } catch (error: UnsupportedOperationException) {
                status = error.localizedMessage ?: "FRP policy is not supported on this device."
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row { TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") } }
        Text(if (hebrew) "חשבונות FRP מורשים" else "Authorized FRP accounts", style = MaterialTheme.typography.titleLarge)
        Text(
            if (hebrew) "יש להזין מזהה Google מספרי (User ID), לא כתובת אימייל. מזהה שגוי עלול לנעול את המכשיר לאחר איפוס; ודאו אותו לפני החלת המדיניות." else "Enter a numeric Google User ID, not an email address. An incorrect ID can lock the device after reset; verify it before applying the policy.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = manulCardColors(),
            shape = ManulShapes.medium,
            border = CardDefaults.outlinedCardBorder(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        if (hebrew) "הגנת FRP מותאמת" else "Custom Factory Reset Protection",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (frpEnabled) {
                            if (hebrew) "פעילה — כיבוי משחזר את מדיניות ה-FRP הקודמת." else "On — turning off restores the previous FRP policy."
                        } else {
                            if (hebrew) "כבויה — הפעלה, בחירת חשבונות ואז החלת המדיניות למטה." else "Off — turn on, choose accounts, then apply the policy below."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = frpEnabled, onCheckedChange = onFrpToggle, colors = manulSwitchColors())
            }
        }
        if (verifiedGoogleEmail.isNullOrBlank()) {
            Text(
                if (hebrew) "יש להתחבר לחשבון Google מאומת במרכז האפליקציות לפני הפעלת FRP." else
                    "Connect a verified Google account in App Center before enabling FRP.",
                color = MaterialTheme.colorScheme.error,
            )
        }
        OutlinedTextField(
            value = accountInput,
            onValueChange = { accountInput = it },
            label = { Text(if (hebrew) "מזהה Google מספרי" else "Numeric Google User ID") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(
            onClick = {
                val value = accountInput.trim()
                if (isValidFrpAccountId(value)) {
                    accounts = accounts + value
                    accountInput = ""
                    status = ""
                } else {
                    status = if (hebrew) "יש להזין מזהה Google מספרי תקין." else "Enter a valid numeric Google User ID."
                }
            },
            enabled = policyLoaded,
        ) { Text(if (hebrew) "הוספה" else "Add") }
        accounts.forEach { account ->
            Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(account, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        accounts = accounts - account
                    }) { Text(if (hebrew) "הסרה" else "Remove") }
                }
            }
        }
        Button(
            enabled = policyLoaded && !verifiedGoogleEmail.isNullOrBlank() &&
                accounts.isNotEmpty() && accounts.all(::isValidFrpAccountId),
            onClick = { confirmApply = true },
        ) { Text(if (hebrew) "החלת מדיניות FRP" else "Apply FRP policy") }
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary)
    }
    if (confirmApply) {
        AlertDialog(
            onDismissRequest = { confirmApply = false },
            title = { Text(if (hebrew) "אישור מדיניות FRP" else "Confirm FRP policy") },
            text = {
                Text(
                    if (hebrew) {
                        "חשבון Google מאומת: ${verifiedGoogleEmail.orEmpty()}\nלאחר איפוס לא מהימן רק החשבונות שבחרתם עשויים לשחרר את המכשיר. מזהה שגוי עלול לגרום לנעילה. להמשיך?"
                    } else {
                        "Verified Google account: ${verifiedGoogleEmail.orEmpty()}\nAfter an untrusted reset only the selected accounts may unlock the device. Incorrect IDs may lock you out. Continue?"
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmApply = false
                    if (verifiedGoogleEmail.isNullOrBlank()) {
                        status = if (hebrew) "נדרש חשבון Google מאומת." else "A verified Google account is required."
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        try {
                            val policy = FactoryResetProtectionPolicy.Builder()
                                .setFactoryResetProtectionEnabled(true)
                                .setFactoryResetProtectionAccounts(accounts.sorted())
                                .build()
                            dpm.setFactoryResetProtectionPolicy(admin, policy)
                            val actual = dpm.getFactoryResetProtectionPolicy(admin)
                            check(actual?.isFactoryResetProtectionEnabled == true &&
                                actual.factoryResetProtectionAccounts.toSet() == accounts
                            ) { "Android did not retain the requested FRP policy." }
                            status = if (hebrew) "מדיניות FRP נשמרה ב-Android." else "FRP policy saved by Android."
                            onPolicyApplied()
                        } catch (error: SecurityException) {
                            status = error.localizedMessage ?: "Android rejected the FRP policy."
                        } catch (error: IllegalArgumentException) {
                            status = error.localizedMessage ?: "Android rejected the FRP accounts."
                        } catch (error: IllegalStateException) {
                            status = error.localizedMessage ?: "FRP policy verification failed."
                        } catch (error: UnsupportedOperationException) {
                            status = error.localizedMessage ?: "FRP policy is not supported on this device."
                        }
                    }
                }) { Text(if (hebrew) "החלה" else "Apply") }
            },
            dismissButton = { TextButton(onClick = { confirmApply = false }) { Text(if (hebrew) "ביטול" else "Cancel") } },
        )
    }
}

internal fun isValidFrpAccountId(value: String): Boolean =
    value.length in 5..32 && value.all { it in '0'..'9' }

@Composable
fun WatermarkDesignerScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    var text by remember { mutableStateOf(preferences.getString("watermark_text", "מנעול").orEmpty()) }
    var size by remember { mutableFloatStateOf(preferences.getInt("watermark_size", 18).toFloat()) }
    var opacity by remember { mutableFloatStateOf(preferences.getInt("watermark_opacity", 35).toFloat()) }
    var position by remember { mutableStateOf(preferences.getString("watermark_position", "center").orEmpty()) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row { TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") } }
        Text(if (hebrew) "מעצב סמל מים" else "Watermark designer", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(if (hebrew) "טקסט / חותמת" else "Text / stamp") },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(if (hebrew) "גודל: ${size.toInt()}dp" else "Size: ${size.toInt()}dp")
        Slider(value = size, onValueChange = { size = it }, valueRange = 10f..72f)
        Text(if (hebrew) "שקיפות: ${opacity.toInt()}%" else "Opacity: ${opacity.toInt()}%")
        Slider(value = opacity, onValueChange = { opacity = it }, valueRange = 5f..100f)
        Text(if (hebrew) "מיקום" else "Position")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("top" to (if (hebrew) "עליונה" else "Top"), "center" to (if (hebrew) "מרכז" else "Center"), "bottom" to (if (hebrew) "תחתונה" else "Bottom")).forEach { (key, label) ->
                FilterChip(selected = position == key, onClick = { position = key }, label = { Text(label) })
            }
        }
        Button(onClick = {
            preferences.edit()
                .putString("watermark_text", text)
                .putInt("watermark_size", size.toInt())
                .putInt("watermark_opacity", opacity.toInt())
                .putString("watermark_position", position)
                .apply()
        }) { Text(if (hebrew) "שמירה" else "Save") }
    }
}
