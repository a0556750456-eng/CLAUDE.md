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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun FrpAccountsScreen(
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
    admin: ComponentName,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var accountInput by remember { mutableStateOf("") }
    var accounts by remember {
        mutableStateOf(preferences.getStringSet("frp_accounts", emptySet()).orEmpty().toSet())
    }
    var status by remember { mutableStateOf("") }

    fun applyPolicy(enabledAccounts: Set<String>) {
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            status = if (hebrew) "נדרשת הרשאת בעל מכשיר." else "Device Owner is required."
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            status = if (hebrew) "FRP מותאם דורש Android 9 ומעלה." else "Custom FRP requires Android 9 or newer."
            return
        }
        val policy = FactoryResetProtectionPolicy.Builder()
            .setFactoryResetProtectionEnabled(true)
            .setFactoryResetProtectionAccounts(enabledAccounts.toList())
            .build()
        dpm.setFactoryResetProtectionPolicy(admin, policy)
        preferences.edit().putStringSet("frp_accounts", enabledAccounts).apply()
        preferences.edit().putBoolean("frp", enabledAccounts.isNotEmpty()).apply()
        status = if (hebrew) "מדיניות FRP עודכנה." else "FRP policy updated."
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row { TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") } }
        Text(if (hebrew) "חשבונות FRP מורשים" else "Authorized FRP accounts", style = MaterialTheme.typography.titleLarge)
        Text(
            if (hebrew) "הוסף כתובות Google מורשות לאחר אימות בעל מכשיר." else "Add authorized Google account addresses after Device Owner activation.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = accountInput,
            onValueChange = { accountInput = it },
            label = { Text(if (hebrew) "כתובת חשבון Google" else "Google account") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Button(
            onClick = {
                val value = accountInput.trim()
                if (value.isNotEmpty()) {
                    val updated = accounts + value
                    accounts = updated
                    accountInput = ""
                    applyPolicy(updated)
                }
            },
        ) { Text(if (hebrew) "הוספה" else "Add") }
        accounts.forEach { account ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(account, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val updated = accounts - account
                        accounts = updated
                        applyPolicy(updated)
                    }) { Text(if (hebrew) "הסרה" else "Remove") }
                }
            }
        }
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary)
    }
}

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
