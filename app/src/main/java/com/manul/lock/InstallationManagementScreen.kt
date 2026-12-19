package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
internal fun InstallationManagementScreen(
    hebrew: Boolean,
    selfProtectionEnabled: Boolean,
    protectionError: String?,
    onSelfProtectionChange: (Boolean) -> Unit,
    onOpenWizard: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as ManulApplication
    val preferences = app.securePreferences
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val admin = manulAdminComponent(context)
    val lifecycleOwner = LocalLifecycleOwner.current
    var revision by remember { mutableStateOf(0) }
    var actionError by remember { mutableStateOf<String?>(null) }

    val owner = remember(revision) { dpm.isDeviceOwnerApp(context.packageName) }
    val accessibility = remember(revision) { isParentalControlServiceEnabled(context) }
    val overlay = remember(revision) { Settings.canDrawOverlays(context) }
    val battery = remember(revision) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || power.isIgnoringBatteryOptimizations(context.packageName)
    }
    val vpn = remember(revision) { VpnService.prepare(context) == null }
    val installPackages = remember(revision) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()
    }
    val allFilesAccessStatus = remember(revision, hebrew) {
        when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> {
                if (hebrew) "לא נדרשת בגרסת Android זו" else "Not required on this Android version"
            }
            else -> {
                val requested = runCatching {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
                        .requestedPermissions
                        ?.contains("android.permission.MANAGE_EXTERNAL_STORAGE") == true
                }.getOrDefault(false)
                when {
                    !requested -> if (hebrew) {
                        "לא נדרשת — בחירת קבצים נעשית דרך Android"
                    } else {
                        "Not requested — files are selected through Android"
                    }
                    Environment.isExternalStorageManager() -> if (hebrew) "פעילה" else "Granted"
                    else -> if (hebrew) "לא אושרה" else "Not granted"
                }
            }
        }
    }
    val uninstallBlocked = remember(revision) {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && owner &&
            runCatching { dpm.isUninstallBlocked(admin, context.packageName) }.getOrDefault(false)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) revision++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openSystemSettings(intent: Intent) {
        try {
            context.startActivity(intent)
            actionError = null
        } catch (failure: Exception) {
            actionError = if (hebrew) {
                "לא ניתן לפתוח את מסך ההגדרה במכשיר הזה."
            } else {
                "Could not open this settings screen on this device."
            }
        }
    }

    Column(
        Modifier.fillMaxSize().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(
                if (hebrew) "ניהול התקנה, הרשאות והגנת מנעול" else "Installation, permissions & Manul protection",
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

        Card(colors = manulCardColors()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (hebrew) "הגנה עצמית של מנעול" else "Manul self-protection",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (hebrew) {
                        "חסימת הסרת ההתקנה היא ההגנה היחידה שמופעלת במסך זה. היא דורשת Device Owner ואישור מפורש. אין כאן מתגים שמציגים ניטור שאינו ממומש."
                    } else {
                        "Uninstall blocking is the only enforcement offered here. It requires Device Owner and explicit consent. This screen does not show switches for monitoring that is not implemented."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (hebrew) "מניעת הסרת מנעול" else "Prevent Manul uninstall")
                        Text(
                            when {
                                !owner -> if (hebrew) "נדרש Device Owner" else "Device Owner required"
                                uninstallBlocked -> if (hebrew) "החסימה מאומתת ב־Android" else "Android confirms the block"
                                selfProtectionEnabled -> if (hebrew) "הבקשה נשמרה אך החסימה אינה מאומתת" else "Requested, but not confirmed by Android"
                                else -> if (hebrew) "כבוי" else "Off"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        colors = manulSwitchColors(),
                        checked = uninstallBlocked,
                        enabled = owner,
                        onCheckedChange = { enabled ->
                            onSelfProtectionChange(enabled)
                            revision++
                        },
                    )
                }
                protectionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }

        Card(colors = manulCardColors()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (hebrew) "סטטוס הרשאות חי" else "Live permission status", style = MaterialTheme.typography.titleMedium)
                PermissionStatusRow(if (hebrew) "בעל מכשיר (Device Owner)" else "Device Owner", owner, hebrew)
                PermissionStatusRow(if (hebrew) "שירות נגישות" else "Accessibility service", accessibility, hebrew)
                PermissionStatusRow(if (hebrew) "הצגה מעל אפליקציות" else "Display over apps", overlay, hebrew)
                PermissionStatusRow(if (hebrew) "פטור מחיסכון בסוללה" else "Battery optimization exemption", battery, hebrew)
                PermissionStatusRow(if (hebrew) "הרשאת VPN מקומי" else "Local VPN permission", vpn, hebrew)
                PermissionStatusRow(if (hebrew) "התקנת חבילות" else "Install packages", installPackages, hebrew)
                PermissionInfoRow(if (hebrew) "גישה לכל הקבצים" else "All Files access", allFilesAccessStatus)
                Button(onClick = onOpenWizard, modifier = Modifier.fillMaxWidth()) {
                    Text(if (hebrew) "פתיחת אשף התקנה ו־ADB" else "Open setup & ADB wizard")
                }
                Button(
                    onClick = {
                        val command = "adb shell dpm set-device-owner com.manul.lock/.admin.ManulDeviceAdminReceiver"
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Manul Device Owner command", command))
                        actionError = if (hebrew) "פקודת ADB הועתקה." else "ADB command copied."
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (hebrew) "העתקת פקודת ADB למחשב" else "Copy ADB command")
                }
                Text(
                    if (hebrew) {
                        "הפקודה מיועדת רק למכשיר שבבעלותך או בניהולך. הגדרת Device Owner כפופה לתנאי Android ועלולה לדרוש הכנת מכשיר או איפוס. אין להפעיל אותה לצורך בדיקה לפני שמסלול השחזור נבדק."
                    } else {
                        "Use this command only on a device you own or administer. Device Owner provisioning is subject to Android requirements and may require device preparation or reset. Do not enable it for testing before recovery has been verified."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Card(colors = manulCardColors()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (hebrew) "פתיחת הגדרות מערכת" else "Open Android settings", style = MaterialTheme.typography.titleMedium)
                PermissionActionRow(if (hebrew) "שירות נגישות" else "Accessibility", accessibility, hebrew) {
                    openSystemSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                PermissionActionRow(if (hebrew) "הצגה מעל אפליקציות" else "Display over apps", overlay, hebrew) {
                    openSystemSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).setData(Uri.parse("package:${context.packageName}")))
                }
                PermissionActionRow(if (hebrew) "חיסכון בסוללה" else "Battery optimization", battery, hebrew) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        openSystemSettings(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:${context.packageName}")))
                    }
                }
                PermissionActionRow(if (hebrew) "VPN מקומי" else "Local VPN", vpn, hebrew) {
                    val consentIntent = VpnService.prepare(context)
                    if (consentIntent != null) {
                        openSystemSettings(consentIntent)
                    } else {
                        actionError = if (hebrew) "הרשאת ה־VPN כבר מאושרת." else "VPN permission is already approved."
                    }
                }
                PermissionActionRow(if (hebrew) "התקנת חבילות" else "Install packages", installPackages, hebrew) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        openSystemSettings(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).setData(Uri.parse("package:${context.packageName}")))
                    }
                }
            }
        }

        Card(colors = manulCardColors()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (hebrew) "שחזור מלא, ביטול ניהול והסרת מנעול" else "Full restore, deactivation & removal", style = MaterialTheme.typography.titleMedium)
                // Same flow as the administration card in MainActivity:
                // restore everything Manul enabled, show a per-step report,
                // and deactivate only when no critical step failed. Device
                // Owner release is attempted only after a clean restore
                // with a single user profile; otherwise the report says so.
                FullRestoreSection(
                    hebrew = hebrew,
                    onFinished = {
                        revision++
                        onSelfProtectionChange(false)
                    },
                )
                Text(
                    if (hebrew) {
                        "אחרי שחזור וביטול ניהול אפשר להסיר את מנעול כמו כל אפליקציה. אין כאן איפוס מערכת, ואין שחרור מדיניות של Switch, SecureGuard או מנהל חיצוני."
                    } else {
                        "After restore and deactivation, Manul can be uninstalled like any app. There is no factory reset here, and no release of Switch, SecureGuard or another administrator's policy."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        actionError?.let { Text(it, color = if (it.contains("הועתקה") || it.contains("copied")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
        TextButton(onClick = { revision++ }, modifier = Modifier.align(Alignment.End)) {
            Text(if (hebrew) "רענון סטטוס" else "Refresh status")
        }
        Spacer(Modifier.height(8.dp))
    
        }
    }
}

@Composable
private fun PermissionInfoRow(title: String, status: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Text(
            status,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun PermissionStatusRow(title: String, granted: Boolean, hebrew: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Text(
            if (granted) { if (hebrew) "● פעיל" else "● Active" } else { if (hebrew) "● חסר" else "● Missing" },
            color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun PermissionActionRow(title: String, granted: Boolean, hebrew: Boolean, action: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(
                if (granted) { if (hebrew) "מאושר" else "Granted" } else { if (hebrew) "לא אושר" else "Not granted" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = action) { Text(if (hebrew) "פתיחה" else "Open") }
    }
}
