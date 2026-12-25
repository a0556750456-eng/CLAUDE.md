package com.manul.lock

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatTime(millis: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

@Composable
private fun StatusShell(
    title: String,
    hebrew: Boolean,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
        }
        content()
    }
}

@Composable
private fun StatusRow(title: String, body: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Recommendation 2: what is active right now, why, until when, next step. */
@Composable
internal fun ActiveNowScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    onBack: () -> Unit,
    onWhyBlocked: () -> Unit,
    onSchedules: () -> Unit,
) {
    val now = System.currentTimeMillis()
    val maintenanceEnd = preferences.getLong("supabase_remote_maintenance_end", 0L)
    val singleKiosk = preferences.getBoolean(ManulHomeLauncher.SINGLE_KIOSK_ACTIVE, false)
    val multiKiosk = preferences.getBoolean(ManulHomeLauncher.MULTI_KIOSK_ACTIVE, false)
    val dnsMaster = preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)
    val appLock = AppLockStore.isEnabled(preferences)
    StatusShell(if (hebrew) "מה פעיל עכשיו ולמה" else "What's active now and why", hebrew, onBack) {
        if (maintenanceEnd > now) {
            StatusRow(
                if (hebrew) "מצב תחזוקה פעיל" else "Maintenance mode is on",
                if (hebrew) {
                    "ההגנות מורמות זמנית באישור מנהל. יסתיים ב־${formatTime(maintenanceEnd)} " +
                        "ואז ההגנות יחזרו לבד."
                } else {
                    "Restrictions are lifted temporarily with manager approval. " +
                        "Ends at ${formatTime(maintenanceEnd)}, then protections return automatically."
                },
            )
        }
        if (singleKiosk || multiKiosk) {
            val target = preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, "").orEmpty()
            StatusRow(
                if (hebrew) "קיוסק פעיל" else "Kiosk is on",
                when {
                    hebrew && singleKiosk -> "רק האפליקציה המותרת פתוחה${if (target.isNotBlank()) ": $target" else ""}. יציאה רק עם סיסמת מנהל."
                    hebrew -> "רק אפליקציות מאושרות פתוחות. יציאה רק עם סיסמת מנהל."
                    singleKiosk -> "Only the allowed app is open${if (target.isNotBlank()) ": $target" else ""}. Exit needs the manager password."
                    else -> "Only approved apps are open. Exit needs the manager password."
                },
            )
        }
        StatusRow(
            if (hebrew) "סינון תוכן ו־DNS" else "Content filtering / DNS",
            when {
                hebrew && dnsMaster -> "הסינון דולק. אתר חסום נחסם בגלל קטגוריה או כלל אישי."
                hebrew -> "הסינון כבוי כרגע."
                dnsMaster -> "Filtering is on. A blocked site is blocked by a category or a personal rule."
                else -> "Filtering is currently off."
            },
        )
        StatusRow(
            if (hebrew) "נעילת אפליקציות" else "App lock",
            when {
                hebrew && appLock -> "אפליקציות נבחרות נפתחות רק עם סיסמה, לפי משך הפתיחה שנבחר."
                hebrew -> "נעילת אפליקציות כבויה כרגע."
                appLock -> "Selected apps open only with a password, for the chosen unlock duration."
                else -> "App lock is currently off."
            },
        )
        Text(
            if (hebrew) "לוחות זמנים, מכסות ואזורי מיקום מופיעים ברשימה בתחתית ניהול הזמנים, עם סימון פועל כרגע או מחכה."
            else "Schedules, quotas and location zones are listed at the bottom of time management, marked active or waiting.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onWhyBlocked, modifier = Modifier.fillMaxWidth()) {
            Text(if (hebrew) "למה זה חסום?" else "Why is this blocked?")
        }
        OutlinedButton(onClick = onSchedules, modifier = Modifier.fillMaxWidth()) {
            Text(if (hebrew) "ניהול זמנים" else "Time management")
        }
    }
}

/**
 * Recommendation 3: local "why is this blocked?" check for a site or an
 * app. Everything is evaluated on this device; nothing is sent anywhere.
 */
@Composable
internal fun WhyBlockedScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    StatusShell(if (hebrew) "למה זה חסום?" else "Why is this blocked?", hebrew, onBack) {
        Text(
            if (hebrew) "רשום כתובת אתר או שם חבילה של אפליקציה. הבדיקה נעשית במכשיר בלבד, בלי לשלוח היסטוריית גלישה לשרת."
            else "Write a website address or an app package name. The check runs on this device only; no browsing history is sent to any server.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = input,
            onValueChange = { input = it.trim() },
            label = { Text(if (hebrew) "אתר או אפליקציה" else "Website or app") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            enabled = input.isNotBlank(),
            onClick = {
                result = explainBlock(context, preferences, input, hebrew)
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (hebrew) "בדיקה" else "Check") }
        result?.let { StatusRow(if (hebrew) "תוצאה" else "Result", it) }
    }
}

private fun explainBlock(
    context: Context,
    preferences: SharedPreferences,
    rawInput: String,
    hebrew: Boolean,
): String {
    val input = rawInput.trim().lowercase()
        .removePrefix("https://").removePrefix("http://")
        .substringBefore('/').substringBefore(':')
    val looksLikePackage = input.count { it == '.' } >= 2 &&
        runCatching { context.packageManager.getApplicationInfo(input, 0) }.isSuccess
    if (looksLikePackage) {
        val hidden = runCatching {
            context.packageManager.getApplicationInfo(input, 0).enabled.not()
        }.getOrDefault(false)
        val locked = AppLockStore.shouldGate(preferences, input)
        return when {
            hebrew && hidden -> "האפליקציה מושבתת או מוסתרת כרגע. אפשר להחזיר אותה מניהול אפליקציות עם סיסמת מנהל."
            hebrew && locked -> "האפליקציה נעולה בסיסמה. פתיחה עם סיסמת נעילת אפליקציות או סיסמת מנהל."
            hebrew -> "האפליקציה לא חסומה כרגע לפי ההגדרות במכשיר."
            hidden -> "The app is currently disabled or hidden. A manager can restore it from app management."
            locked -> "The app is password-locked. Open it with the app-lock or manager password."
            else -> "The app is not currently blocked by the settings on this device."
        }
    }
    val decision = DnsFilterPolicy.evaluate(preferences, emptyList(), input, null)
    return if (hebrew) {
        "${decision.action}: ${decision.reason}. " +
            if (decision.blocked) {
                "אפשר לבקש מהמנהל להוסיף לרשימה הלבנה או לשנות את הקטגוריה."
            } else {
                "לא נמצאה חסימה לאתר הזה."
            }
    } else {
        "${decision.action}: ${decision.reason}. " +
            if (decision.blocked) {
                "A manager can allowlist it or change the category."
            } else {
                "No block was found for this site."
            }
    }
}

/** Recommendation 12: kiosk status for the manager, with safe exit. */
@Composable
internal fun KioskStatusScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    onBack: () -> Unit,
    onSafeExit: () -> Unit,
) {
    val context = LocalContext.current
    val battery = remember {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level >= 0 && scale > 0) level * 100 / scale else -1
    }
    val network = remember {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = manager?.getNetworkCapabilities(manager.activeNetwork)
        when {
            caps == null -> if (hebrew) "אין רשת" else "No network"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                if (hebrew) "סלולרית" else "Cellular"
            else -> if (hebrew) "מחובר" else "Connected"
        }
    }
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "—" }
    }
    val singleTarget = preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, "").orEmpty()
    val lastCrashAt = remember {
        context.getSharedPreferences("manul_crash", Context.MODE_PRIVATE)
            .getLong("last_crash_at", 0L)
    }
    StatusShell(if (hebrew) "מצב קיוסק למנהל" else "Kiosk status for manager", hebrew, onBack) {
        StatusRow(
            if (hebrew) "סוללה ורשת" else "Battery and network",
            (if (battery >= 0) "$battery%" else "—") + " · " + network,
        )
        StatusRow(if (hebrew) "גרסת מנעול" else "Manul version", version)
        StatusRow(
            if (hebrew) "אפליקציה מותרת" else "Allowed app",
            singleTarget.ifBlank {
                if (hebrew) "קיוסק מרובה: רק אפליקציות מאושרות" else "Multi-app kiosk: approved apps only"
            },
        )
        StatusRow(
            if (hebrew) "שגיאה אחרונה" else "Last error",
            if (lastCrashAt > 0L) {
                (if (hebrew) "קריסה אחרונה ב־" else "Last crash at ") + formatTime(lastCrashAt)
            } else if (hebrew) {
                "לא נרשמה קריסה"
            } else {
                "No crash recorded"
            },
        )
        Button(onClick = onSafeExit, modifier = Modifier.fillMaxWidth()) {
            Text(if (hebrew) "יציאה בטוחה מהקיוסק" else "Safe kiosk exit")
        }
    }
}
