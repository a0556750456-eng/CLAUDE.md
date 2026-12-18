package com.manul.lock

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.manul.lock.security.PasswordManager
import com.manul.lock.security.nfc.NfcSessionScope

/**
 * App lock: selected apps open only after the separate app-lock password
 * or a verified NFC tap (NTAG 424 DNA SUN, server-verified, fail-closed
 * until the verifier server exists — same rule as every NFC gate).
 *
 * Fully reversible: turning the master switch off releases every app
 * immediately and clears unlock sessions; the selection and password are
 * kept so turning it back on restores exactly the same setup. Removing
 * the password also turns the lock off, so the user can never be locked
 * out of their own apps with no way in.
 *
 * Enforcement is [AppLockAccessibilityService] watching foreground-window
 * changes. An unlock opens that one app for [UNLOCK_MINUTES] minutes.
 */
internal object AppLockStore {
    const val KEY_ENABLED = "app_lock_enabled"
    const val KEY_PACKAGES = "app_lock_packages"
    const val UNLOCK_MINUTES = 5L
    private const val KEY_UNLOCK_PREFIX = "app_lock_unlocked_until_"

    fun isEnabled(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(KEY_ENABLED, false)

    fun lockedPackages(preferences: SharedPreferences): Set<String> =
        preferences.getStringSet(KEY_PACKAGES, emptySet()).orEmpty().toSet()

    fun setEnabled(preferences: SharedPreferences, enabled: Boolean) {
        val editor = preferences.edit().putBoolean(KEY_ENABLED, enabled)
        if (!enabled) {
            // Reversible off: drop every live unlock session.
            preferences.all.keys
                .filter { it.startsWith(KEY_UNLOCK_PREFIX) }
                .forEach { editor.remove(it) }
        }
        editor.apply()
    }

    fun setLocked(preferences: SharedPreferences, packageName: String, locked: Boolean) {
        val updated = lockedPackages(preferences).toMutableSet()
        if (locked) updated += packageName else updated -= packageName
        preferences.edit().putStringSet(KEY_PACKAGES, updated).apply()
        if (!locked) relock(preferences, packageName)
    }

    fun isUnlocked(preferences: SharedPreferences, packageName: String): Boolean =
        preferences.getLong(KEY_UNLOCK_PREFIX + packageName, 0L) > System.currentTimeMillis()

    fun unlock(preferences: SharedPreferences, packageName: String) {
        preferences.edit()
            .putLong(
                KEY_UNLOCK_PREFIX + packageName,
                System.currentTimeMillis() + UNLOCK_MINUTES * 60_000L,
            )
            .apply()
    }

    fun relock(preferences: SharedPreferences, packageName: String) {
        preferences.edit().remove(KEY_UNLOCK_PREFIX + packageName).apply()
    }

    fun relockAll(preferences: SharedPreferences) {
        val editor = preferences.edit()
        preferences.all.keys
            .filter { it.startsWith(KEY_UNLOCK_PREFIX) }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    fun shouldGate(preferences: SharedPreferences, packageName: String?): Boolean {
        if (packageName.isNullOrBlank() || packageName == "com.manul.lock") return false
        return isEnabled(preferences) &&
            packageName in lockedPackages(preferences) &&
            !isUnlocked(preferences, packageName)
    }
}

private data class LockableApp(val packageName: String, val label: String)

private fun lockableApps(context: Context): List<LockableApp> {
    val pm = context.packageManager
    val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = try {
        pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
    } catch (_: Exception) {
        @Suppress("DEPRECATION") pm.queryIntentActivities(probe, 0)
    }
    return resolved
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .filter { it.first != context.packageName }
        .distinctBy { it.first }
        .map { LockableApp(it.first, it.second) }
        .sortedBy { it.label.lowercase() }
}

@Composable
internal fun AppLockScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val passwordManager = remember(preferences) {
        PasswordManager(EncryptedPasswordStore(preferences))
    }
    var enabled by remember { mutableStateOf(AppLockStore.isEnabled(preferences)) }
    var locked by remember { mutableStateOf(AppLockStore.lockedPackages(preferences)) }
    var hasPassword by remember { mutableStateOf(passwordManager.hasAppLockPassword) }
    var showPasswordSetup by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var serviceOn by remember {
        mutableStateOf(
            isManulAccessibilityServiceEnabled(context, AppLockAccessibilityService::class.java),
        )
    }
    val apps = remember { lockableApps(context) }
    val visibleApps = apps.filter {
        search.isBlank() || it.label.contains(search, ignoreCase = true) ||
            it.packageName.contains(search, ignoreCase = true)
    }

    fun setEnabled(value: Boolean) {
        if (value && !hasPassword) {
            // Never enable with no way in: NFC alone fails closed until
            // the verifier server exists, so a password is required.
            message = if (hebrew) {
                "קודם מגדירים סיסמת נעילת אפליקציות, אחר כך מדליקים."
            } else {
                "Set an app-lock password first, then turn the lock on."
            }
            showPasswordSetup = true
            return
        }
        enabled = value
        AppLockStore.setEnabled(preferences, value)
        message = null
    }

    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(
                if (hebrew) "  נעילת אפליקציות" else "  App lock",
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        Text(
            if (hebrew) {
                "אפליקציות נבחרות ייפתחו רק עם סיסמה נפרדת או הצמדת תג NFC. " +
                    "פתיחה תקפה ל־${AppLockStore.UNLOCK_MINUTES} דקות לאותה אפליקציה."
            } else {
                "Selected apps open only with a separate password or an NFC tap. " +
                    "An unlock lasts ${AppLockStore.UNLOCK_MINUTES} minutes for that app."
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        Card(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (hebrew) "נעילת אפליקציות פעילה" else "App lock on",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (hebrew) {
                            "כבוי = הכול משוחרר מיד, הבחירה נשמרת."
                        } else {
                            "Off = everything is released at once; the selection is kept."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = enabled, onCheckedChange = ::setEnabled)
            }
        }
        if (!serviceOn) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (hebrew) {
                            "שירות הנגישות של נעילת האפליקציות כבוי, אז הנעילה לא תיאכף."
                        } else {
                            "The app-lock accessibility service is off, so the lock will not be enforced."
                        },
                    )
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                        serviceOn = isManulAccessibilityServiceEnabled(
                            context, AppLockAccessibilityService::class.java,
                        )
                    }) {
                        Text(if (hebrew) "פתיחת הגדרות נגישות" else "Open accessibility settings")
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { showPasswordSetup = true }, modifier = Modifier.weight(1f)) {
                Text(
                    when {
                        hebrew && hasPassword -> "שינוי סיסמה נפרדת"
                        hebrew -> "הגדרת סיסמה נפרדת"
                        hasPassword -> "Change separate password"
                        else -> "Set separate password"
                    },
                )
            }
            if (hasPassword) {
                OutlinedButton(onClick = {
                    passwordManager.clearAppLockPassword()
                    hasPassword = false
                    if (enabled) setEnabled(false)
                    message = if (hebrew) {
                        "הסיסמה נמחקה והנעילה כובתה."
                    } else {
                        "Password removed and the lock turned off."
                    }
                }) {
                    Text(if (hebrew) "מחיקת סיסמה" else "Remove password")
                }
            }
        }
        OutlinedButton(
            onClick = {
                AppLockStore.relockAll(preferences)
                message = if (hebrew) "כל האפליקציות ננעלו מחדש." else "All apps relocked."
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (hebrew) "נעל הכול עכשיו" else "Relock everything now")
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(
            if (hebrew) {
                "בחירת אפליקציות לנעילה (${locked.size} נבחרו)"
            } else {
                "Choose apps to lock (${locked.size} selected)"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            label = { Text(if (hebrew) "חיפוש אפליקציה" else "Search apps") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(visibleApps, key = { it.packageName }) { app ->
                val isLocked = app.packageName in locked
                Row(
                    Modifier.fillMaxWidth()
                        .clickable {
                            AppLockStore.setLocked(preferences, app.packageName, !isLocked)
                            locked = AppLockStore.lockedPackages(preferences)
                        }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = isLocked,
                        onCheckedChange = { checked ->
                            AppLockStore.setLocked(preferences, app.packageName, checked)
                            locked = AppLockStore.lockedPackages(preferences)
                        },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(app.label, style = MaterialTheme.typography.bodyLarge)
                        Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                    }
                    if (isLocked) {
                        Icon(Icons.Default.Lock, contentDescription = null)
                    }
                }
            }
        }
    }

    if (showPasswordSetup) {
        PasswordModal(
            title = if (hebrew) "סיסמת נעילת אפליקציות" else "App-lock password",
            hebrew = hebrew,
            setup = true,
            onDismiss = { showPasswordSetup = false },
            onSubmit = { secret, confirmation ->
                try {
                    passwordManager.setAppLockPassword(secret, confirmation)
                    hasPassword = true
                    showPasswordSetup = false
                    message = if (hebrew) "הסיסמה נשמרה." else "Password saved."
                    null
                } catch (error: IllegalArgumentException) {
                    if (hebrew) {
                        "הסיסמאות לא תואמות או ריקות."
                    } else {
                        error.message ?: "Passwords do not match."
                    }
                }
            },
        )
    }
}

/**
 * Watches the foreground app and raises [AppLockGateActivity] when a
 * locked app comes forward without a live unlock session. Event-driven
 * only: no polling, no wakelock.
 */
class AppLockAccessibilityService : AccessibilityService() {
    private var lastGatePackage: String? = null
    private var lastGateAtMs: Long = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val packageName = event.packageName?.toString() ?: return
        val preferences = (applicationContext as? ManulApplication)?.securePreferences ?: return
        if (!AppLockStore.shouldGate(preferences, packageName)) return
        val now = System.currentTimeMillis()
        // Debounce: one gate per app per few seconds, never a stack.
        if (packageName == lastGatePackage && now - lastGateAtMs < 3_000L) return
        lastGatePackage = packageName
        lastGateAtMs = now
        runCatching {
            startActivity(
                Intent(this, AppLockGateActivity::class.java)
                    .putExtra(AppLockGateActivity.EXTRA_PACKAGE, packageName)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    ),
            )
        }
    }

    override fun onInterrupt() = Unit
}

/** Password / NFC gate shown over a locked app. Cancel goes home. */
class AppLockGateActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PACKAGE = "com.manul.lock.extra.APP_LOCK_PACKAGE"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val targetPackage = intent?.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val app = applicationContext as? ManulApplication
        val preferences = app?.securePreferences
        if (targetPackage.isBlank() || preferences == null ||
            !AppLockStore.shouldGate(preferences, targetPackage)
        ) {
            finish()
            return
        }
        val hebrew = preferences.getBoolean("hebrew", true)
        val darkMode = preferences.getBoolean("dark_mode", true)
        val appLabel = runCatching {
            val info = packageManager.getApplicationInfo(targetPackage, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(targetPackage)
        setContent {
            manulHomeTheme(darkMode = darkMode, hebrew = hebrew) {
                AppLockGateContent(
                    preferences = preferences,
                    hebrew = hebrew,
                    appLabel = appLabel,
                    onUnlocked = {
                        AppLockStore.unlock(preferences, targetPackage)
                        packageManager.getLaunchIntentForPackage(targetPackage)
                            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            ?.let { runCatching { startActivity(it) } }
                        finish()
                    },
                    onCancel = {
                        runCatching {
                            startActivity(
                                Intent(Intent.ACTION_MAIN)
                                    .addCategory(Intent.CATEGORY_HOME)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                        finish()
                    },
                )
            }
        }
    }
}

@Composable
private fun AppLockGateContent(
    preferences: SharedPreferences,
    hebrew: Boolean,
    appLabel: String,
    onUnlocked: () -> Unit,
    onCancel: () -> Unit,
) {
    val passwordManager = remember(preferences) {
        PasswordManager(EncryptedPasswordStore(preferences))
    }
    var secret by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    fun submit() {
        when {
            secret.isEmpty() ->
                error = if (hebrew) "יש להזין סיסמה או קוד." else "Enter a password or PIN."
            passwordManager.verifyAppLockPassword(secret) -> onUnlocked()
            else -> {
                val waitSeconds = (passwordManager.appLockLockRemainingMillis() + 999L) / 1000L
                error = when {
                    waitSeconds > 0 && hebrew -> "יותר מדי ניסיונות. נסו שוב בעוד $waitSeconds שניות."
                    waitSeconds > 0 -> "Too many attempts. Try again in $waitSeconds seconds."
                    hebrew -> "סיסמה שגויה."
                    else -> "Wrong password."
                }
                secret = ""
            }
        }
    }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Default.Lock, contentDescription = null)
        Text(
            if (hebrew) "$appLabel נעולה" else "$appLabel is locked",
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            if (hebrew) {
                "הזינו את סיסמת נעילת האפליקציות או הצמידו תג NFC."
            } else {
                "Enter the app-lock password or tap an NFC tag."
            },
        )
        OutlinedTextField(
            value = secret,
            onValueChange = { secret = it; error = null },
            label = { Text(if (hebrew) "סיסמה או קוד" else "Password or PIN") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = ::submit, modifier = Modifier.fillMaxWidth()) {
            Text(if (hebrew) "פתיחה" else "Unlock")
        }
        NfcGateButton(
            preferences = preferences,
            hebrew = hebrew,
            nfcScope = NfcSessionScope.APP_LOCK,
            onStatus = { error = it },
            onVerified = { onUnlocked() },
        )
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
            Text(if (hebrew) "ביטול וחזרה למסך הבית" else "Cancel and go home")
        }
    }
}
