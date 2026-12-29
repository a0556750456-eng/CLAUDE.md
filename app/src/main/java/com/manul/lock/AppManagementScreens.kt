package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.UserManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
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
import android.content.pm.PackageManager as AndroidPackageManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ManagedApp(
    val packageName: String,
    val label: String,
    val system: Boolean,
    val userInstalled: Boolean,
    val launcher: Boolean,
    val suspended: Boolean?,
    val uninstallBlocked: Boolean?,
    val hidden: Boolean,
    val disabled: Boolean,
)

private enum class AppFilter { LAUNCHER, USER, SYSTEM, BLOCKED, DISABLED, ALL, PROTECTED, HIDDEN }

/**
 * Uniform original-state policy for every reversible app action
 * (hide/disable/Play/uninstall-block/manual-suspend): the original is
 * remembered once, before the first change, and restoring without a
 * saved original is refused instead of guessing a natural state that
 * may undo a state set outside Manul.
 */
private fun rememberOriginalIfAbsent(
    preferences: SharedPreferences,
    packageName: String,
    key: String,
    value: String,
) {
    if (AppStateMemory.originalValue(preferences, packageName, key) == null) {
        AppStateMemory.rememberOriginalValue(preferences, packageName, key, value)
    }
}

/**
 * The global DISALLOW_UNINSTALL_APPS restriction makes
 * isUninstallBlocked() true for every package. Clearing one app's own
 * per-package block must still succeed (and be recorded) while the
 * global block stays active; the effective state alone cannot verify it.
 */
private fun globalUninstallBlocked(context: Context): Boolean = runCatching {
    (context.getSystemService(Context.USER_SERVICE) as UserManager)
        .hasUserRestriction(UserManager.DISALLOW_UNINSTALL_APPS)
}.getOrDefault(false)

private fun originalBooleanOrError(
    preferences: SharedPreferences,
    packageName: String,
    key: String,
): Boolean = (AppStateMemory.originalValue(preferences, packageName, key)
    ?: error("לא נשמר המצב המקורי; לא שיניתי את ההגדרה.")).toBooleanStrict()

private fun originalIntOrError(
    preferences: SharedPreferences,
    packageName: String,
    key: String,
): Int = (AppStateMemory.originalValue(preferences, packageName, key)
    ?: error("לא נשמר המצב המקורי; לא שיניתי את ההגדרה.")).toInt()

private fun playStoreDisabledActual(context: Context): Boolean = runCatching {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    val admin = manulAdminComponent(context)
    dpm.isPackageSuspended(admin, "com.android.vending") ||
        ((context.applicationContext as ManulApplication).securePreferences
            .getBoolean("play_store_disabled", false) &&
            dpm.isApplicationHidden(admin, "com.android.vending")) ||
        runCatching {
            val setting = context.packageManager.getApplicationEnabledSetting("com.android.vending")
            setting == AndroidPackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                setting == AndroidPackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
                setting == AndroidPackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED ||
                !context.packageManager.getApplicationInfo("com.android.vending", 0).enabled
        }.getOrDefault(false)
}.getOrDefault(false)

private fun playStoreHiddenActual(
    context: Context,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
): Boolean = runCatching {
    (devicePolicyManager.isDeviceOwnerApp(context.packageName) || devicePolicyManager.isProfileOwnerApp(context.packageName)) &&
        devicePolicyManager.isApplicationHidden(adminComponent, "com.android.vending")
}.getOrDefault(false)

@Composable
internal fun UninstallProtectionScreen(
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Live owner state: Device Owner can be granted/released while this
    // screen is open; a remembered value would show/enforce stale state.
    var owner by remember {
        mutableStateOf((devicePolicyManager.isDeviceOwnerApp(context.packageName) || devicePolicyManager.isProfileOwnerApp(context.packageName)))
    }
    var apps by remember { mutableStateOf<List<ManagedApp>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current

    suspend fun refresh() {
        owner = (devicePolicyManager.isDeviceOwnerApp(context.packageName) || devicePolicyManager.isProfileOwnerApp(context.packageName))
        apps = withContext(Dispatchers.IO) {
            loadManagedApps(context, devicePolicyManager, adminComponent, owner)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    try {
                        refresh()
                    } catch (failure: kotlinx.coroutines.CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        error = failure.localizedMessage ?: "Could not load applications."
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        try {
            refresh()
        } catch (failure: kotlinx.coroutines.CancellationException) {
            throw failure
        } catch (failure: Exception) {
            error = failure.localizedMessage ?: "Could not load applications."
        }
    }
    LazyColumn(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(if (hebrew) "בחירת אפליקציות לחסימה / אישור הסרה" else "Choose apps to protect from uninstall", style = MaterialTheme.typography.titleLarge)
            if (!owner) Text(if (hebrew) "נדרשת הרשאת בעל מכשיר." else "Device Owner is required.")
            Text(if (hebrew) "חסימה כללית של הסרת אפליקציות גוברת על הבחירות האישיות." else "A global uninstall restriction overrides individual choices.")
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(if (hebrew) "חיפוש" else "Search") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        }
        val eligibleApps = apps.filter { app ->
            // The picker is only for packages that Manul can individually
            // protect. System packages are already protected by Android and
            // must not be presented as user-selectable targets. Manul itself
            // is also excluded because its uninstall protection is managed
            // through the dedicated app/device-owner controls.
            !app.system &&
                app.packageName != context.packageName &&
                (app.label.contains(query, true) || app.packageName.contains(query, true))
        }
        if (eligibleApps.isEmpty()) {
            item {
                Text(
                    if (hebrew) {
                        if (query.isBlank()) "לא נמצאו אפליקציות שניתן לבחור להגנת הסרה."
                        else "לא נמצאו אפליקציות מתאימות לחיפוש."
                    } else {
                        if (query.isBlank()) "No apps are eligible for individual uninstall protection."
                        else "No eligible apps match your search."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                )
            }
        }
        items(
            eligibleApps,
            key = { it.packageName },
        ) { app ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LauncherAppIcon(LauncherApp(app.label, app.packageName, 0), Modifier.size(40.dp))
                Column(Modifier.weight(1f)) {
                    Text(app.label, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(
                        if (app.system) {
                            if (hebrew) "אפליקציית מערכת — מוגנת מהסרה" else "System app — protected from uninstall"
                        } else app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    if (app.hidden || app.disabled || app.suspended == true) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (app.hidden) HiddenAppBadge(hebrew)
                            if (app.disabled || app.suspended == true) DisabledAppBadge(hebrew)
                        }
                    }
                }
                if (!app.system) {
                    Switch(
                        colors = manulSwitchColors(),
                        checked = app.uninstallBlocked == true,
                        enabled = owner && !busy && app.packageName != context.packageName,
                        onCheckedChange = { blocked ->
                            if (busy) return@Switch
                            scope.launch {
                                busy = true
                                try {
                                    withContext(Dispatchers.IO) {
                                        if (blocked) requireUserAppForRestriction(context, app.packageName)
                                        val statePreferences = (context.applicationContext as ManulApplication).securePreferences
                                        // Off always clears this app's own block,
                                        // even under the global restriction;
                                        // restoring a snapshot captured from
                                        // the effective state would keep it on.
                                        val targetBlocked = blocked
                                        if (blocked) {
                                            rememberOriginalIfAbsent(
                                                statePreferences,
                                                app.packageName,
                                                "uninstall_blocked",
                                                devicePolicyManager.isUninstallBlocked(adminComponent, app.packageName).toString(),
                                            )
                                        }
                                        devicePolicyManager.setUninstallBlocked(adminComponent, app.packageName, targetBlocked)
                                        // Hidden packages read back as not
                                        // blocked even when the setting was
                                        // accepted; remembered state below
                                        // is the truthful switch state.
                                        check(
                                            devicePolicyManager.isUninstallBlocked(adminComponent, app.packageName) == targetBlocked ||
                                                app.hidden ||
                                                (!targetBlocked && globalUninstallBlocked(context)),
                                        ) {
                                            "Android rejected uninstall protection."
                                        }
                                        AppStateMemory.setUninstallBlocked(
                                            statePreferences,
                                            app.packageName,
                                            targetBlocked,
                                            app.uninstallBlocked == true,
                                        )
                                        if (!blocked) AppStateMemory.clearOriginalValue(statePreferences, app.packageName, "uninstall_blocked")
                                    }
                                    refresh()
                                    error = ""
                                } catch (failure: kotlinx.coroutines.CancellationException) {
                                    throw failure
                                } catch (failure: Exception) {
                                    // Never show a bare package name as the
                                    // error (NameNotFoundException message).
                                    val message = failure.localizedMessage.orEmpty()
                                    error = if (message.isBlank() || message == app.packageName) {
                                        if (hebrew) "לא הצלחנו לעדכן את חסימת ההסרה. נסה שוב."
                                        else "Could not update uninstall protection."
                                    } else message
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun AppCatalogScreen(
    preferences: SharedPreferences,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
    hebrew: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
) {
    val context = LocalContext.current
    val appStatePreferences = (context.applicationContext as ManulApplication).securePreferences
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<ManagedApp>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(if (embedded) AppFilter.ALL else AppFilter.LAUNCHER) }
    var selectedApp by remember { mutableStateOf<ManagedApp?>(null) }
    var protectedSystemPackage by remember { mutableStateOf<String?>(null) }
    var showOwnerWarning by remember { mutableStateOf(false) }
    var parentalProtectedPackages by remember { mutableStateOf<Set<String>>(emptySet()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var refreshJob by remember { mutableStateOf<Job?>(null) }
    var watchdogTargets by remember {
        mutableStateOf(preferences.getStringSet(AccessibilityWatchdogService.TARGETS, emptySet()).orEmpty().toSet())
    }
    var autoDisableNewApps by remember {
        mutableStateOf(preferences.getBoolean("auto_disable_new_apps", false))
    }
    var updateNotifications by remember {
        mutableStateOf(preferences.getBoolean("app_update_notifications", false))
    }
    // Play switches show the REAL package state, never a stored
    // preference that can disagree with Android after any other change.
    var playStoreDisabled by remember { mutableStateOf(playStoreDisabledActual(context)) }
    var playStoreHidden by remember {
        mutableStateOf(playStoreHiddenActual(context, devicePolicyManager, adminComponent))
    }
    var pendingUninstall by remember { mutableStateOf<ManagedApp?>(null) }
    // Live owner state, refreshed with every app reload / resume.
    var owner by remember {
        mutableStateOf((devicePolicyManager.isDeviceOwnerApp(context.packageName) || devicePolicyManager.isProfileOwnerApp(context.packageName)))
    }
    val strings = if (hebrew) CatalogStrings.hebrew else CatalogStrings.english
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null && !busy) {
            busy = true
            status = if (hebrew) "קורא את הקובץ שנבחר…" else "Reading the selected file…"
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { installSelectedApk(context, uri) }
                    status = if (hebrew) "הבקשה נשלחה ל־Android — ממתין לתוצאה." else "Sent to Android — waiting for the result."
                } catch (error: Exception) {
                    status = error.localizedMessage ?: if (hebrew) "התקנת APK נכשלה." else "APK installation failed."
                } finally {
                    busy = false
                }
            }
        }
    }

    fun refreshApps() {
        owner = (devicePolicyManager.isDeviceOwnerApp(context.packageName) || devicePolicyManager.isProfileOwnerApp(context.packageName))
        playStoreDisabled = playStoreDisabledActual(context)
        playStoreHidden = playStoreHiddenActual(context, devicePolicyManager, adminComponent)
        watchdogTargets = preferences
            .getStringSet(AccessibilityWatchdogService.TARGETS, emptySet()).orEmpty().toSet()
        autoDisableNewApps = preferences.getBoolean("auto_disable_new_apps", false)
        updateNotifications = preferences.getBoolean("app_update_notifications", false)
        refreshJob?.cancel()
        parentalProtectedPackages = buildSet {
            addAll(preferences.getStringSet(ParentalControlPreferences.MEDIA_PACKAGES, emptySet()).orEmpty())
            ParentalControlPreferences.settingsActions.forEach { action ->
                addAll(
                    preferences.getStringSet(ParentalControlPreferences.SETTINGS_PREFIX + action, emptySet())
                        .orEmpty(),
                )
            }
        }
        refreshJob = scope.launch {
            try {
                apps = withContext(Dispatchers.IO) {
                    loadManagedApps(context, devicePolicyManager, adminComponent, owner)
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                status = error.localizedMessage ?: strings.refreshFailed
            }
        }
    }
    fun performAppAction(packageName: String, action: suspend () -> Unit) {
        // Busy guard at entry: a second tap while an action runs must
        // not race it (and must not clear busy under the first action).
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                status = strings.updated
                owner = (devicePolicyManager.isDeviceOwnerApp(context.packageName) || devicePolicyManager.isProfileOwnerApp(context.packageName))
                playStoreDisabled = playStoreDisabledActual(context)
                playStoreHidden = playStoreHiddenActual(context, devicePolicyManager, adminComponent)
                val refreshedApps = withContext(Dispatchers.IO) {
                    loadManagedApps(context, devicePolicyManager, adminComponent, owner)
                }
                apps = refreshedApps
                selectedApp = refreshedApps.firstOrNull { it.packageName == packageName }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                status = error.localizedMessage ?: strings.actionFailed
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { refreshApps() }
    DisposableEffect(context, hebrew) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                val result = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                status = when (result) {
                    PackageInstaller.STATUS_SUCCESS ->
                        if (hebrew) "הפעולה הושלמה בהצלחה." else "Completed successfully."
                    PackageInstaller.STATUS_PENDING_USER_ACTION ->
                        if (hebrew) "נדרש אישור במסך Android." else "Confirmation is required in Android."
                    else -> (if (hebrew) "הפעולה נכשלה" else "The operation failed") +
                        detail?.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty()
                }
                refreshApps()
            }
        }
        ContextCompat.registerReceiver(
            context, receiver,
            IntentFilter(UpdateInstallReceiver.ACTION_APP_RESULT),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshApps()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val filteredApps = apps.filter { app ->
        // Each category shows only its own apps: hidden only in Hidden,
        // disabled only in Disabled, uninstall-protected only there.
        val matchesFilter = when (filter) {
            AppFilter.LAUNCHER -> app.launcher && !app.hidden
            AppFilter.ALL -> true
            AppFilter.USER -> app.userInstalled && !app.hidden
            AppFilter.SYSTEM -> app.system && !app.hidden
            AppFilter.BLOCKED -> app.uninstallBlocked == true
            AppFilter.DISABLED -> app.disabled || app.suspended == true
            AppFilter.PROTECTED -> app.packageName in parentalProtectedPackages
            AppFilter.HIDDEN -> app.hidden
        }
        matchesFilter && (
            app.label.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true)
            )
    }
    val protectedAppCount = filteredApps.count { app ->
        app.packageName in parentalProtectedPackages ||
            app.suspended == true || app.uninstallBlocked == true || app.hidden
    }
    val activePolicies = filteredApps.sumOf { app ->
        (if (app.suspended == true) 1 else 0) +
            (if (app.uninstallBlocked == true) 1 else 0) +
            (if (app.hidden) 1 else 0)
    }
    val blockedCount = apps.count { it.uninstallBlocked == true }
    val hiddenCount = apps.count { it.hidden }
    val disabledCount = apps.count { it.disabled || it.suspended == true }
    val visibleCount = apps.count { !it.hidden }
    LazyColumn(
        modifier.fillMaxSize().padding(if (embedded) 0.dp else 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!embedded) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextButton(onClick = onBack) { Text(strings.back) }
                        Text(strings.title, style = MaterialTheme.typography.titleLarge)
                    }
                    Text(strings.subtitle, style = MaterialTheme.typography.bodyMedium)
                    Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(if (owner) strings.adminActive else strings.adminInactive, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                            Text(strings.adminInfo, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Button(
                        onClick = { picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*")) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (busy) strings.installing else strings.installApk) }
                    Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (hebrew) "חסימה והסרה" else "Blocking and removal",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                if (hebrew) {
                                    "חסומות להסרה: $blockedCount · מוסתרות: $hiddenCount · מושבתות: $disabledCount · גלויות: $visibleCount"
                                } else {
                                    "Uninstall blocked: $blockedCount · Hidden: $hiddenCount · Disabled: $disabledCount · Visible: $visibleCount"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    HorizontalAppSwitch(
                        label = if (hebrew) "השעיה אוטומטית של אפליקציות מותקנות חדשות (נדרש Device Owner)" else "Auto-suspend newly installed apps (Device Owner required)",
                        checked = autoDisableNewApps,
                        enabled = !busy && owner,
                        onCheckedChange = { checked ->
                            if (!busy && preferences.edit()
                                    .putBoolean("auto_disable_new_apps", checked).commit()
                            ) {
                                autoDisableNewApps = checked
                            } else {
                                status = strings.actionFailed
                            }
                        },
                    )
                    HorizontalAppSwitch(
                        label = if (hebrew) "התראות על עדכוני אפליקציות" else "App update notifications",
                        checked = updateNotifications,
                        enabled = !busy,
                        onCheckedChange = { checked ->
                            if (!busy && preferences.edit()
                                    .putBoolean("app_update_notifications", checked).commit()
                            ) {
                                updateNotifications = checked
                            } else {
                                status = strings.actionFailed
                            }
                        },
                    )
                    Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (hebrew) "Google Play Store" else "Google Play Store", style = MaterialTheme.typography.titleMedium)
                            HorizontalAppSwitch(
                                label = if (hebrew) "השבתת החנות בלבד" else "Disable Play Store",
                                checked = playStoreDisabled,
                                enabled = !busy,
                                onCheckedChange = { checked ->
                                    if (busy) return@HorizontalAppSwitch
                                    owner = (devicePolicyManager.isDeviceOwnerApp(context.packageName) || devicePolicyManager.isProfileOwnerApp(context.packageName))
                                    if (!owner) showOwnerWarning = true
                                    else {
                                        busy = true
                                        val result = runCatching {
                                            val admin = manulAdminComponent(context)
                                            val packageName = "com.android.vending"
                                            // Use the Device Owner suspension API instead of changing
                                            // PackageManager enabled state, which Android may reject
                                            // for the protected Play Store package on OEM builds.
                                            val originalSuspended = devicePolicyManager.isPackageSuspended(admin, packageName)
                                            rememberOriginalIfAbsent(
                                                appStatePreferences, packageName, "play_store_suspended",
                                                originalSuspended.toString(),
                                            )
                                            // Migrate/restore any snapshot left by the previous
                                            // PackageManager-based implementation before applying
                                            // the new reversible suspension policy.
                                            AppStateMemory.originalValue(appStatePreferences, packageName, "disabled")?.let { raw ->
                                                // Legacy PackageManager state: Android may refuse
                                                // component-state changes; that must not block
                                                // the suspension path below.
                                                runCatching {
                                                    context.packageManager.setApplicationEnabledSetting(packageName, raw.toInt(), 0)
                                                }
                                                AppStateMemory.clearOriginalValue(appStatePreferences, packageName, "disabled")
                                            }
                                            val targetSuspended = if (checked) true else
                                                originalBooleanOrError(appStatePreferences, packageName, "play_store_suspended")
                                            if (checked) {
                                                rememberOriginalIfAbsent(
                                                    appStatePreferences, packageName,
                                                    "play_store_disable_hidden",
                                                    devicePolicyManager
                                                        .isApplicationHidden(admin, packageName)
                                                        .toString(),
                                                )
                                            }
                                            val failures = runCatching {
                                                devicePolicyManager.setPackagesSuspended(
                                                    admin, arrayOf(packageName), targetSuspended,
                                                )
                                            }.getOrDefault(arrayOf(packageName))
                                            val suspendedNow = runCatching {
                                                devicePolicyManager.isPackageSuspended(admin, packageName)
                                            }.getOrDefault(false)
                                            if (checked) {
                                                // Play refuses suspension on some
                                                // OEM builds; hiding really
                                                // disables it and is reversible.
                                                if (packageName in failures || !suspendedNow) {
                                                    setManulApplicationHidden(
                                                        context, packageName, hidden = true,
                                                        label = "Google Play",
                                                        source = HiddenAppSources.DISABLED,
                                                    )
                                                }
                                                check(
                                                    suspendedNow ||
                                                        devicePolicyManager.isApplicationHidden(admin, packageName),
                                                ) { strings.actionFailed }
                                            } else {
                                                val originalHidden = AppStateMemory.originalValue(
                                                    appStatePreferences, packageName,
                                                    "play_store_disable_hidden",
                                                )?.toBooleanStrictOrNull() ?: false
                                                if (!originalHidden) {
                                                    runCatching {
                                                        setManulApplicationHidden(
                                                            context, packageName, hidden = false,
                                                            label = "Google Play",
                                                            source = HiddenAppSources.DISABLED,
                                                        )
                                                    }
                                                }
                                                AppStateMemory.clearOriginalValue(
                                                    appStatePreferences, packageName,
                                                    "play_store_disable_hidden",
                                                )
                                            }
                                            targetSuspended
                                        }
                                        busy = false
                                        // Switch follows Android's real
                                        // state, success or failure.
                                        if (result.isSuccess) {
                                            preferences.edit().putBoolean("play_store_disabled", checked).commit()
                                        }
                                        playStoreDisabled = playStoreDisabledActual(context)
                                        if (result.isSuccess) {
                                            if (!checked) AppStateMemory.clearOriginalValue(appStatePreferences, "com.android.vending", "play_store_suspended")
                                            refreshApps()
                                        } else {
                                            status = result.exceptionOrNull()?.localizedMessage ?: strings.actionFailed
                                        }
                                    }
                                },
                            )
                            HorizontalAppSwitch(
                                label = if (hebrew) "הסתרת אייקון החנות בלבד" else "Hide Play Store icon",
                                checked = playStoreHidden,
                                enabled = !busy,
                                onCheckedChange = { checked ->
                                    if (busy) return@HorizontalAppSwitch
                                    owner = (devicePolicyManager.isDeviceOwnerApp(context.packageName) || devicePolicyManager.isProfileOwnerApp(context.packageName))
                                    if (!owner) showOwnerWarning = true
                                    else {
                                        busy = true
                                        val result = runCatching {
                                            if (checked) {
                                                val original = devicePolicyManager.isApplicationHidden(adminComponent, "com.android.vending")
                                                rememberOriginalIfAbsent(appStatePreferences, "com.android.vending", "hidden", original.toString())
                                            }
                                            setManulApplicationHidden(
                                                context,
                                                "com.android.vending",
                                                hidden = checked,
                                                label = "Google Play",
                                                source = HiddenAppSources.PLAY_STORE,
                                            )
                                            checked
                                        }
                                        busy = false
                                        playStoreHidden = playStoreHiddenActual(
                                            context, devicePolicyManager, adminComponent,
                                        )
                                        if (result.isSuccess) {
                                            preferences.edit().putBoolean("play_store_hidden", playStoreHidden).commit()
                                            if (!checked) AppStateMemory.clearOriginalValue(appStatePreferences, "com.android.vending", "hidden")
                                            refreshApps()
                                        } else {
                                            status = result.exceptionOrNull()?.localizedMessage ?: strings.actionFailed
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(strings.search) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppFilter.values().forEach { option ->
                        FilterChip(
                            selected = filter == option,
                            onClick = { filter = option },
                            label = {
                                Text(
                                    when (option) {
                                        AppFilter.LAUNCHER -> if (hebrew) "מסך הבית" else "Launcher"
                                        AppFilter.ALL -> strings.all
                                        AppFilter.USER -> strings.user
                                        AppFilter.SYSTEM -> strings.system
                                        AppFilter.BLOCKED -> if (hebrew) "חסומות להסרה" else "Blocked"
                                        AppFilter.DISABLED -> if (hebrew) "מושבתות" else "Disabled"
                                        AppFilter.PROTECTED -> if (hebrew) "מוגנות" else "Protected"
                                        AppFilter.HIDDEN -> if (hebrew) "מוסתרות" else "Hidden"
                                    },
                                )
                            },
                        )
                    }
                }
                Text(
                    "${strings.count(filteredApps.size)} · ${strings.protectedCount(protectedAppCount)} · ${strings.activeCount(activePolicies)}",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        items(filteredApps, key = { it.packageName }) { app ->
            val active = app.suspended == true || app.uninstallBlocked == true || app.hidden ||
                app.packageName in parentalProtectedPackages
            Card(
                modifier = Modifier.fillMaxWidth().clickable { selectedApp = app },
                colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder(),
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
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
                        if (app.hidden) HiddenAppBadge(hebrew)
                        if (app.disabled || app.suspended == true) DisabledAppBadge(hebrew)
                        if (app.uninstallBlocked == true) StatusBadge(if (hebrew) "מוגנת מהסרה" else "Uninstall protected")
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            enabled = !busy && app.packageName != context.packageName,
                            onClick = {
                                if (!owner) showOwnerWarning = true
                                else performAppAction(app.packageName) {
                                    withContext(Dispatchers.IO) {
                                        if (!app.hidden) requireNonessentialApp(context, app.packageName)
                                        val statePreferences = (context.applicationContext as ManulApplication).securePreferences
                                        if (!app.hidden) {
                                            rememberOriginalIfAbsent(statePreferences, app.packageName, "hidden", app.hidden.toString())
                                        }
                                        setManulApplicationHidden(
                                            context,
                                            app.packageName,
                                            hidden = !app.hidden,
                                            label = app.label,
                                            source = HiddenAppSources.MANUAL,
                                        )
                                        AppStateMemory.setHidden(statePreferences, app.packageName, !app.hidden, app.hidden)
                                        if (app.hidden) AppStateMemory.clearOriginalValue(statePreferences, app.packageName, "hidden")
                                    }
                                }
                            },
                        ) { Text(if (app.hidden) { if (hebrew) "הצגה" else "Unhide" } else { if (hebrew) "הסתרה" else "Hide" }) }
                        OutlinedButton(
                            enabled = !busy && app.packageName != context.packageName,
                            onClick = {
                                if (!owner) showOwnerWarning = true
                                else performAppAction(app.packageName) {
                                    withContext(Dispatchers.IO) {
                                        setManulAppDisabled(context, app.packageName, disabled = !app.disabled)
                                    }
                                }
                            },
                        ) { Text(if (app.disabled) { if (hebrew) "הפעלה" else "Enable" } else { if (hebrew) "השבתה" else "Disable" }) }
                        OutlinedButton(
                            enabled = !busy && app.packageName != context.packageName,
                            onClick = {
                                // Never uninstall on a single tap: silent
                                // Device Owner uninstall has no Android
                                // confirmation of its own.
                                if (app.system) {
                                    protectedSystemPackage = app.packageName
                                } else if (!busy) {
                                    pendingUninstall = app
                                }
                            },
                        ) { Text(if (hebrew) "הסרה" else "Uninstall") }
                    }
                }
            }
        }
    }

    pendingUninstall?.let { app ->
        AlertDialog(
            onDismissRequest = { if (!busy) pendingUninstall = null },
            title = { Text(if (hebrew) "הסרת ${app.label}?" else "Uninstall ${app.label}?") },
            text = {
                Text(
                    if (hebrew) {
                        "האפליקציה ${app.label} (${app.packageName}) תוסר מהמכשיר. " +
                            "עם Device Owner ההסרה שקטה ולא תופיע בקשת אישור נוספת של Android."
                    } else {
                        "${app.label} (${app.packageName}) will be removed from this device. " +
                            "With Device Owner the uninstall is silent and Android will not ask again."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        if (busy) return@TextButton
                        busy = true
                        pendingUninstall = null
                        runCatching {
                            requireUserAppForRestriction(context, app.packageName)
                            requireNonessentialApp(context, app.packageName)
                            uninstallAppSilentlyOrPrompt(context, app.packageName)
                        }.onSuccess { silent ->
                            status = if (silent) {
                                if (hebrew) "הסרת ${app.label} החלה בשקט." else "Silent uninstall of ${app.label} started."
                            } else {
                                if (hebrew) "אשר את ההסרה במסך Android." else "Confirm the uninstall in Android."
                            }
                        }.onFailure { error ->
                            status = error.localizedMessage ?: strings.actionFailed
                        }
                        busy = false
                        refreshApps()
                    },
                ) { Text(if (hebrew) "הסר" else "Uninstall") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pendingUninstall = null }) {
                    Text(if (hebrew) "ביטול" else "Cancel")
                }
            },
        )
    }

    selectedApp?.let { app ->
        AlertDialog(
            onDismissRequest = { selectedApp = null },
            title = { Text(app.label, maxLines = 1) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (app.hidden) HiddenAppBadge(hebrew)
                    Text(
                        if (hebrew) "המתגים האלה דורשים הרשאת Device Owner." else "These controls require Device Owner privileges.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    HorizontalAppSwitch(
                        label = if (hebrew) "השעה אם שירות נגישות נדרש כבה" else "Suspend if a required Accessibility service is disabled",
                        checked = app.packageName in watchdogTargets,
                        enabled = !busy,
                        onCheckedChange = { selected ->
                            if (busy) return@HorizontalAppSwitch
                            try {
                                owner = (devicePolicyManager.isDeviceOwnerApp(context.packageName) || devicePolicyManager.isProfileOwnerApp(context.packageName))
                                when {
                                    selected && app.packageName == context.packageName ->
                                        status = if (hebrew) {
                                            "לא ניתן לבחור את מנעול עצמו לניטור החירום."
                                        } else {
                                            "Manul itself cannot be a watchdog target."
                                        }
                                    selected && isEssentialPackage(context, app.packageName) ->
                                        status = if (hebrew) {
                                            "לא ניתן לחסום אפליקציית מערכת חיונית."
                                        } else {
                                            "Essential system apps cannot be blocked."
                                        }
                                    selected && !owner -> showOwnerWarning = true
                                    else -> {
                                        val updated = if (selected) {
                                            watchdogTargets + app.packageName
                                        } else {
                                            watchdogTargets - app.packageName
                                        }
                                        check(
                                            preferences.edit().putStringSet(
                                                AccessibilityWatchdogService.TARGETS, updated,
                                            ).commit(),
                                        ) { strings.actionFailed }
                                        // Reread: the switch shows what is
                                        // actually stored, not the intent.
                                        watchdogTargets = preferences.getStringSet(
                                            AccessibilityWatchdogService.TARGETS, emptySet(),
                                        ).orEmpty().toSet()
                                        status = ""
                                    }
                                }
                            } catch (error: Exception) {
                                status = error.localizedMessage ?: strings.actionFailed
                            }
                        },
                    )
                    if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
                    HorizontalAppSwitch(
                        label = "${strings.hideApp} · ${strings.requiresDeviceOwner}",
                        checked = app.hidden,
                        enabled = !busy && app.packageName != context.packageName,
                        onCheckedChange = { hidden ->
                            if (!owner) {
                                showOwnerWarning = true
                            } else {
                                performAppAction(app.packageName) {
                                    withContext(Dispatchers.IO) {
                                        val statePreferences = (context.applicationContext as ManulApplication).securePreferences
                                        if (hidden) {
                                            requireNonessentialApp(context, app.packageName)
                                            rememberOriginalIfAbsent(statePreferences, app.packageName, "hidden", app.hidden.toString())
                                        }
                                        setManulApplicationHidden(
                                            context,
                                            app.packageName,
                                            hidden = hidden,
                                            label = app.label,
                                            source = HiddenAppSources.MANUAL,
                                        )
                                        AppStateMemory.setHidden(statePreferences, app.packageName, hidden, app.hidden)
                                        if (!hidden) AppStateMemory.clearOriginalValue(statePreferences, app.packageName, "hidden")
                                    }
                                }
                            }
                        },
                    )
                    HorizontalAppSwitch(
                        label = "${strings.suspend} · ${strings.requiresDeviceOwner}",
                        checked = app.packageName in PolicyEnforcementManager.sourcePackages(appStatePreferences, RestrictionSource.MANUAL),
                        enabled = !busy && app.packageName != context.packageName,
                        onCheckedChange = { suspended ->
                            if (!owner) {
                                showOwnerWarning = true
                            } else {
                                performAppAction(app.packageName) {
                                    withContext(Dispatchers.IO) {
                                        val statePreferences = (context.applicationContext as ManulApplication).securePreferences
                                        val current = PolicyEnforcementManager.sourcePackages(statePreferences, RestrictionSource.MANUAL)
                                        val targetManual = if (suspended) {
                                            requireNonessentialApp(context, app.packageName)
                                            rememberOriginalIfAbsent(
                                                statePreferences, app.packageName, "manual_suspended",
                                                (app.packageName in current).toString(),
                                            )
                                            true
                                        } else {
                                            originalBooleanOrError(statePreferences, app.packageName, "manual_suspended")
                                        }
                                        PolicyEnforcementManager.setSourcePackages(
                                            context,
                                            RestrictionSource.MANUAL,
                                            if (targetManual) current + app.packageName else current - app.packageName,
                                        )
                                        AppStateMemory.setManuallySuspended(
                                            statePreferences,
                                            app.packageName,
                                            targetManual,
                                            app.packageName in current,
                                        )
                                        if (!suspended) AppStateMemory.clearOriginalValue(statePreferences, app.packageName, "manual_suspended")
                                    }
                                }
                            }
                        },
                    )
                    HorizontalAppSwitch(
                        label = if (hebrew) "השבתה · Disable" else "Disable",
                        checked = app.disabled,
                        enabled = !busy && app.packageName != context.packageName,
                        onCheckedChange = { disabled ->
                            if (!owner) {
                                showOwnerWarning = true
                            } else {
                                performAppAction(app.packageName) {
                                    withContext(Dispatchers.IO) {
                                        setManulAppDisabled(context, app.packageName, disabled)
                                    }
                                }
                            }
                        },
                    )
                    HorizontalAppSwitch(
                        label = "${strings.blockUninstall} · ${strings.requiresDeviceOwner}",
                        checked = app.uninstallBlocked == true,
                        enabled = !busy && app.packageName != context.packageName,
                        onCheckedChange = { blocked ->
                            if (blocked && app.system) {
                                protectedSystemPackage = app.packageName
                            } else if (!owner) {
                                showOwnerWarning = true
                            } else {
                                performAppAction(app.packageName) {
                                    withContext(Dispatchers.IO) {
                                        val statePreferences = (context.applicationContext as ManulApplication).securePreferences
                                        // Off always clears this app's own block,
                                        // even under the global restriction.
                                        val targetBlocked = blocked
                                        if (blocked) {
                                            requireUserAppForRestriction(context, app.packageName)
                                            rememberOriginalIfAbsent(
                                                statePreferences, app.packageName, "uninstall_blocked",
                                                devicePolicyManager.isUninstallBlocked(adminComponent, app.packageName).toString(),
                                            )
                                        }
                                        devicePolicyManager.setUninstallBlocked(adminComponent, app.packageName, targetBlocked)
                                        check(
                                            devicePolicyManager.isUninstallBlocked(adminComponent, app.packageName) == targetBlocked ||
                                                app.hidden ||
                                                (!targetBlocked && globalUninstallBlocked(context)),
                                        ) {
                                            strings.actionFailed
                                        }
                                        AppStateMemory.setUninstallBlocked(
                                            statePreferences,
                                            app.packageName,
                                            targetBlocked,
                                            app.uninstallBlocked == true,
                                        )
                                        if (!blocked) AppStateMemory.clearOriginalValue(statePreferences, app.packageName, "uninstall_blocked")
                                    }
                                }
                            }
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedApp = null }) { Text(strings.close) }
            },
        )
    }

    protectedSystemPackage?.let { packageName ->
        // No hide shortcut here: essential system apps cannot be
        // blocked, and non-essential ones use the regular Hide control.
        AlertDialog(
            onDismissRequest = { protectedSystemPackage = null },
            title = { Text(if (hebrew) "אפליקציית מערכת" else "System app") },
            text = {
                Text(
                    if (hebrew) {
                        "לא ניתן להסיר אפליקציית מערכת ($packageName) או לחסום את הסרתה, אבל אפשר להסתיר או להשבית אותה מהכפתורים כאן ולהחזיר בכל רגע. רק אפליקציות ליבה חיוניות באמת אי אפשר לחסום."
                    } else {
                        "A system app ($packageName) cannot be uninstalled or uninstall-blocked, but it can be hidden or disabled from the controls here and restored at any time. Only true core apps cannot be blocked."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = { protectedSystemPackage = null }) { Text(strings.close) }
            },
        )
    }

    if (showOwnerWarning) {
        AlertDialog(
            onDismissRequest = { showOwnerWarning = false },
            title = { Text(strings.requiresDeviceOwner) },
            text = {
                Text(
                    if (hebrew) {
                        "הפעולה דורשת הרשאת Device Owner. אפשר להפעיל בקרות רגילות בלי ADB, אך Android אינו מאפשר לקבל הרשאת בעל מכשיר מתוך האפליקציה."
                    } else {
                        "This action requires Device Owner privileges. Standard controls can be enabled without ADB, but Android does not allow an app to grant itself Device Owner."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = { showOwnerWarning = false }) { Text(strings.close) }
            },
        )
    }
}

internal fun requireUserAppForRestriction(context: Context, packageName: String) {
    // Hidden by Device Owner counts as uninstalled for the user;
    // MATCH_UNINSTALLED_PACKAGES still identifies it without unhiding.
    val info = context.packageManager.getApplicationInfo(
        packageName,
        PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES,
    )
    check(info.flags and ApplicationInfo.FLAG_SYSTEM == 0) { "System apps cannot be disabled or blocked." }
}

/**
 * Essential system apps cannot be blocked at all: hide, suspend and
 * disable all refuse them (see [isEssentialPackage]). Callers gate only
 * applying a block, never releasing one, so a legacy block on an
 * essential app can always be undone from the same screen. The dedicated
 * Play Store switches are a separate existing feature and do not use
 * this generic gate.
 */
internal fun requireNonessentialApp(context: Context, packageName: String) {
    if (isEssentialPackage(context, packageName)) {
        throw IllegalStateException(
            if ((context.applicationContext as ManulApplication).securePreferences.getBoolean("hebrew", true)) {
                "לא ניתן לחסום אפליקציית מערכת חיונית."
            } else {
                "Essential system apps cannot be blocked."
            },
        )
    }
    // A hidden/disabled app must still classify, without unhiding it.
    context.packageManager.getApplicationInfo(
        packageName,
        PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES,
    )
}

@Composable
private fun HorizontalAppSwitch(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = manulSwitchColors(),
        )
    }
}

@Composable
private fun StatusBadge(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(text, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
    }
}


/**
 * Disable/enable an app the Device Owner way: a dedicated suspension
 * source. PackageManager.setApplicationEnabledSetting needs
 * CHANGE_COMPONENT_ENABLED_STATE, which Manul does not hold, so Android
 * rejected it with "Attempt to change component state" (seen on
 * Facebook). Suspension is reversible, works for system communication
 * apps too, and releasing it restores exactly the previous state
 * because other sources keep their own sets.
 */
internal fun setManulAppDisabled(context: Context, packageName: String, disabled: Boolean) {
    val preferences = (context.applicationContext as ManulApplication).securePreferences
    if (disabled) requireNonessentialApp(context, packageName)
    val current = PolicyEnforcementManager.sourcePackages(preferences, RestrictionSource.DISABLED)
    if (disabled) {
        rememberOriginalIfAbsent(
            preferences, packageName, "disabled",
            (packageName in current).toString(),
        )
    }
    if (disabled) {
        PolicyEnforcementManager.setSourcePackages(
            context, RestrictionSource.DISABLED, current + packageName,
        )
    } else {
        // Enabling must fully restore: clear every Manul source that
        // could keep the app grey/suspended, not only DISABLED.
        PolicyEnforcementManager.clearPackageFromAllSources(context, packageName)
        runCatching {
            context.packageManager.setApplicationEnabledSetting(
                packageName, AndroidPackageManager.COMPONENT_ENABLED_STATE_DEFAULT, 0,
            )
        }
    }
    val applied = packageName in
        PolicyEnforcementManager.sourcePackages(preferences, RestrictionSource.DISABLED)
    check(applied == disabled) { "Android rejected disabling $packageName." }
    // Some protected packages (Google Play on OEM builds) refuse
    // suspension. Hiding is the Device Owner fallback that really
    // disables launch; it is recorded under its own source so enabling
    // restores exactly what disable hid, nothing else.
    val actuallySuspended = runCatching {
        context.packageManager.isPackageSuspended(packageName)
    }.getOrDefault(false)
    if (disabled && !actuallySuspended) {
        setManulApplicationHidden(
            context, packageName, hidden = true,
            label = packageName, source = HiddenAppSources.DISABLED,
        )
    }
    if (!disabled) {
        runCatching {
            setManulApplicationHidden(
                context, packageName, hidden = false,
                label = packageName, source = HiddenAppSources.DISABLED,
            )
        }
    }
    AppStateMemory.setDisabled(
        preferences, packageName, disabled, !disabled,
        runCatching { context.packageManager.getApplicationEnabledSetting(packageName) }
            .getOrDefault(AndroidPackageManager.COMPONENT_ENABLED_STATE_DEFAULT),
    )
    if (!disabled) {
        AppStateMemory.clearOriginalValue(preferences, packageName, "disabled")
        check(!runCatching { context.packageManager.isPackageSuspended(packageName) }.getOrDefault(false)) {
            "האפליקציה עדיין מושעית (אפורה) אחרי הפעלה."
        }
    }
}

private suspend fun loadManagedApps(
    context: Context,
    dpm: DevicePolicyManager,
    adminComponent: ComponentName,
    owner: Boolean,
): List<ManagedApp> = coroutineScope {
    val packageManager = context.packageManager
    val disabledSourcePackages = PolicyEnforcementManager.sourcePackages(
        (context.applicationContext as ManulApplication).securePreferences,
        RestrictionSource.DISABLED,
    )
    val hiddenRecords = manulHiddenAppRecords(context)
    val hiddenPackages = hiddenRecords.mapTo(mutableSetOf()) { it.packageName }
    val launchablePackages = packageManager.queryIntentActivities(
        android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER),
        PackageManager.MATCH_ALL,
    ).mapTo(mutableSetOf()) { it.activityInfo.packageName }
    // A hidden app may be absent from the launcher query on some
    // Android versions; it must still appear in Manul's own catalog
    // (default Launcher filter included), marked hidden, so it can
    // be unhidden from the same screen that hid it.
    launchablePackages += hiddenPackages
    // MATCH_ALL keeps Device-Owner-hidden packages in Manul's own recovery list.
    // Hidden apps must remain discoverable here so the user can unhide them.
    val installed = packageManager.getInstalledApplications(
        PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES,
    )
    val installedApps = installed.chunked(((installed.size + 7) / 8).coerceAtLeast(1))
        .map { chunk ->
            async(Dispatchers.IO) {
                chunk.mapNotNull { info ->
                    try {
                        val packageName = info.packageName
                        val suspended = packageManager.isPackageSuspended(packageName)
                        // isUninstallBlocked reports false for a package
                        // hidden from the caller, so Manul's remembered
                        // state keeps the switch truthful while hidden.
                        val rememberedBlocked = AppStateMemory.read(
                            (context.applicationContext as ManulApplication).securePreferences,
                            packageName,
                        )?.uninstallBlocked == true
                        val uninstallBlocked = rememberedBlocked ||
                            (owner && dpm.isUninstallBlocked(adminComponent, packageName))
                        val hidden = packageName in hiddenPackages
                        val enabledSetting = packageManager.getApplicationEnabledSetting(packageName)
                        // A hidden app may also carry Manul's extra
                        // disabled layer (keeps it out of the phone
                        // Settings list); that alone does not make it
                        // a Disabled-category app.
                        val hiddenLayerOnly = hidden && hiddenRecords.any {
                            it.packageName == packageName && it.settingsDisableApplied
                        } && packageName !in disabledSourcePackages
                        val disabled = !hiddenLayerOnly && (
                            packageName in disabledSourcePackages || !info.enabled ||
                                enabledSetting == AndroidPackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                                enabledSetting == AndroidPackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
                                enabledSetting == AndroidPackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
                            )
                        ManagedApp(
                            packageName = packageName,
                            label = packageManager.getApplicationLabel(info).toString(),
                            system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                            userInstalled = info.flags and ApplicationInfo.FLAG_SYSTEM == 0 ||
                                info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
                            launcher = packageName in launchablePackages,
                            suspended = suspended,
                            uninstallBlocked = uninstallBlocked,
                            hidden = hidden,
                            disabled = disabled,
                        )
                    } catch (error: PackageManager.NameNotFoundException) {
                        android.util.Log.i("AppCatalog", "Package disappeared during scan: ${info.packageName}")
                        null
                    } catch (error: IllegalArgumentException) {
                        android.util.Log.w("AppCatalog", "Could not read package: ${info.packageName}", error)
                        null
                    }
                }
            }
        }
        .awaitAll()
        .flatten()
    val syntheticHidden = hiddenRecords
        .filter { record -> installedApps.none { it.packageName == record.packageName } }
        .map { record ->
            ManagedApp(
                packageName = record.packageName,
                label = record.label,
                system = false,
                userInstalled = true,
                launcher = true,
                suspended = null,
                uninstallBlocked = AppStateMemory.read(
                    (context.applicationContext as ManulApplication).securePreferences,
                    record.packageName,
                )?.uninstallBlocked ?: false,
                hidden = true,
                disabled = false,
            )
        }
    (installedApps + syntheticHidden)
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}

private data class CatalogLanguage(
    val back: String,
    val title: String,
    val subtitle: String,
    val adminActive: String,
    val adminInactive: String,
    val adminInfo: String,
    val installApk: String,
    val installing: String,
    val search: String,
    val all: String,
    val user: String,
    val system: String,
    val launcher: String,
    val protected: String,
    val suspended: String,
    val uninstallBlocked: String,
    val noRestrictions: String,
    val suspend: String,
    val blockUninstall: String,
    val hideApp: String,
    val requiresDeviceOwner: String,
    val close: String,
    val actionFailed: String,
    val refreshFailed: String,
    val statusUnavailable: String,
    val updated: String,
    val rejected: (String) -> String,
    val count: (Int) -> String,
    val activeCount: (Int) -> String,
    val protectedCount: (Int) -> String,
)

private object CatalogStrings {
    val english = CatalogLanguage(
        back = "Back",
        title = "App catalog",
        subtitle = "Installed apps and their current management status.",
        adminActive = "Device Owner active",
        adminInactive = "Management controls unavailable",
        adminInfo = "Hiding, suspending, and uninstall protection require Manul to be Device Owner. These controls are per-app and visibly reflected below.",
        installApk = "Choose APK to install",
        installing = "Starting system installer…",
        search = "Search apps or package names",
        all = "All apps",
        user = "User apps",
        system = "System apps",
        launcher = "Launcher",
        protected = "Protected",
        suspended = "Suspended",
        uninstallBlocked = "Uninstall blocked",
        noRestrictions = "No restrictions",
        suspend = "Suspend app (focus / screen-time)",
        blockUninstall = "Block system app uninstall",
        hideApp = "Hide app",
        requiresDeviceOwner = "Requires Device Owner",
        close = "Close",
        actionFailed = "Android rejected the app management request.",
        refreshFailed = "Could not refresh the installed app catalog.",
        statusUnavailable = "Status unavailable",
        updated = "Management status updated.",
        rejected = { "Android did not suspend: $it" },
        count = { "$it apps" },
        activeCount = { "$it active app restrictions" },
        protectedCount = { "$it protected apps" },
    )
    val hebrew = CatalogLanguage(
        back = "חזרה",
        title = "קטלוג אפליקציות",
        subtitle = "אפליקציות מותקנות ומצב הניהול הנוכחי שלהן.",
        adminActive = "בעל מכשיר פעיל",
        adminInactive = "בקרות הניהול אינן זמינות",
        adminInfo = "הסתרה, השהיה והגנת הסרה דורשות הגדרת מנעול כבעל המכשיר. ההגבלות הן לכל אפליקציה ומוצגות בבירור.",
        installApk = "בחירת APK להתקנה",
        installing = "מפעיל את מתקין המערכת…",
        search = "חיפוש אפליקציה או שם חבילה",
        all = "הכל",
        user = "מותקנות",
        system = "מערכת",
        launcher = "מסך הבית",
        protected = "מוגנות",
        hideApp = "הסתרת אפליקציה",
        suspended = "מושהית",
        uninstallBlocked = "הסרה חסומה",
        noRestrictions = "ללא הגבלות",
        suspend = "השהיית אפליקציה (מיקוד / זמן מסך)",
        blockUninstall = "חסימת הסרת אפליקציית מערכת",
        requiresDeviceOwner = "דורש Device Owner",
        close = "סגירה",
        actionFailed = "Android דחה את בקשת ניהול האפליקציה.",
        refreshFailed = "לא ניתן לרענן את קטלוג האפליקציות.",
        statusUnavailable = "המצב אינו זמין",
        updated = "מצב הניהול עודכן.",
        rejected = { "Android לא השהה: $it" },
        count = { "$it אפליקציות" },
        activeCount = { "$it הגבלות פעילות" },
        protectedCount = { "$it אפליקציות מוגנות" },
    )
}

@Composable
fun NetFreeCertificateScreen(
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var network by remember { mutableStateOf<NetFreeNetworkStatus?>(null) }
    var certificate by remember { mutableStateOf<InstalledNetFreeCertificate?>(null) }
    var certificates by remember { mutableStateOf<List<InstalledNetFreeCertificate>>(emptyList()) }
    var confirmRemove by remember { mutableStateOf(false) }
    var certificateChecked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshJob by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    var pendingCertificates by remember { mutableStateOf<List<NetFreeCertificate>>(emptyList()) }
    // Manual (non-owner) installs go through Android's installer one
    // certificate at a time; this queue holds the ones still waiting.
    var manualInstallQueue by remember { mutableStateOf<List<NetFreeCertificate>>(emptyList()) }
    var manualInstallTotal by remember { mutableStateOf(0) }
    // Next certificate to hand to Android's installer. The result callback
    // cannot reference keyChainLauncher itself (it is still being
    // initialized there), so it stages the certificate here and the
    // LaunchedEffect below launches it.
    var nextManualInstall by remember { mutableStateOf<NetFreeCertificate?>(null) }
    var refreshGeneration by remember { mutableStateOf(0L) }
    // Live tunnel state: the shield text must follow the real VPN
    // service, never a hardcoded "not active".
    val vpnStatus by ManulVpnService.status.collectAsStateWithLifecycle()
    // installCaCert/uninstallCaCert work for Device Owner and Profile Owner.
    // Deliberately not remembered: ownership can be granted while this screen
    // is open, and a stale false would send the user to manual Settings
    // removal/installation instead of the automatic sequential flow.
    val canManageCertificates =
        devicePolicyManager.isDeviceOwnerApp(context.packageName) ||
            devicePolicyManager.isProfileOwnerApp(context.packageName)
    val strings = if (hebrew) CertificateStrings.hebrew else CertificateStrings.english
    fun removedCertificatesText(count: Int): String = when {
        hebrew && count == 1 -> "הוסרה תעודה אחת"
        hebrew -> "הוסרו $count תעודות"
        count == 1 -> "Removed 1 certificate"
        else -> "Removed $count certificates"
    }
    fun refreshStatus() {
        refreshJob?.cancel()
        val myGeneration = ++refreshGeneration
        refreshJob = scope.launch {
            refreshing = true
            try {
                val freshNetwork = withContext(Dispatchers.IO) {
                    NetFreeCertificateManager.checkNetworkStatus()
                }
                val freshCertificates = withContext(Dispatchers.IO) {
                    NetFreeCertificateManager.installedCertificates()
                }
                // A superseded refresh (network callback + resume can
                // race) must never overwrite newer state.
                if (myGeneration != refreshGeneration) return@launch
                network = freshNetwork
                certificates = freshCertificates
                certificate = freshCertificates.firstOrNull { it.currentlyValid }
                    ?: freshCertificates.firstOrNull()
                certificateChecked = true
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                if (myGeneration == refreshGeneration) {
                    status = friendlyNetFreeError(error, hebrew, strings.checkFailed)
                    if (network == null) network = NetFreeNetworkStatus(false, status)
                }
            } finally {
                if (isActive && myGeneration == refreshGeneration) refreshing = false
            }
        }
    }
    val keyChainLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        // Report the installer's real result: opened != installed, and
        // a cancelled installer must not read as success. The refresh
        // then shows whether a valid certificate is actually present.
        // With several certificates, launch the next one in the queue;
        // a cancellation stops the queue instead of nagging per cert.
        val remaining = manualInstallQueue
        if (result.resultCode == android.app.Activity.RESULT_OK && remaining.isNotEmpty()) {
            manualInstallQueue = remaining.drop(1)
            status = if (hebrew) {
                "מתקין תעודה ${manualInstallTotal - remaining.size + 1} מתוך $manualInstallTotal במתקין של Android…"
            } else {
                "Installing certificate ${manualInstallTotal - remaining.size + 1} of $manualInstallTotal in Android's installer…"
            }
            nextManualInstall = remaining.first()
        } else {
            if (result.resultCode != android.app.Activity.RESULT_OK) {
                manualInstallQueue = emptyList()
            }
            status = when (result.resultCode) {
                android.app.Activity.RESULT_OK ->
                    if (hebrew) {
                        "מתקין התעודות הסתיים. בודק אם התעודות מותקנות ותקפות…"
                    } else {
                        "Certificate installer finished. Checking whether the certificates are installed and valid…"
                    }
                android.app.Activity.RESULT_CANCELED ->
                    if (hebrew) {
                        "התקנת התעודה בוטלה במתקין של Android."
                    } else {
                        "Certificate installation was cancelled in Android's installer."
                    }
                else -> strings.installIntentOpened
            }
        }
        refreshStatus()
    }
    LaunchedEffect(nextManualInstall) {
        val certificate = nextManualInstall ?: return@LaunchedEffect
        nextManualInstall = null
        keyChainLauncher.launch(
            NetFreeCertificateManager.createInstallIntent(certificate),
        )
    }
    fun downloadAndContinue() {
        if (busy) return
        busy = true
        status = strings.downloading
        scope.launch {
            try {
                val downloaded = withContext(Dispatchers.IO) {
                    NetFreeCertificateManager.downloadCertificates()
                }
                pendingCertificates = downloaded
            } catch (error: Exception) {
                status = friendlyNetFreeError(error, hebrew, strings.downloadFailed)
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { refreshStatus() }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshStatus()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(context) {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch { refreshStatus() }
            }

            override fun onLost(network: Network) {
                scope.launch { refreshStatus() }
            }
        }
        val registered = try {
            manager.registerDefaultNetworkCallback(callback)
            true
        } catch (error: SecurityException) {
            status = if (hebrew) "אין הרשאה לנטר שינויי רשת." else "Network monitoring permission denied."
            false
        } catch (error: RuntimeException) {
            status = if (hebrew) "לא ניתן לנטר שינויי רשת כרגע." else "Could not monitor network changes."
            false
        }
        onDispose { if (registered) manager.unregisterNetworkCallback(callback) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = onBack) { Text(strings.back) }
            Text(strings.title, style = MaterialTheme.typography.titleLarge)
        }
        Text(strings.subtitle, style = MaterialTheme.typography.bodyMedium)
        Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.networkTitle, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(
                    when (network?.connected) {
                        true -> strings.connected
                        false -> strings.notConnected
                        null -> if (network == null) strings.checking else strings.unknown
                    },
                    color = when (network?.connected) {
                        true -> ManulPalette.success
                        false -> ManulPalette.warning
                        null -> MaterialTheme.colorScheme.onSurface
                    },
                )
                network?.detail?.let { Text(friendlyNetFreeDetail(it, hebrew), style = MaterialTheme.typography.bodySmall) }
                network?.provider?.let { Text("${if (hebrew) "ספק" else "Provider"}: $it") }
                network?.sector?.let { Text("${if (hebrew) "מגזר" else "Sector"}: $it") }
                Text(
                    when (vpnStatus.state) {
                        ManulVpnRunState.RUNNING_SPLIT, ManulVpnRunState.RUNNING_FULL ->
                            if (hebrew) {
                                "מגן VPN: פעיל — המנהרה רצה והסינון חוסם תעבורה."
                            } else {
                                "VPN shield: active — the tunnel is running and filtering blocks traffic."
                            }
                        ManulVpnRunState.STARTING ->
                            if (hebrew) "מגן VPN: מופעל כרגע…" else "VPN shield: starting…"
                        ManulVpnRunState.DOWNGRADED_SPLIT ->
                            if (hebrew) {
                                "מגן VPN: פעיל במצב מופחת (split). חלק מההגנה אינו מלא."
                            } else {
                                "VPN shield: running downgraded (split). Protection is not full."
                            }
                        ManulVpnRunState.FAILED, ManulVpnRunState.REVOKED ->
                            if (hebrew) {
                                "מגן VPN: נכשל/בוטל — הסינון אינו חוסם תעבורה כרגע."
                            } else {
                                "VPN shield: failed/revoked — filtering is not blocking traffic right now."
                            }
                        ManulVpnRunState.OFF ->
                            if (hebrew) {
                                "מגן VPN: אינו פעיל כרגע. הוא יופעל כשה־VPN המקומי דלוק במסך הסינון; בלי זה הסינון לא חוסם תעבורה."
                            } else {
                                "VPN shield: not active. Enable the local VPN in filtering settings to block traffic."
                            }
                    },
                )
                vpnStatus.detail.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.certificateTitle, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(
                    when {
                        !certificateChecked -> strings.checking
                        certificate == null -> strings.notInstalled
                        certificate?.currentlyValid == true -> strings.installed
                        else -> if (hebrew) "זוהתה תעודה שפג תוקפה או שטרם נכנסה לתוקף" else "A matching certificate is expired or not yet valid"
                    },
                )
                certificate?.let {
                    Text("SHA-256: ${it.sha256}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "${if (hebrew) "תוקף עד" else "Expires"}: ${java.text.DateFormat.getDateInstance().format(it.expiresAt)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        if (hebrew) "יש לאמת את טביעת האצבע מול מקור מהימן." else "Verify the fingerprint against a trusted source.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(strings.certificateInfo, style = MaterialTheme.typography.bodySmall)
                if (certificateChecked) {
                    Text(if (hebrew) "תעודות NetFree:" else "NetFree certificates:", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Text(
                        if (hebrew) {
                            "מותקנות ${certificates.size} תעודות. עדכון מוריד ומתקין את כל 10 התעודות האחידות של נטפרי: 5 חדשות (X2) ו־5 ללקוחות RL שטרם עברו לגרסה החדשה."
                        } else {
                            "${certificates.size} certificates installed. An update downloads and installs all 10 NetFree united certificates: 5 new (X2) and 5 for RL customers not yet on the new version."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (certificates.isEmpty()) {
                        Text(if (hebrew) "✗ תעודת NetFree — לא מותקנת" else "✗ NetFree certificate — not installed")
                    } else {
                        certificates.forEach { cert ->
                            Text(
                                (if (cert.currentlyValid) "✓ " else "✗ ") +
                                    (if (hebrew) "תעודת NetFree — " else "NetFree certificate — ") +
                                    if (cert.currentlyValid) (if (hebrew) "מותקנת ותקפה" else "installed and valid")
                                    else (if (hebrew) "מותקנת אך פג תוקפה" else "installed but expired"),
                            )
                            Text(
                                if (cert.userInstalled) {
                                    if (hebrew) "מקור: אישורי משתמש (ניתן להסרה)" else "Source: user credentials (removable)"
                                } else {
                                    if (hebrew) "מקור: מאגר מערכת (לא ניתן להסרה ממנעול)" else "Source: system store (not removable by Manul)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text("SHA-256: ${cert.sha256}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        Button(
            onClick = { downloadAndContinue() },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (busy) strings.working else if (hebrew) "עדכן תעודות" else "Update certificates") }
        Button(
            onClick = { confirmRemove = true },
            enabled = !busy && certificates.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (hebrew) "הסר תעודות" else "Remove certificates") }
        Button(onClick = ::refreshStatus, enabled = !refreshing && !busy, modifier = Modifier.fillMaxWidth()) {
            if (refreshing) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text(strings.refresh)
        }
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirmRemove = false },
            title = { Text(if (hebrew) "הסרת תעודות NetFree" else "Remove NetFree certificates") },
            text = {
                Text(
                    if (canManageCertificates) {
                        if (hebrew) "להסיר את כל תעודות NetFree המותקנות? הן יוסרו אוטומטית אחת אחרי השנייה. סינון NetFree עלול להפסיק לעבוד." else "Remove all installed NetFree certificates? They will be removed automatically, one after another. NetFree filtering may stop working."
                    } else {
                        if (hebrew) "מנעול אינו Device Owner או Profile Owner, לכן Android לא מאפשר הסרה אוטומטית. ההסרה נעשית ידנית בהגדרות האבטחה של Android: אישורי משתמש ← NetFree ← הסר, לכל תעודה. בחזרה למסך הזה הרשימה תתעדכן אוטומטית." else "Manul is not Device Owner or Profile Owner, so Android does not allow automatic removal. Remove each certificate manually in Android security settings: user credentials, NetFree, remove. This list refreshes automatically when you return."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (busy) return@TextButton
                    confirmRemove = false
                    if (!canManageCertificates) {
                        try {
                            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))
                        } catch (error: Exception) {
                            status = friendlyNetFreeError(error, hebrew, strings.checkFailed)
                        }
                    } else {
                        // Automatic sequential removal: fresh scan, remove one,
                        // verify, next one, until none are left. A failure on
                        // one certificate does not stop the rest.
                        busy = true
                        status = if (hebrew) "מסיר תעודות אחת אחרי השנייה…" else "Removing certificates one after another…"
                        scope.launch {
                            try {
                                val result = NetFreeCertificateManager
                                    .removeInstalledCertificatesSequentially(
                                        devicePolicyManager = devicePolicyManager,
                                        adminComponent = adminComponent,
                                    ) { current, total ->
                                        status = if (hebrew) {
                                            "מסיר תעודה $current מתוך $total…"
                                        } else {
                                            "Removing certificate $current of $total…"
                                        }
                                    }
                                status = when {
                                    result.remainingUserCertificates == 0 &&
                                        result.remainingSystemCertificates == 0 ->
                                        removedCertificatesText(result.removed) +
                                            if (hebrew) ". לא נשארו תעודות NetFree." else ". No NetFree certificates remain."
                                    result.remainingUserCertificates == 0 ->
                                        removedCertificatesText(result.removed) +
                                            if (hebrew) {
                                                ". נשארה תעודת NetFree במאגר המערכת, שאי אפשר להסיר מהאפליקציה."
                                            } else {
                                                ". A NetFree certificate remains in the system store, which no app can remove."
                                            }
                                    result.removed > 0 ->
                                        removedCertificatesText(result.removed) +
                                            if (hebrew) {
                                                ", אך ${result.remainingUserCertificates} עדיין מותקנות ו־Android לא הסיר אותן."
                                            } else {
                                                ", but ${result.remainingUserCertificates} are still installed and Android did not remove them."
                                            }
                                    else ->
                                        if (hebrew) "Android לא הסיר את התעודות." else "Android did not remove the certificates."
                                }
                                refreshStatus()
                            } catch (error: kotlinx.coroutines.CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                status = friendlyNetFreeError(error, hebrew, strings.checkFailed)
                            } finally {
                                busy = false
                            }
                        }
                    }
                }) { Text(if (hebrew) "הסר" else "Remove") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text(strings.cancel) }
            },
        )
    }

    if (pendingCertificates.isNotEmpty()) { val pending = pendingCertificates
        AlertDialog(
            onDismissRequest = { if (!busy) pendingCertificates = emptyList() },
            title = { Text(strings.confirmTitle) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(strings.confirmBody)
                    Text(
                        if (canManageCertificates) {
                            if (hebrew) {
                                "${pending.size} התעודות החדשות יותקנו ויאומתו תחילה אחת אחרי השנייה, ואז התעודות הישנות יוסרו אוטומטית אחת אחרי השנייה."
                            } else {
                                "The ${pending.size} new certificates are installed and verified first, one after another, then the old certificates are removed automatically, one after another."
                            }
                        } else if (hebrew) {
                            "בלי Device Owner או Profile Owner, Android דורש אישור ידני במתקין התעודות, והתעודות הישנות לא יוסרו אוטומטית."
                        } else {
                            "Without Device Owner or Profile Owner, Android requires manual confirmation in the certificate installer, and old certificates are not removed automatically."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    pending.forEach { certificate ->
                        Text(certificate.subject, style = MaterialTheme.typography.bodySmall)
                        Text("SHA-256: ${certificate.sha256}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (busy) return@TextButton
                        pendingCertificates = emptyList()
                        if (!canManageCertificates) {
                            manualInstallTotal = pending.size
                            manualInstallQueue = pending.drop(1)
                            keyChainLauncher.launch(NetFreeCertificateManager.createInstallIntent(pending.first()))
                            status = strings.installIntentOpened
                            return@TextButton
                        }
                        // Automatic sequential update: install and verify the
                        // new certificate first, then remove the old ones one
                        // after another. If installation is not verified, the
                        // old certificates stay, so filtering keeps working.
                        busy = true
                        status = if (hebrew) "מתקין את התעודה החדשה…" else "Installing the new certificate…"
                        scope.launch {
                            try {
                                val result = NetFreeCertificateManager
                                    .installCertificatesSequentially(
                                        devicePolicyManager = devicePolicyManager,
                                        adminComponent = adminComponent,
                                        certificates = pending,
                                    ) { step, totalSteps ->
                                        status = when {
                                            step <= pending.size ->
                                                if (hebrew) {
                                                    "מתקין תעודה חדשה $step מתוך ${pending.size}…"
                                                } else {
                                                    "Installing new certificate $step of ${pending.size}…"
                                                }
                                            hebrew ->
                                                "התעודות החדשות מותקנות. מסיר תעודה ישנה ${step - pending.size} מתוך ${totalSteps - pending.size}…"
                                            else ->
                                                "New certificates installed. Removing old certificate ${step - pending.size} of ${totalSteps - pending.size}…"
                                        }
                                    }
                                status = when {
                                    !result.installed ->
                                        strings.installFailed +
                                            if (hebrew) " התעודות הישנות לא הוסרו." else " Old certificates were not removed."
                                    result.remainingOldUserCertificates > 0 ->
                                        (if (hebrew) "התעודה החדשה מותקנת. " else "New certificate installed. ") +
                                            removedCertificatesText(result.removedOldCertificates) +
                                            if (hebrew) {
                                                ", אך ${result.remainingOldUserCertificates} תעודות ישנות עדיין מותקנות."
                                            } else {
                                                ", but ${result.remainingOldUserCertificates} old certificates are still installed."
                                            }
                                    result.removedOldCertificates > 0 ->
                                        (if (hebrew) "התעודה החדשה מותקנת. " else "New certificate installed. ") +
                                            removedCertificatesText(result.removedOldCertificates) + "."
                                    else -> strings.installed
                                }
                                refreshStatus()
                            } catch (error: kotlinx.coroutines.CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                status = friendlyNetFreeError(error, hebrew, strings.installFailed)
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(strings.confirmInstall) }
            },
            dismissButton = {
                TextButton(onClick = { pendingCertificates = emptyList() }) { Text(strings.cancel) }
            },
        )
    }
}

private fun friendlyNetFreeError(error: Exception, hebrew: Boolean, fallback: String): String {
    val raw = (error.localizedMessage ?: "").lowercase()
    return when {
        "ssl" in raw || "certificate" in raw || "tls" in raw ->
            if (hebrew) "החיבור המאובטח ל־NetFree נכשל. בדקו שהרשת היא רשת NetFree ונסו שוב." else "Secure connection to NetFree failed. Check the network and try again."
        "timeout" in raw || "timed out" in raw ->
            if (hebrew) "החיבור ל־NetFree ארך זמן רב מדי. נסו שוב." else "Connection to NetFree timed out. Try again."
        "unable to resolve host" in raw || "no address" in raw ->
            if (hebrew) "אין חיבור לאינטרנט או שהרשת אינה NetFree." else "No internet connection, or this is not a NetFree network."
        else -> fallback
    }
}

private fun friendlyNetFreeDetail(detail: String, hebrew: Boolean): String {
    val raw = detail.lowercase()
    return when {
        "ssl" in raw || "tls" in raw || "read error" in raw ->
            if (hebrew) "החיבור המאובטח ל־NetFree נכשל — ייתכן שהרשת הנוכחית אינה רשת NetFree." else "Secure connection to NetFree failed — this may not be a NetFree network."
        detail.startsWith("HTTP") ->
            if (hebrew) "שרת NetFree החזיר שגיאה. נסו שוב מאוחר יותר." else "NetFree server returned an error. Try again later."
        "did not identify" in raw ->
            if (hebrew) "הרשת הנוכחית לא זוהתה כרשת NetFree." else detail
        else -> if (hebrew) "לא ניתן לאמת את רשת NetFree כרגע." else detail
    }
}

private data class CertificateLanguage(
    val back: String,
    val title: String,
    val subtitle: String,
    val networkTitle: String,
    val connected: String,
    val notConnected: String,
    val checking: String,
    val unknown: String,
    val certificateTitle: String,
    val installed: String,
    val notInstalled: String,
    val certificateInfo: String,
    val downloadInstall: String,
    val working: String,
    val downloading: String,
    val refresh: String,
    val installIntentOpened: String,
    val confirmTitle: String,
    val confirmBody: String,
    val confirmInstall: String,
    val cancel: String,
    val dpmRejected: String,
    val installFailed: String,
    val downloadFailed: String,
    val checkFailed: String,
)

private object CertificateStrings {
    val english = CertificateLanguage(
        back = "Back",
        title = "NetFree certificate",
        subtitle = "Check network and Android trust status. No certificate is installed until you choose the install action.",
        networkTitle = "NetFree network",
        connected = "NetFree network detected",
        notConnected = "NetFree network not detected",
        checking = "Checking…",
        unknown = "Status unavailable",
        certificateTitle = "Android CA store",
        installed = "A NetFree CA certificate is installed",
        notInstalled = "No NetFree CA certificate was detected",
        certificateInfo = "The certificate is fetched only over HTTPS. Review its subject and SHA-256 fingerprint before installation.",
        downloadInstall = "Install certificate now",
        working = "Working…",
        downloading = "Downloading and validating the NetFree certificate…",
        refresh = "Refresh status",
        installIntentOpened = "Android's certificate installer was opened. Complete or cancel it there.",
        confirmTitle = "Install NetFree CA?",
        confirmBody = "This adds a trusted certificate to Android. Continue only if you intend to trust NetFree HTTPS inspection on this managed device.",
        confirmInstall = "Install certificate",
        cancel = "Cancel",
        dpmRejected = "Android did not accept the CA certificate.",
        installFailed = "Certificate installation failed.",
        downloadFailed = "Certificate download failed.",
        checkFailed = "Could not read certificate status.",
    )
    val hebrew = CertificateLanguage(
        back = "חזרה",
        title = "תעודת NetFree",
        subtitle = "בדיקת הרשת ומצב האמון ב-Android. התעודה לא תותקן ללא בחירת פעולת התקנה.",
        networkTitle = "רשת NetFree",
        connected = "זוהה חיבור לרשת NetFree",
        notConnected = "לא זוהה חיבור לרשת NetFree",
        checking = "בודק…",
        unknown = "המצב אינו זמין",
        certificateTitle = "מאגר תעודות CA של Android",
        installed = "זוהתה תעודת NetFree מותקנת",
        notInstalled = "לא זוהתה תעודת NetFree",
        certificateInfo = "התעודה תורד באמצעות HTTPS בלבד. בדקו את השם ואת טביעת האצבע SHA-256 לפני ההתקנה.",
        downloadInstall = "התקן תעודה עכשיו",
        working = "פועל…",
        downloading = "מוריד ומאמת את תעודת NetFree…",
        refresh = "רענן בדיקה",
        installIntentOpened = "מתקין התעודות של Android נפתח. יש להשלים או לבטל בו.",
        confirmTitle = "להתקין תעודת NetFree?",
        confirmBody = "הפעולה מוסיפה תעודה מהימנה ל-Android. המשיכו רק אם בכוונתכם לאפשר בדיקת HTTPS של NetFree במכשיר מנוהל זה.",
        confirmInstall = "התקנת תעודה",
        cancel = "ביטול",
        dpmRejected = "Android לא קיבל את תעודת ה-CA.",
        installFailed = "התקנת התעודה נכשלה.",
        downloadFailed = "הורדת התעודה נכשלה.",
        checkFailed = "לא ניתן לקרוא את מצב התעודה.",
    )
}
