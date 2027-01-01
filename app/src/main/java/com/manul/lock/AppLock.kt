package com.manul.lock

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import com.manul.lock.security.PasswordCredential
import com.manul.lock.security.PasswordManager
import com.manul.lock.security.nfc.NfcSessionScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import java.util.concurrent.ConcurrentHashMap

/**
 * App lock: selected apps open only after the separate app-lock password,
 * the master (admin) password — which always opens the gate, including
 * when the separate password was forgotten — or a verified NFC tap
 * (NTAG 424 DNA SUN, server-verified, fail-closed until the verifier
 * server exists — same rule as every NFC gate). Changing or deleting
 * the separate password likewise requires the master password (or the
 * current separate password), so a forgotten one can be removed by the
 * admin instead of locking the user out.
 *
 * Fully reversible: turning the master switch off releases every app
 * immediately and clears unlock sessions; the selection and password are
 * kept so turning it back on restores exactly the same setup. Removing
 * the password also turns the lock off, so the user can never be locked
 * out of their own apps with no way in.
 *
 * Enforcement is [AppLockAccessibilityService] watching foreground-window
 * changes. How long an unlock lasts is the user's choice
 * ([UnlockMode]): until the app is closed, until leaving it, or a
 * custom timer.
 */
internal enum class AppLockUnlockMode(val key: String) {
    UNTIL_CLOSE("until_close"),
    UNTIL_EXIT("until_exit"),
    TIMER("timer"),
    ;

    companion object {
        fun fromKey(key: String?): AppLockUnlockMode =
            entries.firstOrNull { it.key == key } ?: UNTIL_EXIT
    }
}

// Safety cap: until-close/until-exit sessions also end after 24 hours,
// so a missed close/exit event can never leave an app open forever.
internal const val APP_LOCK_MAX_SESSION_MS = 24L * 60 * 60 * 1000

internal fun appLockDeadlineElapsedMs(
    mode: AppLockUnlockMode,
    nowElapsedMs: Long,
    timerMinutes: Int,
): Long = when (mode) {
    AppLockUnlockMode.UNTIL_CLOSE,
    AppLockUnlockMode.UNTIL_EXIT,
    -> nowElapsedMs + APP_LOCK_MAX_SESSION_MS
    AppLockUnlockMode.TIMER -> nowElapsedMs + timerMinutes * 60_000L
}

internal object AppLockStore {
    // One monitor for every read-modify-write of the store: UI, remote
    // mirror, restore and the accessibility service share this state,
    // and two writers in the same moment must not overwrite each other.
    private val storeLock = Any()
    const val KEY_ENABLED = "app_lock_enabled"
    const val KEY_PACKAGES = "app_lock_packages"
    const val KEY_UNLOCK_MODE = "app_lock_unlock_mode"
    const val KEY_UNLOCK_TIMER_MINUTES = "app_lock_unlock_timer_minutes"
    const val UNLOCK_MINUTES = 5L
    const val MAX_TIMER_MINUTES = 24 * 60
    private const val KEY_UNLOCK_PREFIX = "app_lock_unlocked_until_"

    // UsageEvents.Event.ACTIVITY_DESTROYED is a hidden platform
    // constant (value 24, right after the public ACTIVITY_STOPPED=23),
    // so it cannot be referenced by name against the public SDK.
    // The numeric event type is what queryEvents reports; if a device
    // never surfaces it, until-close sessions persist until relock,
    // reboot or the 24-hour safety cap, as documented on onAppReturned.
    private const val EVENT_ACTIVITY_DESTROYED = 24

    fun unlockMode(preferences: SharedPreferences): AppLockUnlockMode =
        AppLockUnlockMode.fromKey(preferences.getString(KEY_UNLOCK_MODE, null))

    fun unlockTimerMinutes(preferences: SharedPreferences): Int =
        preferences.getInt(KEY_UNLOCK_TIMER_MINUTES, UNLOCK_MINUTES.toInt())
            .coerceIn(1, MAX_TIMER_MINUTES)

    /** Changing the duration relocks everything, so no live session
     *  silently keeps the previous rule. Fully reversible: the choice
     *  itself is kept when the lock is turned off and back on. */
    fun setUnlockMode(
        preferences: SharedPreferences,
        mode: AppLockUnlockMode,
        timerMinutes: Int = unlockTimerMinutes(preferences),
    ) = synchronized(storeLock) {
        check(
            preferences.edit()
                .putString(KEY_UNLOCK_MODE, mode.key)
                .putInt(
                    KEY_UNLOCK_TIMER_MINUTES,
                    timerMinutes.coerceIn(1, MAX_TIMER_MINUTES),
                )
                .commit(),
        ) { "Could not save the app-lock unlock duration." }
        unlockSessions.clear()
    }

    fun isEnabled(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(KEY_ENABLED, false)

    fun lockedPackages(preferences: SharedPreferences): Set<String> =
        runCatching { preferences.getStringSet(KEY_PACKAGES, emptySet()) }
            .getOrNull().orEmpty().filter { it.isNotBlank() }.toSet()

    // Unlock sessions live in memory on the monotonic clock only. A
    // persisted wall-clock deadline could be stretched by moving the
    // device clock backwards, and would survive reboot/process death;
    // an in-memory monotonic deadline can do neither (process death
    // simply relocks, which fails closed).
    private data class UnlockSession(
        val deadlineElapsedMs: Long,
        val unlockedAtWallMs: Long,
        @Volatile var lastExitWallMs: Long = 0L,
    )

    private val unlockSessions = ConcurrentHashMap<String, UnlockSession>()

    fun setEnabled(preferences: SharedPreferences, enabled: Boolean) =
        synchronized(storeLock) {
        if (enabled) {
            // Never gate apps with no way in, whoever flips the switch
            // (local UI, remote mirror, restore): a separate app-lock
            // password or the master password must exist first.
            val passwordManager = PasswordManager(EncryptedPasswordStore(preferences))
            check(passwordManager.hasAppLockPassword || passwordManager.hasMasterPassword) {
                "Set an app-lock or master password before enabling app lock."
            }
        }
        val editor = preferences.edit().putBoolean(KEY_ENABLED, enabled)
        if (!enabled) {
            // Reversible off: drop every live unlock session, including
            // any legacy persisted wall-clock deadlines.
            preferences.all.keys
                .filter { it.startsWith(KEY_UNLOCK_PREFIX) }
                .forEach { editor.remove(it) }
        }
        check(editor.commit()) { "Could not save the app-lock switch." }
        if (!enabled) unlockSessions.clear()
        }

    fun setLocked(preferences: SharedPreferences, packageName: String, locked: Boolean) =
        synchronized(storeLock) {
        val updated = lockedPackages(preferences).toMutableSet()
        if (locked) updated += packageName else updated -= packageName
        check(preferences.edit().putStringSet(KEY_PACKAGES, updated).commit()) {
            "Could not save the app-lock selection."
        }
        if (!locked) unlockSessions.remove(packageName)
        }

    fun isUnlocked(preferences: SharedPreferences, packageName: String): Boolean {
        val session = unlockSessions[packageName] ?: return false
        if (session.deadlineElapsedMs <= SystemClock.elapsedRealtime()) {
            unlockSessions.remove(packageName, session)
            return false
        }
        return true
    }

    fun unlock(preferences: SharedPreferences, packageName: String) =
        synchronized(storeLock) {
        val mode = unlockMode(preferences)
        val now = SystemClock.elapsedRealtime()
        val deadline = appLockDeadlineElapsedMs(mode, now, unlockTimerMinutes(preferences))
        unlockSessions[packageName] = UnlockSession(
            deadlineElapsedMs = deadline,
            unlockedAtWallMs = System.currentTimeMillis(),
        )
        // Expiry check at the deadline for every mode: timer sessions
        // end on time, until-close/until-exit at the 24-hour cap.
        AppLockAccessibilityService.scheduleTimerExpiry(
            packageName,
            (deadline - now).coerceAtLeast(1_000L),
        )
        }

    fun relock(preferences: SharedPreferences, packageName: String) {
        synchronized(storeLock) { unlockSessions.remove(packageName) }
    }

    /** The unlocked app stopped being foreground. Returns true when the
     *  session was ended by this exit. */
    fun onAppLeft(
        context: Context,
        preferences: SharedPreferences,
        packageName: String,
    ): Boolean {
        val session = unlockSessions[packageName] ?: return false
        when (unlockMode(preferences)) {
            AppLockUnlockMode.UNTIL_EXIT -> {
                unlockSessions.remove(packageName, session)
                return true
            }
            AppLockUnlockMode.UNTIL_CLOSE -> {
                session.lastExitWallMs = System.currentTimeMillis()
                // Closed with Back (last activity finished) destroys
                // the activity at about the exit moment; Home does not.
                if (wasDestroyedSince(
                        context,
                        packageName,
                        maxOf(session.unlockedAtWallMs, session.lastExitWallMs - 2_000L),
                    )
                ) {
                    unlockSessions.remove(packageName, session)
                    return true
                }
            }
            AppLockUnlockMode.TIMER -> Unit
        }
        return false
    }

    /** The app came to the foreground again. In until-close mode, an
     *  activity destroyed after the exit (swiped from Recents, closed)
     *  ends the session before the gate decision. Needs usage access;
     *  without it the session persists until relock, reboot or the
     *  24-hour safety cap. */
    fun onAppReturned(
        context: Context,
        preferences: SharedPreferences,
        packageName: String,
    ) {
        if (unlockMode(preferences) != AppLockUnlockMode.UNTIL_CLOSE) return
        val session = unlockSessions[packageName] ?: return
        val since = if (session.lastExitWallMs > 0L) {
            maxOf(session.unlockedAtWallMs, session.lastExitWallMs - 2_000L)
        } else {
            session.unlockedAtWallMs
        }
        if (wasDestroyedSince(context, packageName, since)) {
            unlockSessions.remove(packageName, session)
        }
    }

    private fun wasDestroyedSince(
        context: Context,
        packageName: String,
        sinceWallMs: Long,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        val mode = runCatching {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        }.getOrNull()
        if (mode != AppOpsManager.MODE_ALLOWED) return false
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE)
            as? UsageStatsManager ?: return false
        val now = System.currentTimeMillis()
        if (sinceWallMs >= now) return false
        val events = runCatching {
            manager.queryEvents(sinceWallMs, now)
        }.getOrNull() ?: return false
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.packageName == packageName &&
                event.eventType == EVENT_ACTIVITY_DESTROYED
            ) {
                return true
            }
        }
        return false
    }

    fun relockAll(preferences: SharedPreferences) = synchronized(storeLock) {
        unlockSessions.clear()
        // Clear legacy persisted deadlines too, so an upgraded install
        // cannot resurrect a wall-clock session.
        val legacy = preferences.all.keys.filter { it.startsWith(KEY_UNLOCK_PREFIX) }
        if (legacy.isNotEmpty()) {
            val editor = preferences.edit()
            legacy.forEach { editor.remove(it) }
            editor.commit()
        }
        }

    fun shouldGate(preferences: SharedPreferences, packageName: String?): Boolean {
        if (packageName.isNullOrBlank() || packageName == "com.manul.lock") return false
        // Regular app-lock does not gate inside Manul launchers; launcher
        // lists govern there. Full blocks still suspend the app itself.
        if (runCatching { ManulHomeLauncher.isActive(preferences) }.getOrDefault(false)) return false
        return isEnabled(preferences) &&
            packageName in lockedPackages(preferences) &&
            !isUnlocked(preferences, packageName)
    }
}

private data class LockableApp(val packageName: String, val label: String, val hidden: Boolean = false)

private fun lockableApps(context: Context): List<LockableApp> {
    val pm = context.packageManager
    val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    // ResolveInfoFlags was added in API 33. Calling it from a try/catch
    // is not sufficient on API 26–32: NoSuchMethodError is a LinkageError,
    // not an Exception. Keep the legacy overload on older Android versions.
    val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        try {
            pm.queryIntentActivities(
                probe,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
            )
        } catch (_: Exception) {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
        }
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
    }
    val hiddenRecords = manulHiddenAppRecords(context)
    val hiddenPackages = hiddenRecords.mapTo(mutableSetOf()) { it.packageName }
    val resolvedApps = resolved
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
    // Synthetic ledger rows: a hidden app stays selectable even when
    // PackageManager returns no ApplicationInfo for it at all.
    val hiddenApps = hiddenRecords.map { it.packageName to it.label }
    return (resolvedApps + hiddenApps)
        .filter { it.first != context.packageName }
        .distinctBy { it.first }
        .map { LockableApp(it.first, it.second, hidden = it.first in hiddenPackages) }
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
    var unlockMode by remember { mutableStateOf(AppLockStore.unlockMode(preferences)) }
    var timerMinutes by remember {
        mutableStateOf(AppLockStore.unlockTimerMinutes(preferences))
    }
    var timerHoursText by remember {
        mutableStateOf((timerMinutes / 60).toString())
    }
    var timerMinutesText by remember {
        mutableStateOf((timerMinutes % 60).toString())
    }
    var locked by remember { mutableStateOf(AppLockStore.lockedPackages(preferences)) }
    var hasPassword by remember { mutableStateOf(passwordManager.hasAppLockPassword) }
    var showPasswordSetup by remember { mutableStateOf(false) }
    // "change" / "delete": both first require master (or current) password.
    var pendingPasswordAction by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var serviceOn by remember {
        mutableStateOf(
            isManulAccessibilityServiceEnabled(context, AppLockAccessibilityService::class.java),
        )
    }
    // Accessibility-service state is live: returning from Android
    // settings must refresh the warning without reopening the screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                serviceOn = isManulAccessibilityServiceEnabled(
                    context, AppLockAccessibilityService::class.java,
                )
                enabled = AppLockStore.isEnabled(preferences)
                unlockMode = AppLockStore.unlockMode(preferences)
                timerMinutes = AppLockStore.unlockTimerMinutes(preferences)
                locked = AppLockStore.lockedPackages(preferences)
                hasPassword = passwordManager.hasAppLockPassword
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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
        try {
            AppLockStore.setEnabled(preferences, value)
            enabled = AppLockStore.isEnabled(preferences)
            message = null
        } catch (error: Exception) {
            enabled = AppLockStore.isEnabled(preferences)
            message = if (hebrew) {
                "שינוי מצב הנעילה נכשל."
            } else {
                "Could not change the app-lock switch."
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(
                if (hebrew) "  נעילת אפליקציות" else "  App lock",
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        Text(
            if (hebrew) {
                "אפליקציות נבחרות ייפתחו עם סיסמה נפרדת, סיסמת מנהל (תמיד פותחת) " +
                    "או הצמדת תג NFC, למשך הזמן שנבחר למטה."
            } else {
                "Selected apps open with a separate password, the master password " +
                    "(always opens), or an NFC tap, for the duration chosen below."
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        Card(Modifier.fillMaxWidth(), colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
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
            Card(Modifier.fillMaxWidth(), colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (hebrew) {
                            "שירות הנגישות של נעילת האפליקציות כבוי, אז הנעילה לא תיאכף."
                        } else {
                            "The app-lock accessibility service is off, so the lock will not be enforced."
                        },
                    )
                    Text(if (hebrew) "להפעלה: הגדרות ← כל ההרשאות והגדרות החובה." else "Enable it in Settings → All required permissions & settings.")
                }
            }
        }
        if (!Settings.canDrawOverlays(context)) {
            // Android 10+ background-activity-launch rules: an
            // accessibility service alone may not raise the gate over
            // another app; SYSTEM_ALERT_WINDOW is the documented
            // exemption (also on Android 15).
            Card(Modifier.fillMaxWidth(), colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (hebrew) {
                            "חסרה הרשאת הצגה מעל אפליקציות אחרות, אז מסך הסיסמה עלול לא לקפוץ באנדרואיד 10 ומעלה."
                        } else {
                            "Display-over-other-apps is missing, so the password gate may not appear on Android 10+."
                        },
                    )
                    Button(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    android.net.Uri.parse("package:" + context.packageName),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }) {
                        Text(if (hebrew) "אישור הצגה מעל אפליקציות" else "Allow display over apps")
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    // Changing an existing password requires the master
                    // password (or the current one) first — otherwise the
                    // delete protection below could be bypassed by change.
                    if (hasPassword) pendingPasswordAction = "change"
                    else showPasswordSetup = true
                },
                modifier = Modifier.weight(1f),
            ) {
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
                OutlinedButton(onClick = { pendingPasswordAction = "delete" }) {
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
        Card(Modifier.fillMaxWidth(), colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (hebrew) "כמה זמן הפתיחה תקפה" else "How long an unlock lasts",
                    style = MaterialTheme.typography.titleMedium,
                )
                fun chooseMode(mode: AppLockUnlockMode) {
                    runCatching {
                        AppLockStore.setUnlockMode(preferences, mode, timerMinutes)
                    }.onSuccess {
                        unlockMode = AppLockStore.unlockMode(preferences)
                        message = if (hebrew) {
                            "המשך נשמר; כל האפליקציות ננעלו מחדש."
                        } else {
                            "Duration saved; all apps relocked."
                        }
                    }.onFailure {
                        unlockMode = AppLockStore.unlockMode(preferences)
                        message = if (hebrew) {
                            "שמירת המשך נכשלה."
                        } else {
                            "Could not save the duration."
                        }
                    }
                }
                listOf(
                    AppLockUnlockMode.UNTIL_CLOSE to
                        (if (hebrew) {
                            "תמיד אחרי סיסמה, עד שסוגרים את האפליקציה"
                        } else {
                            "Always after password, until the app is closed"
                        }),
                    AppLockUnlockMode.UNTIL_EXIT to
                        (if (hebrew) {
                            "עד שיוצאים מהאפליקציה"
                        } else {
                            "Until leaving the app"
                        }),
                    AppLockUnlockMode.TIMER to
                        (if (hebrew) "טיימר — זמן שאני קובע" else "Timer — a time I set"),
                ).forEach { (mode, label) ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { chooseMode(mode) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = unlockMode == mode,
                            onClick = { chooseMode(mode) },
                        )
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                if (unlockMode == AppLockUnlockMode.UNTIL_CLOSE) {
                    Text(
                        if (hebrew) {
                            "זיהוי סגירה דורש גישה לנתוני שימוש; בלעדיה הפתיחה נשארת עד נעילת הכול או אתחול."
                        } else {
                            "Detecting a close needs usage access; without it the unlock stays until relock, reboot or 24 hours."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (unlockMode == AppLockUnlockMode.TIMER) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = timerHoursText,
                            onValueChange = { timerHoursText = it.filter(Char::isDigit).take(2) },
                            label = { Text(if (hebrew) "שעות" else "Hours") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = timerMinutesText,
                            onValueChange = { timerMinutesText = it.filter(Char::isDigit).take(2) },
                            label = { Text(if (hebrew) "דקות" else "Minutes") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            val total = (timerHoursText.toIntOrNull() ?: 0) * 60 +
                                (timerMinutesText.toIntOrNull() ?: 0)
                            if (total < 1) {
                                message = if (hebrew) {
                                    "יש לרשום זמן של דקה אחת לפחות."
                                } else {
                                    "Enter at least one minute."
                                }
                            } else {
                                timerMinutes = total.coerceAtMost(
                                    AppLockStore.MAX_TIMER_MINUTES,
                                )
                                timerHoursText = (timerMinutes / 60).toString()
                                timerMinutesText = (timerMinutes % 60).toString()
                                chooseMode(AppLockUnlockMode.TIMER)
                            }
                        }) {
                            Text(if (hebrew) "שמירה" else "Save")
                        }
                    }
                    Text(
                        if (hebrew) {
                            "הפתיחה תקפה ל־$timerMinutes דקות מאז הסיסמה, גם אם יוצאים וחוזרים."
                        } else {
                            "The unlock lasts $timerMinutes minutes from the password, even if you leave and return."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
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
        // Inline in the page scroll: a nested LazyColumn hid the top
        // controls/apps and could not be scrolled back up on device.
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            visibleApps.forEach { app ->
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
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(app.label, style = MaterialTheme.typography.bodyLarge)
                            if (app.hidden) HiddenAppBadge(hebrew)
                        }
                        Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                    }
                    if (isLocked) {
                        Icon(Icons.Default.Lock, contentDescription = null)
                    }
                }
            }
        }
    }

    pendingPasswordAction?.let { action ->
        PasswordModal(
            title = when {
                hebrew && action == "delete" ->
                    "מחיקת סיסמה — הזינו סיסמת מנהל או סיסמה נוכחית"
                hebrew -> "שינוי סיסמה — הזינו סיסמת מנהל או סיסמה נוכחית"
                action == "delete" ->
                    "Remove password — enter master or current password"
                else -> "Change password — enter master or current password"
            },
            hebrew = hebrew,
            onDismiss = { pendingPasswordAction = null },
            onSubmit = { secret, _ ->
                // Master always authorizes, so a forgotten separate
                // password can be deleted/changed by the admin.
                if (passwordManager.verifyAppLockOrMaster(secret)) {
                    if (action == "delete") {
                        // Atomic disable+delete in one commit: never a
                        // window where the lock is on but its separate
                        // password is already gone. The dialog stays
                        // open on failure so the user can retry.
                        val deleted = runCatching {
                            deleteAppLockPasswordAndDisable(preferences)
                        }.isSuccess
                        if (!deleted) {
                            if (hebrew) {
                                "מחיקת הסיסמה נכשלה; הנעילה לא שונתה."
                            } else {
                                "Could not remove the password; the lock was not changed."
                            }
                        } else {
                        hasPassword = false
                        enabled = false
                        pendingPasswordAction = null
                        message = if (hebrew) {
                            "הסיסמה נמחקה והנעילה כובתה."
                        } else {
                            "Password removed and the lock turned off."
                        }
                        null
                        }
                    } else {
                        pendingPasswordAction = null
                        showPasswordSetup = true
                        null
                    }
                } else if (hebrew) {
                    "סיסמה שגויה."
                } else {
                    "Wrong password."
                }
            },
        )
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
                } catch (error: Exception) {
                    if (hebrew) "שמירת הסיסמה נכשלה." else "Could not save the password."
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
    // Cached policy snapshot: window-state events are frequent, and the
    // encrypted preferences decrypt/copy the locked set on every read.
    // A preference-change listener refreshes this only when it changes.
    @Volatile private var cachedEnabled = false
    @Volatile private var cachedLockedPackages: Set<String> = emptySet()
    @Volatile private var cachedInputMethodPackages: Set<String> = emptySet()
    // One listener instance for the service's whole life, plus the
    // exact preferences it was registered on. Creating a fresh
    // listener on every onServiceConnected (rebinds reuse the service
    // instance) leaked the previous one: only the last was ever
    // unregistered, so dead listeners kept refreshing cached policy.
    private val preferencesListener =
        SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == null || key == AppLockStore.KEY_ENABLED ||
                key == AppLockStore.KEY_PACKAGES
            ) {
                refreshCachedPolicy(prefs)
            }
        }
    private var registeredPreferences: SharedPreferences? = null

    private fun unregisterPreferencesListener() {
        registeredPreferences?.unregisterOnSharedPreferenceChangeListener(preferencesListener)
        registeredPreferences = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        unregisterPreferencesListener()
        val preferences = (applicationContext as? ManulApplication)?.securePreferences
        if (preferences != null) {
            refreshCachedPolicy(preferences)
            preferences.registerOnSharedPreferenceChangeListener(preferencesListener)
            registeredPreferences = preferences
        }
        cachedInputMethodPackages = runCatching {
            (getSystemService(INPUT_METHOD_SERVICE)
                as? android.view.inputmethod.InputMethodManager)
                ?.inputMethodList?.mapTo(mutableSetOf()) { it.packageName }.orEmpty()
        }.getOrDefault(emptySet())
    }

    private fun refreshCachedPolicy(preferences: SharedPreferences) {
        cachedEnabled = AppLockStore.isEnabled(preferences)
        cachedLockedPackages = AppLockStore.lockedPackages(preferences)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        unregisterPreferencesListener()
        expiryHandler.removeCallbacksAndMessages(null)
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        unregisterPreferencesListener()
        expiryHandler.removeCallbacksAndMessages(null)
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private val transientPackages = setOf(
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.documentsui",
            "com.google.android.documentsui",
        )
        @Volatile private var instance: AppLockAccessibilityService? = null

        /** Screenshot for the floating menu; false when service is off. */
        internal fun takeScreenshot(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) == true

        /** Timer mode: when the unlock expires while the app is still
         *  foreground, raise the gate then instead of waiting for the
         *  next window change. No-op when the service is off (the lock
         *  is not enforced then anyway). */
        internal fun scheduleTimerExpiry(packageName: String, delayMs: Long) {
            val service = instance ?: return
            service.expiryHandler.postDelayed(
                { service.onTimerExpired(packageName) },
                delayMs.coerceAtLeast(1_000L),
            )
        }
    }

    private val expiryHandler = Handler(Looper.getMainLooper())

    private fun onTimerExpired(packageName: String) {
        if (foregroundPackage != packageName) return
        val preferences = (applicationContext as? ManulApplication)?.securePreferences
            ?: return
        if (!cachedEnabled || packageName !in cachedLockedPackages) return
        if (AppLockStore.isUnlocked(preferences, packageName)) return
        raiseGate(packageName)
    }

    private fun raiseGate(packageName: String) {
        // Debounce per package on the monotonic clock: window-state
        // events repeat while the gate opens, and each one must not
        // stack another gate. (This body once called itself, which
        // crashed with StackOverflowError on entering a locked app --
        // Issue #150, Android 10.)
        val now = SystemClock.elapsedRealtime()
        val last = lastGateAtElapsedMs[packageName] ?: 0L
        if (now - last < 1_500L) return
        lastGateAtElapsedMs[packageName] = now
        try {
            startActivity(
                Intent(this, AppLockGateActivity::class.java)
                    .putExtra(AppLockGateActivity.EXTRA_PACKAGE, packageName)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    ),
            )
        } catch (error: RuntimeException) {
            android.util.Log.e("ManulAppLock", "Cannot raise app-lock gate", error)
            lastGateAtElapsedMs.remove(packageName)
        }
    }

    // Per-package gate debounce on the monotonic clock. A single
    // last-package slot let alternating apps (A-B-A) stack gates, and a
    // wall-clock timestamp could be stretched by clock changes.
    private val lastGateAtElapsedMs = ConcurrentHashMap<String, Long>()
    private var foregroundPackage: String? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // One unexpected failure in a single event must never kill the
        // service and with it all app-lock enforcement.
        try {
            handleAccessibilityEvent(event)
        } catch (error: StackOverflowError) {
            // Defense in depth (fresh-log StackOverflow): a stack
            // overflow in one event must not kill app-lock enforcement.
            android.util.Log.e("ManulAppLock", "Accessibility event overflowed", error)
        } catch (error: Exception) {
            android.util.Log.e("ManulAppLock", "Accessibility event failed", error)
            runCatching {
                (applicationContext as? ManulApplication)?.recordLog(
                    "ERROR",
                    "אירוע נגישות של נעילת אפליקציות נכשל: ${error.message}",
                )
            }
        }
    }

    private fun handleAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val packageName = event.packageName?.toString() ?: return
        if (!cachedEnabled) {
            foregroundPackage = packageName
            return
        }
        val preferences = (applicationContext as? ManulApplication)?.securePreferences ?: return
        // Transient system surfaces (keyboard, permission dialogs,
        // document picker) are not "leaving" the unlocked app.
        val isInputMethod = packageName in cachedInputMethodPackages ||
            Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore('/') == packageName
        if (packageName in transientPackages || isInputMethod) return
        val previousForeground = foregroundPackage
        foregroundPackage = packageName
        // Leaving ends the session only in until-exit mode (and in
        // until-close mode when the app was actually closed). Manul's
        // own gate and System UI transients do not count as leaving.
        if (previousForeground != null && previousForeground != packageName &&
            packageName != "com.manul.lock" && packageName != "com.android.systemui" &&
            AppLockStore.isUnlocked(preferences, previousForeground)
        ) {
            AppLockStore.onAppLeft(this, preferences, previousForeground)
        }
        if (previousForeground != packageName) {
            AppLockStore.onAppReturned(this, preferences, packageName)
        }
        val shouldGate = cachedEnabled && packageName != "com.manul.lock" &&
            packageName in cachedLockedPackages &&
            !AppLockStore.isUnlocked(preferences, packageName)
        if (!shouldGate) {
            // Foreground moved elsewhere (gate, home, another app): the
            // next arrival at a locked app must raise the gate again,
            // never be swallowed by an earlier debounce window. This is
            // what stops cancel-then-reopen from slipping past the gate.
            if (packageName != "com.android.systemui") {
                lastGateAtElapsedMs.keys.removeAll { it != packageName }
            }
            return
        }
        raiseGate(packageName)
    }

    override fun onInterrupt() = Unit
}

/** Password / NFC gate shown over a locked app. Cancel goes home. */
class AppLockGateActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PACKAGE = "com.manul.lock.extra.APP_LOCK_PACKAGE"
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // SINGLE_TOP/CLEAR_TOP can deliver a gate for a different app to
        // this existing instance; without this the gate would unlock the
        // stale package from onCreate. Recreate against the new target.
        setIntent(intent)
        recreate()
    }

    override fun onResume() {
        super.onResume()
        // The lock may have been turned off / the app deselected /
        // unlocked while this gate sat in the background; a stale gate
        // must not demand a password for an app that is no longer gated.
        val targetPackage = intent?.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val preferences = (applicationContext as? ManulApplication)?.securePreferences
        if (targetPackage.isNotBlank() && preferences != null &&
            !AppLockStore.shouldGate(preferences, targetPackage)
        ) {
            finish()
        }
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
                        (if (isMainSettingsPackage(targetPackage)) {
                            mainSettingsIntent(this@AppLockGateActivity)
                        } else {
                            packageManager.getLaunchIntentForPackage(targetPackage)
                        })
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

    // System Back must behave exactly like Cancel (go home). The default
    // finish() would drop the user straight into the locked app behind
    // the gate, bypassing the password entirely.
    BackHandler { onCancel() }

    fun submit() {
        when {
            secret.isEmpty() ->
                error = if (hebrew) "יש להזין סיסמה או קוד." else "Enter a password or PIN."
            // Master password always opens the gate too (forgotten
            // separate password / app-lock lockout included).
            passwordManager.verifyAppLockOrMaster(secret) -> onUnlocked()
            else -> {
                val remainders = buildList {
                    if (passwordManager.hasAppLockPassword) {
                        add(passwordManager.appLockLockRemainingMillis())
                    }
                    if (passwordManager.hasMasterPassword) {
                        add(passwordManager.masterLockRemainingMillis())
                    }
                }
                val waitMillis =
                    if (remainders.isNotEmpty() && remainders.all { it > 0L }) {
                        remainders.min()
                    } else {
                        0L
                    }
                val waitSeconds = (waitMillis + 999L) / 1000L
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
                "הזינו את סיסמת נעילת האפליקציות או סיסמת מנהל, או הצמידו תג NFC."
            } else {
                "Enter the app-lock or master password, or tap an NFC tag."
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
            // App lock is a lower gate: a registered ordinary card
            // (kiosk-level) may open it, and so may a secure SUN tag
            // (master-level). Neither is upgraded beyond this gate.
            allowed = setOf(PasswordCredential.KIOSK, PasswordCredential.MASTER),
            onStatus = { error = it },
            onVerified = { onUnlocked() },
        )
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
            Text(if (hebrew) "ביטול וחזרה למסך הבית" else "Cancel and go home")
        }
    }
}
