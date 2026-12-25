package com.manul.lock

import android.Manifest
import android.app.AlarmManager
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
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
import android.os.UserManager
import android.provider.Settings
import androidx.compose.foundation.clickable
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.core.content.ContextCompat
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
    val appStopProtectionEnabled = remember(revision) {
        AppStopBlock.isEnabled(preferences)
    }

    val owner = remember(revision) { dpm.isDeviceOwnerApp(context.packageName) }
    // Per-service detail: each Accessibility service is approved
    // separately in Android, so one combined boolean hides exactly
    // which protection is missing.
    val accessibilityServices = remember(revision, hebrew) {
        listOf(
            (if (hebrew) "נגישות: הגדרות ומגירה" else "Accessibility: Settings & shade") to
                isManulAccessibilityServiceEnabled(
                    context, SettingsAndShadeAccessibilityService::class.java,
                ),
            (if (hebrew) "נגישות: WhatsApp" else "Accessibility: WhatsApp") to
                isManulAccessibilityServiceEnabled(
                    context, WhatsAppGuardAccessibilityService::class.java,
                ),
            (if (hebrew) "נגישות: מדיה ומילות מפתח" else "Accessibility: media & keywords") to
                isManulAccessibilityServiceEnabled(
                    context, MediaAndKeywordAccessibilityService::class.java,
                ),
            (if (hebrew) "נגישות: נעילת אפליקציות" else "Accessibility: app lock") to
                isManulAccessibilityServiceEnabled(
                    context, AppLockAccessibilityService::class.java,
                ),
            (if (hebrew) "נגישות: שליטה מרחוק" else "Accessibility: remote control") to
                isManulAccessibilityServiceEnabled(
                    context, RemoteControlAccessibilityService::class.java,
                ),
        )
    }
    val accessibility = accessibilityServices.any { it.second }
    val overlay = remember(revision) { Settings.canDrawOverlays(context) }
    val battery = remember(revision) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || power.isIgnoringBatteryOptimizations(context.packageName)
    }
    val vpn = remember(revision) { VpnService.prepare(context) == null }
    val installPackages = remember(revision) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()
    }
    // Unknown-sources detail: "can install" alone does not say whether
    // a Device Owner restriction blocks unknown sources device-wide,
    // which changes what the user must do next.
    val unknownSourcesDetail = remember(revision, hebrew, installPackages, owner) {
        val restricted = runCatching {
            dpm.getUserRestrictions(admin)
                .getBoolean(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, false)
        }.getOrDefault(false)
        when {
            restricted -> if (hebrew) {
                "חסום במדיניות Device Owner (מקורות לא ידועים אסורים במכשיר)"
            } else {
                "Blocked by Device Owner policy (unknown sources disallowed on this device)"
            }
            Build.VERSION.SDK_INT < Build.VERSION_CODES.O -> if (hebrew) {
                "גרסת Android ישנה — אין הרשאה נפרדת למקורות לא ידועים"
            } else {
                "Older Android — no separate unknown-sources permission"
            }
            installPackages -> if (hebrew) {
                "מותר למנעול להתקין חבילות ממקורות לא ידועים"
            } else {
                "Manul may install packages from unknown sources"
            }
            else -> if (hebrew) {
                "לא אושר למנעול — יש לאשר בהגדרות Android למטה"
            } else {
                "Not granted to Manul — approve it in Android settings below"
            }
        }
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
    fun runtimeGranted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    val location = remember(revision) { runtimeGranted(Manifest.permission.ACCESS_FINE_LOCATION) }
    val backgroundLocation = remember(revision) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || runtimeGranted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }
    val notifications = remember(revision) {
        Build.VERSION.SDK_INT < 33 || runtimeGranted(Manifest.permission.POST_NOTIFICATIONS)
    }
    val usageAccess = remember(revision) {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName) == android.app.AppOpsManager.MODE_ALLOWED
    }
    val writeSettings = remember(revision) { Settings.System.canWrite(context) }
    val exactAlarms = remember(revision) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
    }
    val notificationListener = remember(revision) {
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?.contains(context.packageName) == true
    }
    // Real default-Home state on every Android version, not only the
    // Q+ role: this is what decides whether Home opens the console.
    val homeRole = remember(revision) { ManulHomeLauncher.isDefaultHome(context) }
    val callScreeningRole = remember(revision) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            (context.getSystemService(Context.ROLE_SERVICE) as RoleManager).isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
    }
    val deviceAdmin = remember(revision) { dpm.isAdminActive(admin) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { revision++ }
    val callScreeningLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { revision++ }
    var ownerGrantAttempted by remember { mutableStateOf(false) }
    var ownerGrantNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(owner) {
        if (owner && !ownerGrantAttempted) {
            ownerGrantAttempted = true
            val result = grantRuntimePermissionsIfOwner(context)
            ownerGrantNote = if (hebrew) {
                "מנהל מכשיר פעיל: הוענקו אוטומטית ${result.granted.size} הרשאות רגילות" +
                    if (result.failed.isEmpty()) "." else ", ${result.failed.size} לא הוענקו. " +
                    "הרשאות מיוחדות ותפקידים (נגישות, VPN, סינון שיחות, מסך בית) עדיין דורשים אישור במסכי Android."
            } else {
                "Device Owner active: ${result.granted.size} runtime permissions granted automatically" +
                    if (result.failed.isEmpty()) "." else ", ${result.failed.size} not granted. " +
                    "Special access and roles (accessibility, VPN, call screening, Home) still require Android approval screens."
            }
            revision++
        }
    }
    val uninstallBlocked = remember(revision) {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && owner &&
            runCatching { dpm.isUninstallBlocked(admin, context.packageName) }.getOrDefault(false)
    }
    // Effective block includes the global DISALLOW_UNINSTALL_APPS
    // restriction. The switch below follows Manul's own consent, so
    // cancelling Manul's block works (and shows off) even while the
    // global app-uninstall block stays active.
    val globalUninstallBlocked = remember(revision) {
        runCatching {
            (context.getSystemService(Context.USER_SERVICE) as UserManager)
                .hasUserRestriction(UserManager.DISALLOW_UNINSTALL_APPS)
        }.getOrDefault(false)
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
                if (hebrew) "כל ההרשאות והגדרות החובה" else "All required permissions & settings",
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

        Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (hebrew) "ניהול והרשאות של מנעול" else "Manul administration and permissions",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (hebrew) {
                        "אפשר לכבות כאן בנפרד את חסימת הסרת מנעול ואת חסימת העצירה, ההשבתה וניקוי הנתונים שלה. כך ניתן להחזיר את פעולות הניהול במסך פרטי האפליקציה של Android."
                    } else {
                        "Turn off Manul's uninstall block and its Force stop, Disable and Clear data guard separately here, restoring those actions in Android App Info."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (hebrew) "מניעת הסרת מנעול" else "Prevent Manul uninstall")
                        Text(
                            when {
                                selfProtectionEnabled && !owner ->
                                    if (hebrew) "המתג מופעל, אך נדרש Device Owner" else "Switch on, but Device Owner is required"
                                selfProtectionEnabled && uninstallBlocked ->
                                    if (hebrew) "החסימה מאומתת ב־Android" else "Android confirms the block"
                                selfProtectionEnabled ->
                                    if (hebrew) "הבקשה נשמרה אך החסימה אינה מאומתת" else "Requested, but not confirmed by Android"
                                globalUninstallBlocked ->
                                    if (hebrew) "חסימת הסרת מנעול בוטלה; החסימה הכללית של הסרת אפליקציות עדיין פעילה"
                                    else "Manul's uninstall block is cancelled; the global app-uninstall block is still active"
                                uninstallBlocked ->
                                    if (hebrew) "המתג כבוי, אך הסרת מנעול עדיין חסומה ממקור אחר"
                                    else "Switch off, but Manul uninstall is still blocked from another source"
                                else -> if (hebrew) "כבוי" else "Off"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    // Checked = Manul's own consent, never the effective
                    // state: under the global uninstall restriction the
                    // effective state stays true and would trap this
                    // switch on. Turning off is always allowed.
                    Switch(
                        colors = manulSwitchColors(),
                        checked = selfProtectionEnabled,
                        onCheckedChange = { enabled ->
                            onSelfProtectionChange(enabled)
                            revision++
                        },
                    )
                }
                protectionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (hebrew) "אפשר עצירה וניקוי נתונים של מנעול"
                            else "Allow stopping and clearing Manul data",
                        )
                        Text(
                            if (appStopProtectionEnabled) {
                                if (hebrew) "מנעול מגינה על עצירה, השבתה וניקוי נתונים במסך פרטי האפליקציה"
                                else "Manul guards Force stop, Disable and Clear data in App Info"
                            } else {
                                if (hebrew) "כבוי — פעולות העצירה וניקוי הנתונים אינן נחסמות על ידי מנעול"
                                else "Off — Manul does not block Force stop or Clear data"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        colors = manulSwitchColors(),
                        checked = appStopProtectionEnabled,
                        onCheckedChange = { enabled ->
                            try {
                                AppStopBlock.setEnabled(context, preferences, enabled, hebrew)
                                actionError = null
                            } catch (failure: Exception) {
                                actionError = failure.localizedMessage
                                    ?: if (hebrew) "לא ניתן לשנות את הגנת העצירה של מנעול."
                                    else "Could not change Manul's stop protection."
                            }
                            revision++
                        },
                    )
                }
            }
        }

        Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (hebrew) "סטטוס הרשאות חי" else "Live permission status", style = MaterialTheme.typography.titleMedium)
                ownerGrantNote?.let {
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                PermissionStatusRow(if (hebrew) "בעל מכשיר (Device Owner)" else "Device Owner", owner, hebrew)
                accessibilityServices.forEach { (title, enabled) ->
                    PermissionStatusRow(title, enabled, hebrew)
                }
                if (accessibilityServices.any { !it.second }) {
                    Text(
                        if (hebrew) {
                            "שירות נגישות עלול להתכבות פתאום אחרי עדכון אפליקציה או על ידי חיסכון הסוללה של היצרן. פתחו \"שירות נגישות\" למטה, הפעילו מחדש את שירותי מנעול החסרים, וחזרו לכאן — הסטטוס מתרענן לבד. אם זה חוזר, בטלו חיסכון סוללה למנעול."
                        } else {
                            "An accessibility service can suddenly turn off after an app update or due to the manufacturer's battery saving. Open \"Accessibility\" below, re-enable the missing Manul services, and return here — the status refreshes itself. If it recurs, exempt Manul from battery saving."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { revision++ }) {
                        Text(if (hebrew) "רענון סטטוס" else "Refresh status")
                    }
                }
                PermissionStatusRow(if (hebrew) "הצגה מעל אפליקציות" else "Display over apps", overlay, hebrew)
                PermissionStatusRow(if (hebrew) "פטור מחיסכון בסוללה" else "Battery optimization exemption", battery, hebrew)
                PermissionStatusRow(if (hebrew) "הרשאת VPN מקומי" else "Local VPN permission", vpn, hebrew)
                PermissionStatusRow(if (hebrew) "התקנת חבילות" else "Install packages", installPackages, hebrew)
                PermissionInfoRow(
                    if (hebrew) "מקורות לא ידועים" else "Unknown sources",
                    unknownSourcesDetail,
                )
                PermissionInfoRow(if (hebrew) "גישה לכל הקבצים" else "All Files access", allFilesAccessStatus)
                PermissionStatusRow(if (hebrew) "מיקום" else "Location", location, hebrew)
                PermissionStatusRow(if (hebrew) "מיקום ברקע" else "Background location", backgroundLocation, hebrew)
                PermissionStatusRow(if (hebrew) "התראות" else "Notifications", notifications, hebrew)
                PermissionStatusRow(if (hebrew) "גישה לנתוני שימוש" else "Usage access", usageAccess, hebrew)
                PermissionStatusRow(if (hebrew) "שינוי הגדרות מערכת" else "Modify system settings", writeSettings, hebrew)
                PermissionStatusRow(if (hebrew) "אזעקות מדויקות" else "Exact alarms", exactAlarms, hebrew)
                PermissionStatusRow(if (hebrew) "גישה להתראות" else "Notification access", notificationListener, hebrew)
                PermissionStatusRow(if (hebrew) "מסך בית (לאונצ'ר/קונסולה)" else "Home app (launcher/console)", homeRole, hebrew)
                PermissionStatusRow(if (hebrew) "סינון שיחות" else "Call screening", callScreeningRole, hebrew)
                PermissionStatusRow(if (hebrew) "מנהל מכשיר" else "Device admin", deviceAdmin, hebrew)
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

        Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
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
                PermissionActionRow(if (hebrew) "מיקום" else "Location", location, hebrew) {
                    if (location) openSystemSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:${context.packageName}")))
                    else permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }
                PermissionActionRow(if (hebrew) "מיקום ברקע" else "Background location", backgroundLocation, hebrew) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && location && !backgroundLocation) {
                        permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
                    } else {
                        openSystemSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:${context.packageName}")))
                    }
                }
                PermissionActionRow(if (hebrew) "התראות" else "Notifications", notifications, hebrew) {
                    if (Build.VERSION.SDK_INT >= 33 && !notifications) permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                    else openSystemSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }
                PermissionActionRow(if (hebrew) "גישה לנתוני שימוש" else "Usage access", usageAccess, hebrew) {
                    openSystemSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                }
                PermissionActionRow(if (hebrew) "שינוי הגדרות מערכת" else "Modify system settings", writeSettings, hebrew) {
                    openSystemSettings(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).setData(Uri.parse("package:${context.packageName}")))
                }
                PermissionActionRow(if (hebrew) "אזעקות מדויקות" else "Exact alarms", exactAlarms, hebrew) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) openSystemSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).setData(Uri.parse("package:${context.packageName}")))
                }
                PermissionActionRow(if (hebrew) "גישה להתראות" else "Notification access", notificationListener, hebrew) {
                    openSystemSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
                PermissionActionRow(if (hebrew) "מסך בית (לאונצ'ר/קונסולה)" else "Home app (launcher/console)", homeRole, hebrew) {
                    // Same request as the launcher screen: enables the
                    // HOME component first (a disabled one never
                    // appears in Home settings and cannot be granted
                    // the role), then the system role dialog.
                    try {
                        // Already approved: do not reopen a general
                        // Home chooser. Owner sets it silently and
                        // non-owner direct ROLE_HOME approval is only
                        // requested when Manul does not hold it yet.
                        ManulHomeLauncher.requestHomeRole(context)
                    } catch (failure: IllegalStateException) {
                        actionError = failure.localizedMessage
                    }
                }
                PermissionActionRow(if (hebrew) "סינון שיחות" else "Call screening", callScreeningRole, hebrew) {
                    if (!callScreeningRole) {
                        val intent = callScreeningRoleIntent(context)
                        val opened = intent != null && runCatching {
                            callScreeningLauncher.launch(intent)
                        }.isSuccess
                        actionError = when {
                            opened && intent?.action == Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS ->
                                if (hebrew) {
                                    "בחרו את מנעול תחת ״אפליקציית זיהוי שיחות וספאם״ / סינון שיחות."
                                } else {
                                    "Choose Manul under Caller ID & spam / call screening."
                                }
                            opened -> null
                            else -> if (hebrew) {
                                "לא ניתן לפתוח את בקשת תפקיד סינון השיחות במכשיר הזה."
                            } else {
                                "The call-screening role request could not be opened on this device."
                            }
                        }
                    }
                }
                PermissionActionRow(if (hebrew) "מנהל מכשיר" else "Device admin", deviceAdmin, hebrew) {
                    openSystemSettings(Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin))
                }
            }
        }

        Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (hebrew) "שחזור מלא, ביטול ניהול והסרת מנעול" else "Full restore, deactivation & removal", style = MaterialTheme.typography.titleMedium)
                // Full-restore flow (only here, inside all permissions):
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
    Row(
        Modifier.fillMaxWidth().clickable(onClick = action),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
