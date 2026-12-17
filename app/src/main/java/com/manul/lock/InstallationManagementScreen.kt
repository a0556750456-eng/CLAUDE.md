package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private const val SELF_GUARD_MASTER = "self_guard_master_enabled"
private const val SELF_GUARD_MONITOR_FORCE_STOP = "self_guard_monitor_force_stop"
private const val SELF_GUARD_MONITOR_CLEAR_DATA = "self_guard_monitor_clear_data"
private const val SELF_GUARD_MONITOR_ACCESSIBILITY = "self_guard_monitor_accessibility"
private const val SELF_GUARD_MONITOR_DEVICE_ADMIN = "self_guard_monitor_device_admin"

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
    var masterEnabled by remember { mutableStateOf(preferences.getBoolean(SELF_GUARD_MASTER, false)) }
    var monitorForceStop by remember { mutableStateOf(preferences.getBoolean(SELF_GUARD_MONITOR_FORCE_STOP, false)) }
    var monitorClearData by remember { mutableStateOf(preferences.getBoolean(SELF_GUARD_MONITOR_CLEAR_DATA, false)) }
    var monitorAccessibility by remember { mutableStateOf(preferences.getBoolean(SELF_GUARD_MONITOR_ACCESSIBILITY, false)) }
    var monitorDeviceAdmin by remember { mutableStateOf(preferences.getBoolean(SELF_GUARD_MONITOR_DEVICE_ADMIN, false)) }

    val owner = remember(revision) { dpm.isDeviceOwnerApp(context.packageName) }
    val accessibility = remember(revision) { isParentalControlServiceEnabled(context) }
    val overlay = remember(revision) { Settings.canDrawOverlays(context) }
    val battery = remember(revision) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || power.isIgnoringBatteryOptimizations(context.packageName)
    }
    val vpn = remember(revision) { VpnService.prepare(context) == null }
    val allFiles = remember(revision) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
    }
    val installPackages = remember(revision) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()
    }
    val uninstallBlocked = remember(revision) {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && dpm.isUninstallBlocked(admin, context.packageName)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) revision++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun saveMonitor(key: String, enabled: Boolean) {
        preferences.edit().putBoolean(key, enabled).apply()
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(
                if (hebrew) "ניהול התקנה והרשאות" else "Installation & permissions",
                style = MaterialTheme.typography.titleLarge,
            )
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (hebrew) "הגנה עצמית ומניעת עקיפה" else "Self-protection",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (hebrew) "כל ההגנות כבויות כברירת מחדל. חסימת הסרה היא ההגנה היחידה שמופעלת בפועל כאן, ורק לאחר אישור מפורש וכאשר מנעול היא בעלת המכשיר. שאר המתגים שומרים העדפה לניטור עתידי; כרגע הם אינם מנטרים בפועל ואינם חוסמים מסכי מערכת." else
                        "All protections start off. Uninstall blocking is the only enforcement offered here, and requires explicit consent while Manul is Device Owner. Other switches save preferences for possible future monitoring; they do not currently monitor activity or block system settings.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(if (hebrew) "הפעל הגנה מלאה על מנעול" else "Enable full Manul protection")
                        Text(
                            if (hebrew) "מתג ראשי — מפעיל או מכבה את כל תתי-ההגנות יחד." else "Master switch — enables or disables all sub-protections together.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = masterEnabled,
                        enabled = owner,
                        onCheckedChange = { enabled ->
                            masterEnabled = enabled
                            preferences.edit().putBoolean(SELF_GUARD_MASTER, enabled).apply()
                            monitorForceStop = enabled
                            monitorClearData = enabled
                            monitorAccessibility = enabled
                            monitorDeviceAdmin = enabled
                            preferences.edit()
                                .putBoolean(SELF_GUARD_MONITOR_FORCE_STOP, enabled)
                                .putBoolean(SELF_GUARD_MONITOR_CLEAR_DATA, enabled)
                                .putBoolean(SELF_GUARD_MONITOR_ACCESSIBILITY, enabled)
                                .putBoolean(SELF_GUARD_MONITOR_DEVICE_ADMIN, enabled)
                                .apply()
                            onSelfProtectionChange(enabled)
                        },
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(if (hebrew) "מניעת הסרת התקנה" else "Prevent uninstall")
                        Text(
                            if (uninstallBlocked) {
                                if (hebrew) "חסימת הסרה פעילה" else "Uninstall block is active"
                            } else if (!owner) {
                                if (hebrew) "נדרש Device Owner" else "Device Owner required"
                            } else {
                                if (hebrew) "כבוי" else "Off"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = selfProtectionEnabled,
                        enabled = owner,
                        onCheckedChange = { enabled ->
                            if (!enabled) {
                                masterEnabled = false
                                preferences.edit().putBoolean(SELF_GUARD_MASTER, false).apply()
                            }
                            onSelfProtectionChange(enabled)
                        },
                    )
                }
                if (protectionError != null) {
                    Text(protectionError, color = MaterialTheme.colorScheme.error)
                }
                Text(
                    if (hebrew) "המתגים הבאים שומרים העדפות בלבד. כרגע אין ניטור פעיל, והם אינם מונעים Force Stop, ניקוי נתונים, כיבוי נגישות או ביטול מנהל מכשיר." else
                        "The following switches only save preferences; no monitoring is currently active. They do not prevent Force Stop, data clearing, disabling Accessibility, or changing device-admin settings.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MonitorSwitchRow(if (hebrew) "העדפת ניטור עצירה בכוח" else "Force Stop monitoring preference", monitorForceStop) {
                    monitorForceStop = it; saveMonitor(SELF_GUARD_MONITOR_FORCE_STOP, it)
                }
                MonitorSwitchRow(if (hebrew) "העדפת ניטור ניקוי נתונים" else "Clear-data monitoring preference", monitorClearData) {
                    monitorClearData = it; saveMonitor(SELF_GUARD_MONITOR_CLEAR_DATA, it)
                }
                MonitorSwitchRow(if (hebrew) "העדפת ניטור שירות נגישות" else "Accessibility monitoring preference", monitorAccessibility) {
                    monitorAccessibility = it; saveMonitor(SELF_GUARD_MONITOR_ACCESSIBILITY, it)
                }
                MonitorSwitchRow(if (hebrew) "העדפת ניטור הרשאת מנהל מכשיר" else "Device-admin monitoring preference", monitorDeviceAdmin) {
                    monitorDeviceAdmin = it; saveMonitor(SELF_GUARD_MONITOR_DEVICE_ADMIN, it)
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (hebrew) "סטטוס הרשאות חי" else "Live permission checklist", style = MaterialTheme.typography.titleMedium)
                PermissionStatusRow(if (hebrew) "בעל מכשיר (Device Owner)" else "Device Owner", owner, hebrew)
                PermissionStatusRow(if (hebrew) "שירות נגישות" else "Accessibility service", accessibility, hebrew)
                PermissionStatusRow(if (hebrew) "הצגה מעל אפליקציות" else "Display over apps", overlay, hebrew)
                PermissionStatusRow(if (hebrew) "פטור מחיסכון בסוללה" else "Battery optimization exemption", battery, hebrew)
                PermissionStatusRow(if (hebrew) "הרשאת VPN מקומי" else "Local VPN permission", vpn, hebrew)
                PermissionStatusRow(if (hebrew) "גישה לכל הקבצים" else "All files access", allFiles, hebrew)
                PermissionStatusRow(if (hebrew) "התקנת חבילות" else "Install packages", installPackages, hebrew)
                Button(onClick = onOpenWizard, modifier = Modifier.fillMaxWidth()) {
                    Text(if (hebrew) "פתיחת אשף התקנה ו־ADB" else "Open setup & ADB wizard")
                }
                Button(
                    onClick = {
                        val command = "adb shell dpm set-device-owner com.manul.lock/.admin.ManulDeviceAdminReceiver"
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Manul Device Owner command", command))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (hebrew) "העתקת פקודת ADB למחשב" else "Copy ADB command")
                }
                Text(
                    if (hebrew) "הפקודה מיועדת רק למכשיר שבבעלותך או בניהולך, ורק לאחר בדיקת תנאי Android. הפעלת Device Owner עלולה לדרוש הכנה או איפוס של המכשיר." else
                        "Use this command only on a device you own or administer, after checking Android provisioning requirements. Setting Device Owner may require device preparation or reset.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (hebrew) "תיקון הרשאות" else "Permission actions", style = MaterialTheme.typography.titleMedium)
                PermissionActionRow(if (hebrew) "שירות נגישות" else "Accessibility", accessibility, hebrew, if (hebrew) "פתיחה" else "Open") {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                PermissionActionRow(if (hebrew) "הצגה מעל אפליקציות" else "Display over apps", overlay, hebrew, if (hebrew) "פתיחה" else "Open") {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).setData(Uri.parse("package:${context.packageName}")))
                }
                PermissionActionRow(if (hebrew) "חיסכון בסוללה" else "Battery optimization", battery, hebrew, if (hebrew) "פתיחה" else "Open") {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:${context.packageName}")))
                    }
                }
                PermissionActionRow(if (hebrew) "VPN מקומי" else "Local VPN", vpn, hebrew, if (hebrew) "אישור" else "Approve") {
                    VpnService.prepare(context)?.let { context.startActivity(it) }
                }
                PermissionActionRow(if (hebrew) "גישה לכל הקבצים" else "All files access", allFiles, hebrew, if (hebrew) "פתיחה" else "Open") {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).setData(Uri.parse("package:${context.packageName}")))
                    }
                }
                PermissionActionRow(if (hebrew) "התקנת חבילות" else "Install packages", installPackages, hebrew, if (hebrew) "פתיחה" else "Open") {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).setData(Uri.parse("package:${context.packageName}")))
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (hebrew) "הסרת מנעול ואיפוס מערכת" else "Remove Manul & reset", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (hebrew) "פעולות שחרור מלאות עדיין לא מוצגות כאן: נדרש להשלים תחילה מיפוי בעלות לכל מדיניות מערכת. אין לשחרר מדיניות של Switch, SecureGuard או מנהל חיצוני. גם הסרת Device Owner כפופה למגבלות Android ואינה מובטחת מתוך אפליקציה רגילה." else
                        "Full release actions are not exposed yet. Ownership tracking for every system policy must be completed first. Policies owned by Switch, SecureGuard, or another administrator must never be released. Android may also restrict removing Device Owner from an ordinary app.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        TextButton(onClick = { revision++ }, modifier = Modifier.align(Alignment.End)) {
            Text(if (hebrew) "רענון סטטוס" else "Refresh status")
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PermissionStatusRow(title: String, granted: Boolean, hebrew: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Text(
            if (granted) { if (hebrew) "● פעיל" else "● Active" } else { if (hebrew) "● חסר" else "● Missing" },
            color = if (granted) Color(0xFF16A34A) else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun PermissionActionRow(title: String, granted: Boolean, hebrew: Boolean, actionLabel: String, action: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(
                if (granted) { if (hebrew) "מאושר" else "Granted" } else { if (hebrew) "לא אושר" else "Not granted" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = action) { Text(actionLabel) }
    }
}

@Composable
private fun MonitorSwitchRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
