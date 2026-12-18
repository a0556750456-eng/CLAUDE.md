package com.manul.lock

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

data class StageFiveGuardRule(
    val id: String,
    val title: String,
    val titleHe: String,
    val description: String,
    val descriptionHe: String,
    val defaultEnabled: Boolean = false,
) {
    val preferenceKey: String get() = "guard_$id"
}

val stageFiveGuardRules = listOf(
    StageFiveGuardRule("quick_settings_edit", "Block Quick Settings edit", "חסימת עריכת ההגדרות המהירות", "Dismiss the System UI edit-pencil screen when enabled.", "סגירת מסך עריכת ההגדרות המהירות."),
    StageFiveGuardRule("quick_settings_gear", "Block Quick Settings Settings gear", "חסימת גלגל השיניים בהגדרות המהירות", "Dismiss Settings navigation opened from Quick Settings.", "סגירת מעבר להגדרות מתוך ההגדרות המהירות."),
    StageFiveGuardRule("status_bar", "Disable status bar and notification shade", "השבתת שורת המצב ומגירת ההתראות", "Requires active Device Owner; Accessibility provides best-effort shade dismissal.", "נדרש בעל מכשיר פעיל; הנגישות מספקת סגירה כמיטב יכולתה."),
    StageFiveGuardRule("settings_owner_hidden", "Hide System Settings through Device Owner", "הסתרת הגדרות המערכת דרך מנהל מערכת (ללא תלות בנגישות)", "Hides System Settings and disables the status bar using Device Owner, independently of Accessibility.", "הסתרת הגדרות המערכת והשבתת שורת המצב באמצעות בעל המכשיר, ללא תלות בנגישות."),
    StageFiveGuardRule("reset_options", "Block reset options screens", "חסימת מסכי אפשרויות איפוס", "Return from Android reset-options screens.", "חזרה ממסכי אפשרויות האיפוס של Android."),
    StageFiveGuardRule("hardware_power", "Dismiss power-menu screens", "סגירת מסכי תפריט ההפעלה", "Best-effort Accessibility dismissal; hardware-key interception is not guaranteed by Android.", "סגירה כמיטב יכולת הנגישות; Android אינה מבטיחה חסימת מקשי חומרה."),
    StageFiveGuardRule("hardware_screenshot", "Dismiss screenshot surfaces", "סגירת ממשקי צילום המסך", "Dismiss visible screenshot UI; hardware screenshot shortcuts cannot be intercepted reliably.", "סגירת ממשק צילום מסך גלוי; לא ניתן להבטיח חסימת קיצורי חומרה."),
    StageFiveGuardRule("on_screen_keyword", "On-screen keyword guard", "חסימת מילות מפתח על המסך", "Clear matching editable text or return from a matching screen. Processing stays offline.", "מחיקת טקסט תואם משדות עריכה או חזרה ממסך תואם. העיבוד מקומי."),
    StageFiveGuardRule("settings_search", "Settings Search", "חיפוש בהגדרות", "Block entry into Android Settings search.", "חסימת כניסה לחיפוש בהגדרות."),
    StageFiveGuardRule("settings_network", "Network & Internet", "רשת ואינטרנט", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_connected", "Connected Devices", "מכשירים מחוברים", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_apps", "Apps", "אפליקציות", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_notifications", "Notifications", "התראות", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_battery", "Battery", "סוללה", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_storage", "Storage", "אחסון", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_sound", "Sound & Vibration", "צליל ורטט", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_display", "Display", "תצוגה", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_wallpaper", "Wallpaper & Style", "טפט וסגנון", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_accessibility", "Accessibility", "נגישות", "Block this Android Settings section. Anti-Tamper for Manul's entry is separate.", "חסימת אזור זה. הגנת מנעול נפרדת."),
    StageFiveGuardRule("settings_security", "Security & Privacy", "אבטחה ופרטיות", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_location", "Location", "מיקום", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_emergency", "Safety & Emergency", "בטיחות וחירום", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_accounts", "Passwords & Accounts", "סיסמאות וחשבונות", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_wellbeing", "Digital Wellbeing", "רווחה דיגיטלית", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_google", "Google", "Google", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_system", "System", "מערכת", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_about", "About Phone", "מידע על הטלפון", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_scheduled_power", "Scheduled Power On/Off", "הפעלה וכיבוי מתוזמנים", "Block this Android Settings section.", "חסימת אזור זה בהגדרות Android."),
    StageFiveGuardRule("settings_smart_key", "Smart Key", "מקש חכם", "OEM-specific; availability depends on the device.", "תלוי ביצרן ובדגם."),
    StageFiveGuardRule("settings_smart_assistant", "Smart Assistant", "עוזר חכם", "OEM-specific; availability depends on the device.", "תלוי ביצרן ובדגם."),
    StageFiveGuardRule("settings_smart_controls", "Smart Controls", "בקרות חכמות", "OEM-specific; availability depends on the device.", "תלוי ביצרן ובדגם."),
    StageFiveGuardRule("settings_memory_expansion", "Memory Expansion", "הרחבת זיכרון", "OEM-specific; availability depends on the device.", "תלוי ביצרן ובדגם."),
    StageFiveGuardRule("anti_tamper", "Protect Manul settings", "הגנה על הגדרות מנעול", "Basic self-protection is OFF by default. It is not a password lock and never re-enables Accessibility.", "הגנה בסיסית כבויה כברירת מחדל. זו אינה נעילת סיסמה והיא לא מפעילה נגישות מחדש."),
)

@Composable
fun StageFiveSettingsScreen(
    preferences: android.content.SharedPreferences,
    hebrew: Boolean,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    favoriteStates: Map<String, Boolean>,
    onFavorite: (StageFiveGuardRule, Boolean) -> Unit,
    onToggle: (StageFiveGuardRule, Boolean) -> Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var enabledStates by remember {
        mutableStateOf(stageFiveGuardRules.associate { rule ->
            rule.id to preferences.getBoolean(rule.preferenceKey, rule.defaultEnabled)
        })
    }
    var keywords by remember {
        mutableStateOf(preferences.getStringSet("guard_keywords", emptySet()).orEmpty().joinToString("\n"))
    }
    var message by remember { mutableStateOf("") }
    var watchdogMessage by remember { mutableStateOf("") }
    var watchdogEnabled by remember {
        mutableStateOf(preferences.getBoolean(AccessibilityWatchdogService.ENABLED, false))
    }
    var watchdogFavorite by remember { mutableStateOf(preferences.getBoolean("favorite_watchdog", false)) }
    val watchdogRunning by AccessibilityWatchdogService.running.collectAsState()
    var serviceStatus by remember { mutableStateOf(readServiceStatus(context)) }
    val settingsServiceRequired = stageFiveGuardRules.any { rule ->
        rule.id !in setOf("status_bar", "settings_owner_hidden") && enabledStates[rule.id] == true
    }
    val whatsappServiceRequired =
        preferences.getBoolean(ParentalControlPreferences.WHATSAPP_FILTER, false)
    val mediaServiceRequired = enabledStates["on_screen_keyword"] == true ||
        preferences.getStringSet(ParentalControlPreferences.MEDIA_PACKAGES, emptySet()).orEmpty().isNotEmpty()
    val watchdogWarning =
        (settingsServiceRequired && !serviceStatus.settings) ||
            (whatsappServiceRequired && !serviceStatus.whatsapp) ||
            (mediaServiceRequired && !serviceStatus.media)

    DisposableEffect(context, lifecycleOwner, enabledStates) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                serviceStatus = readServiceStatus(context)
                watchdogEnabled = preferences.getBoolean(AccessibilityWatchdogService.ENABLED, false)
                val settingsRulesActive = stageFiveGuardRules.any { rule ->
                    rule.id !in setOf("status_bar", "settings_owner_hidden") && enabledStates[rule.id] == true
                }
                val whatsAppActive = preferences.getBoolean(ParentalControlPreferences.WHATSAPP_FILTER, false)
                val mediaActive = enabledStates["on_screen_keyword"] == true ||
                    preferences.getStringSet(ParentalControlPreferences.MEDIA_PACKAGES, emptySet()).orEmpty().isNotEmpty()
                if (
                    (settingsRulesActive && !serviceStatus.settings) ||
                    (whatsAppActive && !serviceStatus.whatsapp) ||
                    (mediaActive && !serviceStatus.media)
                ) {
                    message = if (hebrew) "אזהרה: שירות נגישות הדרוש להגבלות פעילות אינו זמין." else "Warning: an Accessibility service required by active restrictions is unavailable."
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(preferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == AccessibilityWatchdogService.ENABLED) {
                watchdogEnabled = preferences.getBoolean(AccessibilityWatchdogService.ENABLED, false)
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
                Text(
                    if (hebrew) "הגנות מערכת ונגישות · ${enabledStates.values.count { it }}/${stageFiveGuardRules.size}" else "System & Accessibility Guards · ${enabledStates.values.count { it }}/${stageFiveGuardRules.size}",
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            Text(
                if (hebrew) "ההגנות כבויות כברירת מחדל. חסימת מקשי חומרה היא כמיטב יכולת Android בלבד." else "Guards are OFF by default. Hardware-key blocking is best-effort only on Android.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (watchdogWarning) {
                Text(
                    if (hebrew) "אזהרת הגנה: שירות נגישות הדרוש לכללים פעילים אינו זמין." else "Watchdog warning: an Accessibility service required by active rules is unavailable.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (hebrew) "השעיית חירום בהיעדר נגישות" else "Emergency suspension when Accessibility is unavailable", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (hebrew) "מנטר את השירותים בהתראה קבועה ומשעה אפליקציות שנבחרו במרכז האפליקציות. לאחר מכן יש לשחרר אותן ידנית. אינו פועל לאחר עצירה מאולצת." else "Uses an ongoing notification and suspends apps selected in App Center. Afterwards, release them manually. It cannot run after force-stop.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = {
                    watchdogFavorite = !watchdogFavorite
                    preferences.edit().putBoolean("favorite_watchdog", watchdogFavorite).apply()
                }) { Text(if (watchdogFavorite) "★" else "☆") }
                val setWatchdog: (Boolean) -> Unit = { checked ->
                    val dpm = context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
                    when {
                        checked && !dpm.isDeviceOwnerApp(context.packageName) ->
                            watchdogMessage = if (hebrew) "נדרשת הרשאת בעל מכשיר." else "Device Owner is required."
                        checked && preferences.getStringSet(AccessibilityWatchdogService.TARGETS, emptySet()).orEmpty().isEmpty() ->
                            watchdogMessage = if (hebrew) "בחרו אפליקציות לניטור חירום במרכז האפליקציות." else "Select emergency-watchdog apps in App Center."
                        else -> {
                            preferences.edit().putBoolean(AccessibilityWatchdogService.ENABLED, checked).apply()
                            try {
                                if (checked) {
                                    context.startForegroundService(Intent(context, AccessibilityWatchdogService::class.java))
                                } else {
                                    context.stopService(Intent(context, AccessibilityWatchdogService::class.java))
                                    PolicyEnforcementManager.setSourcePackages(
                                        context,
                                        RestrictionSource.ACCESSIBILITY_WATCHDOG,
                                        emptySet(),
                                    )
                                }
                                watchdogEnabled = checked
                                watchdogMessage = if (!checked) {
                                    if (hebrew) "השעיה תוסר רק לאחר שכל מקורות החסימה הוסרו." else "A suspension is released only after every owning restriction is removed."
                                } else ""
                            } catch (error: SecurityException) {
                                preferences.edit().putBoolean(AccessibilityWatchdogService.ENABLED, false).apply()
                                watchdogEnabled = false
                                watchdogMessage = error.localizedMessage ?: "Cannot start accessibility watchdog."
                            } catch (error: IllegalStateException) {
                                preferences.edit().putBoolean(AccessibilityWatchdogService.ENABLED, false).apply()
                                watchdogEnabled = false
                                watchdogMessage = error.localizedMessage ?: "Cannot start accessibility watchdog."
                            }
                        }
                    }
                }
                if (checkboxMode) {
                    androidx.compose.material3.Checkbox(checked = watchdogEnabled, onCheckedChange = setWatchdog)
                } else {
                    Switch(checked = watchdogEnabled, onCheckedChange = setWatchdog, colors = manulSwitchColors())
                }
            }
            if (watchdogMessage.isNotEmpty()) {
                Text(watchdogMessage, color = MaterialTheme.colorScheme.error)
            }
            if (watchdogEnabled && !watchdogRunning) {
                Text(
                    if (hebrew) "אם הניטור לא הופעל, כבו והפעילו אותו שוב. בדקו את התראת השירות." else
                        "If monitoring did not start, turn it off and on again. Check the service notification.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (hebrew) "שירותי נגישות ייעודיים" else "Dedicated Accessibility services", style = MaterialTheme.typography.titleMedium)
                    Text(if (hebrew) "יש שלושה שירותים נפרדים, וכל אחד מאושר בנפרד במסך האישור של Android — אישור אחד לא מפעיל את האחרים. יש להפעיל רק שירותים הדרושים לכללים שבחרתם. הסטטוס מתרענן בחזרה למסך זה." else "There are three separate services, each approved separately in Android's own approval screen — approving one does not enable the others. Enable only services needed by your selected rules. Status refreshes when you return here.")
                    Text(if (hebrew) "הגדרות ומגירה: ${if (serviceStatus.settings) "פעיל" else "כבוי"} · WhatsApp: ${if (serviceStatus.whatsapp) "פעיל" else "כבוי"} · מדיה ומילות מפתח: ${if (serviceStatus.media) "פעיל" else "כבוי"}" else "Settings/shade: ${if (serviceStatus.settings) "On" else "Off"} · WhatsApp: ${if (serviceStatus.whatsapp) "On" else "Off"} · Media/keyword: ${if (serviceStatus.media) "On" else "Off"}")
                    Button(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                        Text(if (hebrew) "פתיחת הגדרות נגישות" else "Open Accessibility Settings")
                    }
                    TextButton(onClick = { serviceStatus = readServiceStatus(context) }) {
                        Text(if (hebrew) "רענון סטטוס" else "Refresh status")
                    }
                }

            }
        }
        items(stageFiveGuardRules, key = { it.id }) { rule ->
            val enabled = enabledStates[rule.id] == true
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (hebrew) rule.titleHe else rule.title, style = MaterialTheme.typography.titleSmall)
                    Text(if (hebrew) rule.descriptionHe else rule.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { onFavorite(rule, favoriteStates[rule.preferenceKey] != true) }) {
                    Text(if (favoriteStates[rule.preferenceKey] == true) "★" else "☆")
                }
                if (checkboxMode) {
                    androidx.compose.material3.Checkbox(
                        checked = enabled,
                        onCheckedChange = { checked ->
                            if (onToggle(rule, checked)) enabledStates = enabledStates + (rule.id to checked)
                            else message = if (hebrew) "לא ניתן להפעיל את ההגדרה במצב הנוכחי." else "This setting cannot be enabled in the current state."
                        },
                    )
                } else {
                    Switch(
                        checked = enabled,
                        colors = manulSwitchColors(),
                        onCheckedChange = { checked ->
                            if (onToggle(rule, checked)) enabledStates = enabledStates + (rule.id to checked)
                            else message = if (hebrew) "לא ניתן להפעיל את ההגדרה במצב הנוכחי." else "This setting cannot be enabled in the current state."
                        },
                    )
                }
            }

        }
        item {
            Text(if (hebrew) "מילות מפתח חסומות (נשמרות ומעובדות במכשיר בלבד)" else "Blocked keywords (stored and processed only on this device)", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = keywords,
                onValueChange = { keywords = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                label = { Text(if (hebrew) "ביטוי אחד בכל שורה" else "One phrase per line") },
            )
            Button(onClick = {
                preferences.edit().putStringSet(
                    "guard_keywords",
                    keywords.lineSequence().map(String::trim).filter(String::isNotEmpty).toSet(),
                ).apply()
                message = if (hebrew) "נשמר במכשיר." else "Saved on this device."
            }) {
                Text(if (hebrew) "שמירת מילות מפתח" else "Save keywords")
            }

            if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
        }
    }

}

private data class AccessibilityServiceStatus(
    val settings: Boolean,
    val whatsapp: Boolean,
    val media: Boolean,
)

private fun readServiceStatus(context: android.content.Context) = AccessibilityServiceStatus(
    settings = isManulAccessibilityServiceEnabled(context, SettingsAndShadeAccessibilityService::class.java),
    whatsapp = isManulAccessibilityServiceEnabled(context, WhatsAppGuardAccessibilityService::class.java),
    media = isManulAccessibilityServiceEnabled(context, MediaAndKeywordAccessibilityService::class.java),
)
