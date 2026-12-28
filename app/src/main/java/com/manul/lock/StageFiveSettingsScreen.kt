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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    StageFiveGuardRule("reset_options", "Block reset options screens", "חסימת מסכי אפשרויות איפוס", "Same switch as Block factory reset: toggling either toggles both. Returns from Android reset-options screens.", "אותו מתג כמו חסימת איפוס להגדרות יצרן: לחיצה על אחד מהם משנה את שניהם. חזרה ממסכי אפשרויות האיפוס של Android."),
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
    var syncedKeywords by remember { mutableStateOf(keywords) }
    var deviceOwner by remember {
        mutableStateOf(
            (context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE)
                as android.app.admin.DevicePolicyManager).isDeviceOwnerApp(context.packageName),
        )
    }
    var settingsHidden by remember {
        mutableStateOf(
            deviceOwner && runCatching {
                (context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE)
                    as android.app.admin.DevicePolicyManager)
                    .isApplicationHidden(manulAdminComponent(context), "com.android.settings")
            }.getOrDefault(false),
        )
    }
    var message by remember { mutableStateOf("") }
    var watchdogMessage by remember { mutableStateOf("") }
    var watchdogEnabled by remember {
        mutableStateOf(preferences.getBoolean(AccessibilityWatchdogService.ENABLED, false))
    }
    var watchdogFavorite by remember { mutableStateOf(preferences.getBoolean("favorite_watchdog", false)) }
    val watchdogRunning by AccessibilityWatchdogService.running.collectAsStateWithLifecycle()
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
    // Configured is not active: a rule counts only when the layer that
    // enforces it is really present (Accessibility service, or Device
    // Owner for the owner rules, plus saved keywords for the keyword
    // guard). The header and badges below use this, never the raw
    // switch count.
    fun ruleActive(rule: StageFiveGuardRule): Boolean {
        if (enabledStates[rule.id] != true) return false
        return when (rule.id) {
            "status_bar" -> deviceOwner
            "settings_owner_hidden" -> deviceOwner && settingsHidden
            "on_screen_keyword" -> serviceStatus.media &&
                preferences.getStringSet("guard_keywords", emptySet()).orEmpty().isNotEmpty()
            else -> serviceStatus.settings
        }
    }
    val activeRuleCount = stageFiveGuardRules.count { ruleActive(it) }
    val configuredRuleCount = enabledStates.values.count { it }

    DisposableEffect(context, lifecycleOwner, enabledStates) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                serviceStatus = readServiceStatus(context)
                enabledStates = stageFiveGuardRules.associate { rule ->
                    rule.id to preferences.getBoolean(rule.preferenceKey, rule.defaultEnabled)
                }
                deviceOwner = (context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE)
                    as android.app.admin.DevicePolicyManager).isDeviceOwnerApp(context.packageName)
                settingsHidden = deviceOwner && runCatching {
                    (context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE)
                        as android.app.admin.DevicePolicyManager)
                        .isApplicationHidden(manulAdminComponent(context), "com.android.settings")
                }.getOrDefault(false)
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
            // External changes (remote mirror, another screen) sync the
            // whole screen, not only the watchdog switch. The keyword
            // editor is only overwritten when it has no unsaved edits.
            when {
                key == null -> {
                    enabledStates = stageFiveGuardRules.associate { rule ->
                        rule.id to preferences.getBoolean(rule.preferenceKey, rule.defaultEnabled)
                    }
                    watchdogEnabled = preferences.getBoolean(AccessibilityWatchdogService.ENABLED, false)
                    watchdogFavorite = preferences.getBoolean("favorite_watchdog", false)
                }
                key == AccessibilityWatchdogService.ENABLED ->
                    watchdogEnabled = preferences.getBoolean(AccessibilityWatchdogService.ENABLED, false)
                key == "favorite_watchdog" ->
                    watchdogFavorite = preferences.getBoolean("favorite_watchdog", false)
                key == "guard_keywords" -> {
                    val external = preferences.getStringSet("guard_keywords", emptySet())
                        .orEmpty().joinToString("\n")
                    if (keywords == syncedKeywords) keywords = external
                    syncedKeywords = external
                }
                key.startsWith("guard_") -> {
                    val rule = stageFiveGuardRules.firstOrNull { it.preferenceKey == key }
                    if (rule != null) {
                        enabledStates = enabledStates +
                            (rule.id to preferences.getBoolean(key, rule.defaultEnabled))
                    }
                }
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
                    if (hebrew) "הגנה על הגדרות המכשיר · פעיל $activeRuleCount/${stageFiveGuardRules.size}" +
                        if (configuredRuleCount > activeRuleCount) " · מוגדר אך לא פעיל ${configuredRuleCount - activeRuleCount}" else ""
                    else "Device Settings Protection · active $activeRuleCount/${stageFiveGuardRules.size}" +
                        if (configuredRuleCount > activeRuleCount) " · configured but inactive ${configuredRuleCount - activeRuleCount}" else "",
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
                    val next = !watchdogFavorite
                    if (preferences.edit().putBoolean("favorite_watchdog", next).commit()) {
                        watchdogFavorite = next
                    }
                }) { Text(if (watchdogFavorite) "★" else "☆") }
                val setWatchdog: (Boolean) -> Unit = { checked ->
                    val dpm = context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
                    when {
                        checked && !dpm.isDeviceOwnerApp(context.packageName) ->
                            watchdogMessage = if (hebrew) "נדרשת הרשאת בעל מכשיר." else "Device Owner is required."
                        checked && preferences.getStringSet(AccessibilityWatchdogService.TARGETS, emptySet()).orEmpty().isEmpty() ->
                            watchdogMessage = if (hebrew) "בחרו אפליקציות לניטור חירום במרכז האפליקציות." else "Select emergency-watchdog apps in App Center."
                        else -> {
                            val previous = watchdogEnabled
                            try {
                                if (checked) {
                                    check(
                                        preferences.edit()
                                            .putBoolean(AccessibilityWatchdogService.ENABLED, true)
                                            .commit(),
                                    ) { "Could not save the watchdog state." }
                                    context.startForegroundService(Intent(context, AccessibilityWatchdogService::class.java))
                                    watchdogEnabled = true
                                    watchdogMessage = ""
                                } else {
                                    // Release the watchdog's suspensions
                                    // first; only a verified release may
                                    // mark it off. A failed release keeps
                                    // the switch (and preference) ON, so
                                    // the UI never claims apps were freed
                                    // when they are still suspended.
                                    PolicyEnforcementManager.setSourcePackages(
                                        context,
                                        RestrictionSource.ACCESSIBILITY_WATCHDOG,
                                        emptySet(),
                                    )
                                    context.stopService(Intent(context, AccessibilityWatchdogService::class.java))
                                    check(
                                        preferences.edit()
                                            .putBoolean(AccessibilityWatchdogService.ENABLED, false)
                                            .commit(),
                                    ) { "Could not save the watchdog state." }
                                    watchdogEnabled = false
                                    watchdogMessage = if (hebrew) "השעיה תוסר רק לאחר שכל מקורות החסימה הוסרו." else "A suspension is released only after every owning restriction is removed."
                                }
                            } catch (error: SecurityException) {
                                preferences.edit()
                                    .putBoolean(AccessibilityWatchdogService.ENABLED, previous).commit()
                                watchdogEnabled = previous
                                watchdogMessage = error.localizedMessage ?: "Cannot change accessibility watchdog."
                            } catch (error: IllegalStateException) {
                                preferences.edit()
                                    .putBoolean(AccessibilityWatchdogService.ENABLED, previous).commit()
                                watchdogEnabled = previous
                                watchdogMessage = error.localizedMessage ?: "Cannot change accessibility watchdog."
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
            Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (hebrew) "שירותי נגישות ייעודיים" else "Dedicated Accessibility services", style = MaterialTheme.typography.titleMedium)
                    Text(if (hebrew) "יש שלושה שירותים נפרדים, וכל אחד מאושר בנפרד במסך האישור של Android — אישור אחד לא מפעיל את האחרים. יש להפעיל רק שירותים הדרושים לכללים שבחרתם. הסטטוס מתרענן בחזרה למסך זה." else "There are three separate services, each approved separately in Android's own approval screen — approving one does not enable the others. Enable only services needed by your selected rules. Status refreshes when you return here.")
                    Text(if (hebrew) "הגדרות ומגירה: ${if (serviceStatus.settings) "פעיל" else "כבוי"} · WhatsApp: ${if (serviceStatus.whatsapp) "פעיל" else "כבוי"} · מדיה ומילות מפתח: ${if (serviceStatus.media) "פעיל" else "כבוי"}" else "Settings/shade: ${if (serviceStatus.settings) "On" else "Off"} · WhatsApp: ${if (serviceStatus.whatsapp) "On" else "Off"} · Media/keyword: ${if (serviceStatus.media) "On" else "Off"}")
                    Text(if (hebrew) "להפעלה: הגדרות ← כל ההרשאות והגדרות החובה." else "Enable it in Settings → All required permissions & settings.")
                    TextButton(onClick = { serviceStatus = readServiceStatus(context) }) {
                        Text(if (hebrew) "רענון סטטוס" else "Refresh status")
                    }
                }

            }
        }
        items(stageFiveGuardRules, key = { it.id }) { rule ->
            val enabled = enabledStates[rule.id] == true
            if (rule.id == "settings_owner_hidden") {
                // Not a dead switch: hiding Android Settings is
                // intentionally unavailable (recovery access), so this
                // row offers no enable toggle at all. If Settings is
                // hidden or the old preference is on, it offers the one
                // real action — restore — which always clears the
                // preference, with or without Device Owner.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (hebrew) rule.titleHe else rule.title, style = MaterialTheme.typography.titleSmall)
                        Text(
                            when {
                                settingsHidden && hebrew -> "הגדרות המערכת מוסתרות כרגע."
                                settingsHidden -> "System Settings is currently hidden."
                                hebrew -> "הסתרת הגדרות Android אינה זמינה, כדי לשמור על גישת שחזור למכשיר."
                                else -> "Hiding Android Settings is unavailable, to preserve device recovery access."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (settingsHidden || enabled) {
                        TextButton(onClick = {
                            var restored = true
                            if (deviceOwner) {
                                restored = runCatching {
                                    val dpm = context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE)
                                        as android.app.admin.DevicePolicyManager
                                    val admin = manulAdminComponent(context)
                                    setManulApplicationHidden(
                                        context,
                                        "com.android.settings",
                                        hidden = false,
                                        label = "Settings",
                                        source = HiddenAppSources.MANUAL,
                                    )
                                    check(
                                        dpm.setStatusBarDisabled(
                                            admin,
                                            preferences.getBoolean("guard_status_bar", false),
                                        ),
                                    )
                                    !dpm.isApplicationHidden(admin, "com.android.settings")
                                }.getOrDefault(false)
                            }
                            val saved = preferences.edit()
                                .putBoolean(rule.preferenceKey, false).commit()
                            if (saved) {
                                enabledStates = enabledStates + (rule.id to false)
                            }
                            settingsHidden = deviceOwner && runCatching {
                                (context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE)
                                    as android.app.admin.DevicePolicyManager)
                                    .isApplicationHidden(manulAdminComponent(context), "com.android.settings")
                            }.getOrDefault(false)
                            message = when {
                                restored && saved && hebrew -> "הגישה להגדרות המערכת שוחזרה."
                                restored && saved -> "Access to System Settings was restored."
                                !deviceOwner && hebrew -> "ההעדפה כובתה, אבל בלי בעלות על המכשיר אי אפשר לוודא שההגדרות גלויות."
                                !deviceOwner -> "Preference cleared, but without Device Owner the Settings visibility cannot be verified."
                                hebrew -> "שחזור הגישה להגדרות נכשל."
                                else -> "Restoring access to Settings failed."
                            }
                        }) { Text(if (hebrew) "שחזור גישה" else "Restore access") }
                    }
                }
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (hebrew) rule.titleHe else rule.title, style = MaterialTheme.typography.titleSmall)
                    Text(if (hebrew) rule.descriptionHe else rule.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (enabled && !ruleActive(rule)) {
                        Text(
                            if (hebrew) "מוגדר אבל לא פעיל — חסר שירות הנגישות או בעלות על המכשיר."
                            else "Configured but not active — Accessibility service or Device Owner is missing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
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
                val saved = preferences.edit().putStringSet(
                    "guard_keywords",
                    keywords.lineSequence().map(String::trim).filter(String::isNotEmpty).toSet(),
                ).commit()
                if (saved) syncedKeywords = keywords
                message = when {
                    saved && hebrew -> "נשמר במכשיר."
                    saved -> "Saved on this device."
                    hebrew -> "שמירת מילות המפתח נכשלה."
                    else -> "Could not save the keywords."
                }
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
