package com.manul.lock

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.app.admin.DevicePolicyManager
import android.os.UserManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ParentalApp(
    val packageName: String,
    val label: String,
    val system: Boolean,
    val launcher: Boolean,
)
private data class ParentalRule(val id: String, val title: String, val titleHe: String)
private enum class ParentalAppFilter { LAUNCHER, USER, SYSTEM, ALL, PROTECTED }

private val parentalSettingsRules = listOf(
    ParentalRule("open", "Open", "פתח"),
    ParentalRule("uninstall", "Uninstall", "הסר התקנה"),
    ParentalRule("disable", "Disable", "השבת"),
    ParentalRule("archive", "Archive", "העבר לארכיון"),
    ParentalRule("force_stop", "Force Stop", "אילוץ עצירה"),
    ParentalRule("clear_data", "Clear Data / Storage", "נקה נתונים / אחסון"),
    ParentalRule("clear_cache", "Clear Cache", "נקה מטמון"),
)

@Composable
fun ParentalControlScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var apps by remember { mutableStateOf<List<ParentalApp>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ParentalAppFilter.LAUNCHER) }
    var selectedApp by remember { mutableStateOf<ParentalApp?>(null) }
    var protectedSystemPackage by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf("") }
    var actionSucceeded by remember { mutableStateOf(false) }
    var enabledSettings by remember { mutableStateOf(loadSettingsRules(preferences)) }
    var mediaPackages by remember {
        mutableStateOf(preferences.getStringSet(ParentalControlPreferences.MEDIA_PACKAGES, emptySet()).orEmpty().toSet())
    }
    var whatsappFilter by remember {
        mutableStateOf(preferences.getBoolean(ParentalControlPreferences.WHATSAPP_FILTER, false))
    }
    var settingsServiceEnabled by remember {
        mutableStateOf(isManulAccessibilityServiceEnabled(context, SettingsAndShadeAccessibilityService::class.java))
    }
    var whatsappServiceEnabled by remember {
        mutableStateOf(isManulAccessibilityServiceEnabled(context, WhatsAppGuardAccessibilityService::class.java))
    }
    var mediaServiceEnabled by remember {
        mutableStateOf(isManulAccessibilityServiceEnabled(context, MediaAndKeywordAccessibilityService::class.java))
    }
    val accessibilityWatchdogWarning =
        (enabledSettings.isNotEmpty() && !settingsServiceEnabled) ||
            ((whatsappFilter ||
                preferences.getBoolean(ParentalControlPreferences.WHATSAPP_CHANNELS, false) ||
                preferences.getBoolean(ParentalControlPreferences.WHATSAPP_STATUS, false)) &&
                !whatsappServiceEnabled) ||
            ((mediaPackages.isNotEmpty() || listOf(
                ParentalControlPreferences.WEBVIEW,
                ParentalControlPreferences.VIDEO,
                ParentalControlPreferences.EXTERNAL_VIDEO,
                ParentalControlPreferences.SHORTS,
                ParentalControlPreferences.REELS,
            ).any { preferences.getBoolean(it, false) }) && !mediaServiceEnabled)

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadParentalApps(context) }
    }

    val visibleApps = apps.filter { app ->
        val hasRules = enabledSettings[app.packageName].orEmpty().isNotEmpty() ||
            app.packageName in mediaPackages
        val matchesFilter = when (filter) {
            ParentalAppFilter.LAUNCHER -> app.launcher
            ParentalAppFilter.USER -> !app.system
            ParentalAppFilter.SYSTEM -> app.system
            ParentalAppFilter.ALL -> true
            ParentalAppFilter.PROTECTED -> hasRules
        }
        matchesFilter && (
            app.label.contains(search, ignoreCase = true) ||
                app.packageName.contains(search, ignoreCase = true)
            )
    }
    val isRtl = hebrew
    val controlAtStart = controlsOnRight == isRtl

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
                Text(
                    if (hebrew) "בקרת הורים" else "Parental Controls",
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
        }
        item {
            if (actionError.isNotBlank()) Text(
                actionError,
                color = if (actionSucceeded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            Text(
                if (hebrew) {
                    "שירותים — הגדרות: ${if (settingsServiceEnabled) "פעיל" else "כבוי"} · WhatsApp: ${if (whatsappServiceEnabled) "פעיל" else "כבוי"} · מדיה: ${if (mediaServiceEnabled) "פעיל" else "כבוי"}"
                } else {
                    "Services — Settings: ${if (settingsServiceEnabled) "On" else "Off"} · WhatsApp: ${if (whatsappServiceEnabled) "On" else "Off"} · Media: ${if (mediaServiceEnabled) "On" else "Off"}"
                },
                color = if (accessibilityWatchdogWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Text(
                if (hebrew) {
                    "שלושת השירותים מאושרים בנפרד בהגדרות הנגישות של Android. הסטטוס מתרענן בחזרה למסך זה."
                } else {
                    "The three services are approved separately in Android Accessibility settings. Status refreshes when you return here."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = {
                settingsServiceEnabled = isManulAccessibilityServiceEnabled(
                    context, SettingsAndShadeAccessibilityService::class.java,
                )
                whatsappServiceEnabled = isManulAccessibilityServiceEnabled(
                    context, WhatsAppGuardAccessibilityService::class.java,
                )
                mediaServiceEnabled = isManulAccessibilityServiceEnabled(
                    context, MediaAndKeywordAccessibilityService::class.java,
                )
            }) {
                Text(if (hebrew) "רענון סטטוס" else "Refresh status")
            }
        }
        if (accessibilityWatchdogWarning) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (hebrew) {
                            "אזהרה: שירות נגישות הדרוש לכללים הפעילים אינו זמין. יש לבדוק אותו בהגדרות Android."
                        } else {
                            "Warning: an Accessibility service required by active rules is unavailable. Check it in Android Settings."
                        },
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        if (hebrew) {
                            "השירות קורא אירועי נגישות רק כדי לאכוף את הכללים שבחרתם. התוכן נשאר במכשיר ואינו נשמר או נשלח."
                        } else {
                            "The service reads accessibility events only to enforce rules you choose. Content stays on-device and is not stored or sent."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (hebrew) "פתיחת הגדרות נגישות" else "Open Accessibility Settings")
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (hebrew) "שחזור אפשרות הסרה וניקוי נתונים" else "Restore uninstall and clear-data actions",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (hebrew) "מכבה את חסימות מנעול המקומיות להסרת אפליקציות, ניקוי נתונים, אילוץ עצירה וחסימת כיבוי מנעול דרך ההגדרות. הגבלות ממקור שליטה מרחוק או מנהל אחר לא יימחקו." else
                            "Turns off Manul's local uninstall, clear-data, force-stop, and block-stopping-Manul-from-Settings blocks. Restrictions from remote management or another administrator are not removed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            actionSucceeded = false
                            try {
                                // Cancel the app-stop block first (restores its
                                // snapshot), then clear the remaining local rules.
                                AppStopBlock.setEnabled(context, preferences, false, hebrew)
                                val nextRules = enabledSettings.mapValues { (_, actions) ->
                                    actions - setOf("uninstall", "clear_data", "force_stop")
                                }.filterValues { it.isNotEmpty() }
                                saveSettingsRules(preferences, nextRules)
                                enabledSettings = nextRules
                                check(preferences.edit().putBoolean("force_stop_clear", false).commit()) {
                                    "Could not turn off the clear-data protection."
                                }
                                SettingPolicyEnforcementManager.setManualRestriction(
                                    context, UserManager.DISALLOW_UNINSTALL_APPS, false,
                                )
                                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                                val restrictions = if (dpm.isDeviceOwnerApp(context.packageName)) {
                                    dpm.getUserRestrictions(manulAdminComponent(context))
                                } else null
                                val stillBlocked = restrictions?.let {
                                    it.getBoolean(UserManager.DISALLOW_UNINSTALL_APPS, false) ||
                                        it.getBoolean(UserManager.DISALLOW_APPS_CONTROL, false)
                                } == true
                                actionSucceeded = !stillBlocked
                                actionError = if (stillBlocked) {
                                    if (hebrew) "עדיין קיימת הגבלה על הסרה או ניהול אפליקציות ממקור אחר. מנעול לא הסיר אותה." else
                                        "An uninstall or app-control restriction remains from another management source. Manul did not remove it."
                                } else {
                                    if (hebrew) "חסימות ההסרה וניקוי הנתונים של מנעול כובו." else
                                        "Manul's uninstall and clear-data blocks were turned off."
                                }
                            } catch (failure: Exception) {
                                actionSucceeded = false
                                actionError = failure.localizedMessage ?: if (hebrew) "לא ניתן לשחזר את אפשרויות הניהול." else
                                    "Could not restore app-management actions."
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (hebrew) "אפשר הסרה וניקוי נתונים" else "Allow uninstall and clear data")
                    }
                }
            }
        }

        item {
            ParentalSwitch(
                title = if (hebrew) "חסימת עדכונים וערוצים ב-WhatsApp" else "Block WhatsApp Updates and Channels",
                description = if (hebrew) {
                    "ב-WhatsApp וב-WhatsApp Business, מעבר לסטטוס או לערוצים יחזיר לצ'אטים."
                } else {
                    "In WhatsApp and WhatsApp Business, opening Status or Channels returns to Chats."
                },
                checked = whatsappFilter,
                checkboxMode = checkboxMode,
                controlAtStart = controlAtStart,
                onCheckedChange = {
                    whatsappFilter = it
                    preferences.edit().putBoolean(ParentalControlPreferences.WHATSAPP_FILTER, it).apply()
                },
            )
        }
        item {
            Text(
                if (hebrew) "הגנה לפי אפליקציה" else "Per-app protection",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                if (hebrew) {
                    "הפעילו כלל לכל אפליקציה ובחרו בנפרד אילו פעולות ניהול או סוגי מדיה לחסום. כל הכללים כבויים כברירת מחדל."
                } else {
                    "Enable rules per app and choose which management actions or media types to block. All rules are OFF by default."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (hebrew) "חיפוש אפליקציה" else "Search apps") },
                singleLine = true,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ParentalAppFilter.entries.forEach { option ->
                    FilterChip(
                        selected = filter == option,
                        onClick = { filter = option },
                        label = {
                            Text(
                                when (option) {
                                    ParentalAppFilter.LAUNCHER -> if (hebrew) "מסך הבית" else "Launcher"
                                    ParentalAppFilter.USER -> if (hebrew) "מותקנות" else "User"
                                    ParentalAppFilter.SYSTEM -> if (hebrew) "מערכת" else "System"
                                    ParentalAppFilter.ALL -> if (hebrew) "הכל" else "All"
                                    ParentalAppFilter.PROTECTED -> if (hebrew) "מוגנות" else "Protected"
                                },
                            )
                        },
                    )
                }
            }
        }
        items(visibleApps, key = { it.packageName }) { app ->
            val activeSettings = enabledSettings[app.packageName].orEmpty()
            val mediaBlocked = app.packageName in mediaPackages
            Card(
                modifier = Modifier.fillMaxWidth().clickable { selectedApp = app },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LauncherAppIcon(LauncherApp(app.label, app.packageName, 0), Modifier.size(40.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        Text(
                            app.packageName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if (activeSettings.isNotEmpty() || mediaBlocked) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                if (hebrew) "מוגנת" else "Protected",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }

    selectedApp?.let { app ->
        val activeSettings = enabledSettings[app.packageName].orEmpty()
        val mediaBlocked = app.packageName in mediaPackages
        AlertDialog(
            onDismissRequest = { selectedApp = null },
            title = { Text(app.label, maxLines = 1) },
            text = {
                Column(
                    Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ParentalSwitch(
                        title = if (hebrew) "הגנה על פעולות ניהול" else "Protect management actions",
                        description = null,
                        checked = activeSettings.isNotEmpty(),
                        checkboxMode = checkboxMode,
                        controlAtStart = controlAtStart,
                        onCheckedChange = { enabled ->
                            if (enabled && app.system) {
                                protectedSystemPackage = app.packageName
                            } else {
                                val suspendedKey = "parental_suspended_rules_" + app.packageName
                                val next = if (enabled) {
                                    activeSettings.ifEmpty {
                                        preferences.getStringSet(suspendedKey, null)?.toSet()?.ifEmpty { setOf("uninstall") }
                                            ?: setOf("uninstall")
                                    }
                                } else {
                                    preferences.edit().putStringSet(suspendedKey, activeSettings).apply()
                                    emptySet()
                                }
                                enabledSettings = enabledSettings + (app.packageName to next)
                                saveSettingsRules(preferences, enabledSettings)
                            }
                        },
                    )
                    parentalSettingsRules.forEach { rule ->
                        ParentalSwitch(
                            title = if (hebrew) rule.titleHe else rule.title,
                            description = null,
                            checked = rule.id in activeSettings,
                            checkboxMode = checkboxMode,
                            controlAtStart = controlAtStart,
                            onCheckedChange = { enabled ->
                                if (enabled && app.system) {
                                    protectedSystemPackage = app.packageName
                                } else {
                                    val next = if (enabled) activeSettings + rule.id else activeSettings - rule.id
                                    enabledSettings = enabledSettings + (app.packageName to next)
                                    saveSettingsRules(preferences, enabledSettings)
                                }
                            },
                        )
                    }
                    ParentalSwitch(
                        title = if (hebrew) "חסימת WebView ונגן וידאו מלא" else "Block WebViews and full-screen video",
                        description = null,
                        checked = mediaBlocked,
                        checkboxMode = checkboxMode,
                        controlAtStart = controlAtStart,
                        onCheckedChange = { enabled ->
                            if (enabled && app.system) {
                                protectedSystemPackage = app.packageName
                            } else {
                                mediaPackages = if (enabled) mediaPackages + app.packageName else mediaPackages - app.packageName
                                preferences.edit().putStringSet(
                                    ParentalControlPreferences.MEDIA_PACKAGES,
                                    mediaPackages.toSet(),
                                ).apply()
                            }
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedApp = null }) {
                    Text(if (hebrew) "סגירה" else "Close")
                }
            },
        )
    }

    protectedSystemPackage?.let { packageName ->
        SystemAppWarningDialog(
            onDismiss = { protectedSystemPackage = null },
            onHide = {
                protectedSystemPackage = null
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { hideSystemApp(context, packageName) }
                        actionError = ""
                    } catch (failure: SecurityException) {
                        actionError = failure.localizedMessage ?: "Android denied hiding the app."
                    } catch (failure: IllegalStateException) {
                        actionError = failure.localizedMessage ?: "Android did not hide the app."
                    } catch (failure: IllegalArgumentException) {
                        actionError = failure.localizedMessage ?: "Invalid app."
                    }
                }
            },
        )
    }

    androidx.compose.runtime.DisposableEffect(context, lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                settingsServiceEnabled =
                    isManulAccessibilityServiceEnabled(context, SettingsAndShadeAccessibilityService::class.java)
                whatsappServiceEnabled =
                    isManulAccessibilityServiceEnabled(context, WhatsAppGuardAccessibilityService::class.java)
                mediaServiceEnabled =
                    isManulAccessibilityServiceEnabled(context, MediaAndKeywordAccessibilityService::class.java)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

@Composable
private fun ParentalSwitch(
    title: String,
    description: String?,
    checked: Boolean,
    checkboxMode: Boolean,
    controlAtStart: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (controlAtStart) ParentalControl(checked, checkboxMode, onCheckedChange)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (!controlAtStart) ParentalControl(checked, checkboxMode, onCheckedChange)
    }
}

@Composable
private fun ParentalControl(
    checked: Boolean,
    checkboxMode: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    if (checkboxMode) {
        androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = onCheckedChange)
    } else {
        Switch(checked = checked, onCheckedChange = onCheckedChange, colors = manulSwitchColors())
    }
}

@Composable
private fun CompactParentalAppRow(
    app: ParentalApp,
    context: Context,
    protectedLabel: String,
    protected: Boolean,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LauncherAppIcon(LauncherApp(app.label, app.packageName, 0), Modifier.size(38.dp))
            Column(Modifier.weight(1f)) {
                Text(app.label, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                Text(
                    app.packageName,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (protected) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        protectedLabel,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

private fun loadSettingsRules(preferences: SharedPreferences): Map<String, Set<String>> {
    val result = mutableMapOf<String, MutableSet<String>>()
    ParentalControlPreferences.settingsActions.forEach { action ->
        preferences.getStringSet(ParentalControlPreferences.SETTINGS_PREFIX + action, emptySet())
            .orEmpty()
            .forEach { packageName -> result.getOrPut(packageName) { mutableSetOf() }.add(action) }
    }
    return result.mapValues { it.value.toSet() }
}

private fun saveSettingsRules(preferences: SharedPreferences, rules: Map<String, Set<String>>) {
    preferences.edit().apply {
        ParentalControlPreferences.settingsActions.forEach { action ->
            putStringSet(
                ParentalControlPreferences.SETTINGS_PREFIX + action,
                rules.filterValues { action in it }.keys,
            )
        }
    }.apply()
}

private fun loadParentalApps(context: Context): List<ParentalApp> {
    val packageManager = context.packageManager
    val launchablePackages = packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        PackageManager.MATCH_ALL,
    ).mapTo(mutableSetOf()) { it.activityInfo.packageName }
    return packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
        .asSequence()
        .filter { it.packageName != context.packageName }
        .map { info ->
            ParentalApp(
                packageName = info.packageName,
                label = packageManager.getApplicationLabel(info).toString(),
                system = info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0,
                launcher = info.packageName in launchablePackages,
            )
        }
        .sortedBy { it.label.lowercase() }
        .toList()
}
