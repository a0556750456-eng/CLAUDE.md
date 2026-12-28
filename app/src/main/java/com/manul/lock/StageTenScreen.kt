@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.manul.lock

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField as MaterialOutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import com.manul.lock.security.PasswordManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.exp
import kotlin.math.ln

/** One place inside a location-zone editor (several can be added). */
private data class ZonePlaceDraft(
    val id: String = UUID.randomUUID().toString(),
    val latitude: Double = 31.7767,
    val longitude: Double = 35.2345,
    val radiusMeters: Float = 500f,
    val label: String = "",
    val locationChosen: Boolean = false,
)

@Composable
internal fun StageTenScreen(
    app: ManulApplication,
    hebrew: Boolean,
    onBack: () -> Unit,
    quotaOnly: Boolean = false,
) {
    // Inherit the caller's theme (Dark/Light + RTL) instead of forcing
    // Dark: this screen is only shown inside MainActivity's theme.
    StageTenContent(app, hebrew, onBack, quotaOnly)
}

@Composable
private fun StageTenContent(
    app: ManulApplication,
    hebrew: Boolean,
    onBack: () -> Unit,
    quotaOnly: Boolean,
) {
    val context = LocalContext.current
    val preferences = remember { app.securePreferences }
    val legacyLauncherOptionsVisible = remember(preferences) { preferences.getBoolean(LAUNCHER_MODE_OPTIONS_VISIBLE, true) }
    val consoleModeOptionVisible = remember(preferences) { preferences.getBoolean(CONSOLE_MODE_OPTION_VISIBLE, legacyLauncherOptionsVisible) }
    val multiKioskOptionVisible = remember(preferences) { preferences.getBoolean(MULTI_KIOSK_OPTION_VISIBLE, legacyLauncherOptionsVisible) }
    val singleKioskOptionVisible = remember(preferences) { preferences.getBoolean(SINGLE_KIOSK_OPTION_VISIBLE, legacyLauncherOptionsVisible) }
    val scope = rememberCoroutineScope()
    val schedules by app.database.weeklyScheduleDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val presets by app.database.automationPresetDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val quotas by app.database.dailyQuotaDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val zones by app.database.geofenceZoneDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    // Live clock for every "blocking now / waiting" badge. Badges used
    // to be remembered only on the schedule list, so a screen left open
    // across a start boundary kept saying "waiting" inside the hours.
    var scheduleNow by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        // Battery: badges are minute-resolution, so wake once at each
        // minute boundary instead of recomposing the whole screen
        // every second while it stays open.
        while (true) {
            val nowMillis = System.currentTimeMillis()
            delay(60_000L - (nowMillis % 60_000L) + 50L)
            scheduleNow = Instant.now()
        }
    }
    val activeScheduleIdsUi = remember(schedules, scheduleNow) {
        runCatching {
            resolveWeeklySchedules(
                schedules.mapNotNull { runCatching { it.toWeeklyScheduleRule() }.getOrNull() }
                    .filter { it.enabled && it.days.isNotEmpty() && it.ranges.isNotEmpty() },
                scheduleNow,
                ZoneId.systemDefault(),
            ).activeScheduleIds
        }.getOrDefault(emptySet())
    }
    val scheduleRulesUi = remember(schedules) {
        schedules.mapNotNull { runCatching { it.toWeeklyScheduleRule() }.getOrNull() }
            .filter { it.enabled }
    }
    val scheduleGovernedPackagesUi = remember(scheduleRulesUi) {
        scheduleRulesUi.flatMapTo(mutableSetOf()) { it.packages }
    }
    val scheduleBlockingPackagesUi = remember(scheduleRulesUi, activeScheduleIdsUi) {
        scheduleRulesUi.filter { it.isBlockingNow(it.id in activeScheduleIdsUi) }
            .flatMapTo(mutableSetOf()) { it.packages }
    }
    // "Open only during these hours" inside its window: open now.
    val scheduleOpenPackagesUi = remember(scheduleRulesUi, activeScheduleIdsUi) {
        scheduleRulesUi.filter {
            it.appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE &&
                it.id in activeScheduleIdsUi
        }.flatMapTo(mutableSetOf()) { it.packages }
    }
    val scheduleActivePackagesUi = scheduleBlockingPackagesUi + scheduleOpenPackagesUi
    // Actual in-force zone state, mirroring automation: enabled, in
    // days/hours, place really known. Merely existing must not make a
    // schedule inside its hours read "waiting".
    val zoneStateUi = remember(zones, scheduleNow) {
        val geofenceFailed = preferences.contains(StageTenAutomation.PREF_GEOFENCE_ERROR)
        val geofenceActiveIds = preferences.getStringSet(
            GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet(),
        ).orEmpty()
        val enabledGroups = zones.filter { it.enabled }
            .groupBy { it.effectiveGroupId }.values
        val anyCellOnly = enabledGroups.any { group ->
            preferences.getBoolean(CellZoneManager.enabledKey(group.first().effectiveGroupId), false)
        }
        val currentCells = if (anyCellOnly) {
            runCatching { CellZoneManager.currentCells(context) }.getOrDefault(emptySet())
        } else emptySet()
        val cellActiveIds = if (currentCells.isEmpty()) emptySet() else zones.filter { zone ->
            preferences.getBoolean(CellZoneManager.enabledKey(zone.effectiveGroupId), false) &&
                preferences.getStringSet(CellZoneManager.prefKey(zone.effectiveGroupId), emptySet())
                    .orEmpty().any { it in currentCells }
        }.map { it.id }.toSet()
        val placeActiveIds = geofenceActiveIds + cellActiveIds
        val governed = mutableSetOf<String>()
        val blocking = mutableSetOf<String>()
        val openNow = mutableSetOf<String>()
        enabledGroups.forEach { group ->
            val first = group.first()
            val cellOnly = preferences.getBoolean(
                CellZoneManager.enabledKey(first.effectiveGroupId), false,
            )
            val placeKnown = if (cellOnly) currentCells.isNotEmpty() else !geofenceFailed
            if (!placeKnown || !first.isActiveAt(scheduleNow.atZone(ZoneId.systemDefault()))) {
                return@forEach
            }
            val packages = first.packageNames.parsePackageList()
            governed += packages
            val inside = group.any { it.id in placeActiveIds }
            val blocks = when (first.appPolicy) {
                ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE.name -> !inside
                else -> inside
            }
            if (blocks) blocking += packages
            // "Open only in this zone" while inside: open now.
            if (first.appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE.name && inside) {
                openNow += packages
            }
        }
        Triple(governed, blocking, openNow)
    }
    val zoneGovernedPackagesUi = zoneStateUi.first
    val zoneBlockingPackagesUi = zoneStateUi.second
    val zoneActivePackagesUi = zoneStateUi.second + zoneStateUi.third
    val apps by androidx.compose.runtime.produceState(initialValue = emptyList<LauncherApp>(), context) {
        value = withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            val hiddenRecords = manulHiddenAppRecords(context)
            val hiddenPackages = hiddenRecords.mapTo(mutableSetOf()) { it.packageName }
            val installedApps = context.packageManager.getInstalledApplications(
                android.content.pm.PackageManager.MATCH_ALL or
                    android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES,
            )
                .filter { it.packageName != context.packageName }
                .map {
                    LauncherApp(
                        context.packageManager.getApplicationLabel(it).toString(),
                        it.packageName,
                        it.category,
                        it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0,
                        hidden = it.packageName in hiddenPackages,
                    )
                }
            val syntheticHidden = hiddenRecords
                .filter { record -> installedApps.none { it.packageName == record.packageName } }
                .map { LauncherApp(it.label, it.packageName, 0, false, hidden = true) }
            (installedApps + syntheticHidden)
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
        }
    }
    val title = when {
        quotaOnly && hebrew -> "מכסת זמן לאפליקציות"
        quotaOnly -> "App time quotas"
        hebrew -> "לוחות זמנים"
        else -> "Schedules"
    }
    var status by rememberSaveable { mutableStateOf("") }
    var activePresetId by remember {
        mutableStateOf(preferences.getLong(StageTenAutomation.PREF_ACTIVE_PRESET_ID, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE })
    }
    // Null until actually requested; "weekly" here opened the warning
    // dialog on entry.
    var editingScheduleId by remember { mutableStateOf<Long?>(null) }
    var preservedLegacyPresetId by remember { mutableStateOf<Long?>(null) }
    var editingScheduleEnabled by remember { mutableStateOf(false) }
    var showScheduleEditor by remember { mutableStateOf(false) }
    var expandedScheduleId by remember { mutableStateOf<Long?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var days by remember { mutableStateOf(emptySet<DayOfWeek>()) }
    var ranges by remember { mutableStateOf(listOf("" to "")) }
    var selectedPackages by remember { mutableStateOf(emptySet<String>()) }
    var appPolicy by remember { mutableStateOf(ScheduledAppPolicy.BLOCK_DURING_RANGE) }
    var scheduledAppAction by remember { mutableStateOf(ScheduledAppAction.HIDE) }
    var homeMode by remember { mutableStateOf<ScheduledHomeMode?>(null) }
    // Separate from the restriction list: apps inside the scheduled
    // launcher, or Home apps moving in by themselves (default).
    var launcherPackages by remember { mutableStateOf(emptySet<String>()) }
    var launcherAutoHome by remember { mutableStateOf(true) }
    // Null until a picker button is tapped; "weekly" here opened the
    // app picker on entry.
    var picker by remember { mutableStateOf<String?>(null) }
    var timePickerTarget by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    // Personal-mode restrictions live in the same editor as the weekly
    // schedule; they are stored on the linked preset row (existing data).
    var scheduleRestrictions by remember { mutableStateOf(emptySet<String>()) }
    var quotaName by rememberSaveable { mutableStateOf("") }
    var quotaPackages by rememberSaveable { mutableStateOf("") }
    var quotaMinutes by rememberSaveable { mutableStateOf("90") }
    var quotaHours by rememberSaveable { mutableStateOf("1") }
    var quotaMinutesPart by rememberSaveable { mutableStateOf("30") }
    var showQuotaEditor by remember { mutableStateOf(false) }
    var editingQuotaId by remember { mutableStateOf<Long?>(null) }
    var editingQuotaEnabled by remember { mutableStateOf(false) }
    // Location zones use the exact same add/edit pattern as schedules:
    // "+ Add" opens an editor dialog, several places and several
    // active-hour ranges can be added inside it, and a clear
    // approve/save button is always visible at the bottom.
    var showZoneEditor by remember { mutableStateOf(false) }
    var editingZoneGroupId by remember { mutableStateOf<String?>(null) }
    var editingZoneEnabled by remember { mutableStateOf(false) }
    var zoneName by rememberSaveable { mutableStateOf("") }
    var zonePlaces by remember { mutableStateOf(listOf(ZonePlaceDraft())) }
    var zonePackages by rememberSaveable { mutableStateOf("") }
    var zoneHomeMode by remember { mutableStateOf<String?>(null) }
    var zoneAppPolicy by remember { mutableStateOf(ScheduledAppPolicy.BLOCK_DURING_RANGE) }
    var zoneAppAction by remember { mutableStateOf(ScheduledAppAction.DISABLE) }
    // Optional active hours: off = always, on = clock-wheel ranges.
    var zoneActiveHoursEnabled by rememberSaveable { mutableStateOf(false) }
    var zoneDays by remember { mutableStateOf(DayOfWeek.values().toSet()) }
    var zoneCellOnly by rememberSaveable { mutableStateOf(false) }
    var zoneRanges by remember { mutableStateOf(listOf("22:00" to "07:00")) }
    // Range index + isStart for the active-hours clock wheel.
    var zoneTimePickerTarget by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    var expandedSection by rememberSaveable {
        mutableStateOf<String?>(if (quotaOnly) "quotas" else "weekly")
    }
    // Time vs location priority, at the top of time management.
    // Default: location is stronger.
    var timeLocationPriority by remember {
        mutableStateOf(StageTenAutomation.timeLocationPriority(preferences))
    }
    var usagePermission by remember { mutableStateOf(hasUsageAccess(context)) }
    // Set only by the explicit "Permissions" button in the location-zones
    // section: approving precise location there must continue into the
    // app's Location permission settings (step 2, "Allow all the time"),
    // not stop at a "geofences updated" message. The zone switch leaves
    // this off and keeps its in-place flow.
    var openLocationSettingsAfterGrant by remember { mutableStateOf(false) }
    var awaitingLocationSettingsReturn by remember { mutableStateOf(false) }

    fun hasBackgroundLocation(): Boolean =
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasLocationServices(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            context.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled == true
        } else {
            Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.LOCATION_MODE,
                Settings.Secure.LOCATION_MODE_OFF,
            ) != Settings.Secure.LOCATION_MODE_OFF
        }

    fun refreshGeofences(readyMessage: String) {
        scope.launch {
            try {
                ScheduleBoundaryReceiver.requestForceGeofenceRefresh(context)
                status = readyMessage
            } catch (error: Exception) {
                status = error.localizedMessage ?: "Could not register geofences."
            }
        }
    }

    // Opens this app's Location permission page directly; OEMs without
    // that deep link fall back to app details (Permissions ← Location).
    // Same task on purpose: opening app-details in a new task cancelled
    // the pending Home-app role request.
    fun openLocationPermissionSettings(): Boolean {
        val intents = listOf(
            Intent("android.intent.action.MANAGE_APP_PERMISSION")
                .putExtra(Intent.EXTRA_PACKAGE_NAME, context.packageName)
                .putExtra("android.intent.extra.PERMISSION_GROUP_NAME", Manifest.permission_group.LOCATION),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${context.packageName}")),
        )
        for (intent in intents) {
            try {
                awaitingLocationSettingsReturn = true
                context.startActivity(intent)
                return true
            } catch (ignored: ActivityNotFoundException) {
                awaitingLocationSettingsReturn = false
            } catch (ignored: SecurityException) {
                awaitingLocationSettingsReturn = false
            }
        }
        return false
    }

    fun locationSettingsStatus(): String = if (hasBackgroundLocation()) {
        if (hebrew) "הרשאת המיקום מוכנה — נפתחו הגדרות המיקום לבדיקה או שינוי."
        else "Location permission is ready — Location settings opened to check or change it."
    } else if (hebrew) {
        "בחרו מיקום ← אפשר תמיד, ואז חזרו לכאן."
    } else {
        "Choose Location, Allow all the time, then return here."
    }

    // Returning from Location settings: re-check what was actually
    // granted there and register the enabled zones, instead of leaving
    // the pre-settings status on screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingLocationSettingsReturn) {
                awaitingLocationSettingsReturn = false
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                    hasBackgroundLocation()
                ) {
                    ScheduleBoundaryReceiver.requestForceGeofenceRefresh(context)
                    status = if (hebrew) "ההרשאה מוכנה; בקשת רישום האזורים נשלחה לאימות." else "Permission is ready; geofence registration was submitted for verification."
                } else {
                    status = if (hebrew) {
                        "עדיין חסרה הרשאת מיקום תמיד — האזורים לא יעבדו בלעדיה."
                    } else {
                        "Background location is still missing — zones will not work without it."
                    }
                    ScheduleBoundaryReceiver.requestRefresh(context)
                }
            } else if (event == Lifecycle.Event.ON_RESUME) {
                // Re-check location permissions/services when returning to
                // this screen; a revoked permission must not leave stale locks.
                ScheduleBoundaryReceiver.requestRefresh(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val backgroundLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            refreshGeofences(if (hebrew) "הרשאת המיקום מוכנה." else "Location permission is ready.")
        } else {
            // Android 11+ only grants "Allow all the time" in Settings,
            // so a denied in-app request continues straight there.
            status = locationSettingsStatus()
            if (!openLocationPermissionSettings()) {
                status = if (hebrew) {
                    "פתחו הגדרות ← אפליקציות ← מנעול ← הרשאות ← מיקום ← אפשר תמיד."
                } else {
                    "Open Settings, Apps, Manul, Permissions, Location, Allow all the time."
                }
            }
        }
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val openSettings = openLocationSettingsAfterGrant
        openLocationSettingsAfterGrant = false
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        ) {
            if (openSettings) {
                // Explicit permission setup: approval enters Location
                // settings for step 2 instead of only reporting that
                // the zones were updated.
                status = locationSettingsStatus()
                if (!openLocationPermissionSettings()) {
                    status = if (hebrew) {
                        "פתחו הגדרות ← אפליקציות ← מנעול ← הרשאות ← מיקום ← אפשר תמיד."
                    } else {
                        "Open Settings, Apps, Manul, Permissions, Location, Allow all the time."
                    }
                }
            } else if (!hasBackgroundLocation()) {
                // In-task system request only. Opening app-details in a new
                // task cancelled the pending Home-app role request.
                backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            } else {
                refreshGeofences(if (hebrew) "בקשת רישום אזורי המיקום נשלחה; האימות מתבצע ברקע." else "Geofence registration requested; verification is running in the background.")
            }
        } else {
            // Permanently denied: the dialog will not show again, so the
            // explicit setup button continues into Location settings.
            // A plain denial in the dialog is respected in place.
            val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                .filterIsInstance<Activity>()
                .firstOrNull()
            val permanentlyDenied = activity != null &&
                !activity.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
            if (openSettings && permanentlyDenied && openLocationPermissionSettings()) {
                status = locationSettingsStatus()
            } else {
                status = if (hebrew) "נדרשת הרשאת מיקום מדויק." else "Precise location permission is required."
            }
        }
    }


    LaunchedEffect(Unit) {
        // Reconcile persisted location zones as soon as this screen opens.
        ScheduleBoundaryReceiver.requestRefresh(context)
    }

    fun refreshAutomation() {
        ScheduleBoundaryReceiver.requestRefresh(context)
    }

    // Turning a schedule on inside its window acts now, not at the
    // next boundary: reconcile + full refresh directly on IO.
    fun refreshAutomationNow() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                StageTenAutomation.reconcileScheduleRestrictions(app)
                StageTenAutomation.refresh(app)
            }
            ScheduleBoundaryReceiver.requestRefresh(context)
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {

        TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
        // Persistent automation failures (quota/geofence/enum/enforcement)
        // recorded by StageTenAutomation, shown where they were configured.
        (if (quotaOnly) {
            listOf(StageTenAutomation.PREF_QUOTA_ERROR)
        } else {
            listOf(
                StageTenAutomation.PREF_AUTOMATION_ERROR,
                StageTenAutomation.PREF_GEOFENCE_ERROR,
            )
        }).mapNotNull { preferences.getString(it, null)?.takeIf(String::isNotBlank) }
            .mapNotNull { message ->
                // Never show technical errors to the user.
                when {
                    message.startsWith("schedule-hide:") -> null
                    message.startsWith("schedule:") || message.startsWith("preset:") ->
                        if (hebrew) "חלק מההגדרות לא הופעלו כרגע. זה ינוסה שוב אוטומטית."
                        else "Some settings could not be applied right now. This will retry automatically."
                    else -> message
                }
            }
            .distinct()
            .forEach { message ->
                Text(message, color = MaterialTheme.colorScheme.error)
            }
        if (!quotaOnly) {
        ScheduleSection(
            if (hebrew) "תיעדוף זמן / מיקום" else "Time / location priority",
            1,
            expandedSection == "priority",
            { expandedSection = if (expandedSection == "priority") null else "priority" },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = timeLocationPriority == TimeLocationPriority.LOCATION_STRONGER,
                    onClick = {
                        timeLocationPriority = TimeLocationPriority.LOCATION_STRONGER
                        preferences.edit().putString(
                            StageTenAutomation.PREF_TIME_LOCATION_PRIORITY,
                            TimeLocationPriority.LOCATION_STRONGER.name,
                        ).apply()
                        refreshAutomationNow()
                    },
                    label = { Text((if (timeLocationPriority == TimeLocationPriority.LOCATION_STRONGER) "✓ " else "") + if (hebrew) "מיקום חזק יותר" else "Location stronger") },
                )
                FilterChip(
                    selected = timeLocationPriority == TimeLocationPriority.TIME_STRONGER,
                    onClick = {
                        timeLocationPriority = TimeLocationPriority.TIME_STRONGER
                        preferences.edit().putString(
                            StageTenAutomation.PREF_TIME_LOCATION_PRIORITY,
                            TimeLocationPriority.TIME_STRONGER.name,
                        ).apply()
                        refreshAutomationNow()
                    },
                    label = { Text((if (timeLocationPriority == TimeLocationPriority.TIME_STRONGER) "✓ " else "") + if (hebrew) "זמן חזק יותר" else "Time stronger") },
                )
            }
            Text(
                if (hebrew) "כשאפליקציה גם בלוח וגם באזור, הצד החזק קובע פתוח או סגור."
                else "When an app is in both, the stronger side decides open or closed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ScheduleSection(if (hebrew) "לוח שבועי ומצב אישי" else "Weekly schedule and personal mode", schedules.size + presets.count { preset -> schedules.none { it.schedule.presetId == preset.id } }, expandedSection == "weekly" || expandedSection == "presets", { expandedSection = if (expandedSection == "weekly" || expandedSection == "presets") null else "weekly" }) {
        Button(modifier = Modifier.fillMaxWidth(), onClick = {
            editingScheduleId = null
            preservedLegacyPresetId = null
            editingScheduleEnabled = false
            name = ""
            days = emptySet()
            ranges = listOf("" to "")
            selectedPackages = emptySet()
            appPolicy = ScheduledAppPolicy.BLOCK_DURING_RANGE
            scheduledAppAction = ScheduledAppAction.HIDE
            homeMode = null
            launcherPackages = emptySet()
            launcherAutoHome = true
            scheduleRestrictions = emptySet()
            status = ""
            showScheduleEditor = true
        }) { Text(if (hebrew) "+ הוסף לוח / מצב אישי" else "+ Add schedule / personal mode") }
        if (showScheduleEditor) Dialog(onDismissRequest = { showScheduleEditor = false }) {
            Card(Modifier.fillMaxWidth().heightIn(max = 700.dp), colors = manulCardColors(), shape = ManulShapes.large) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (editingScheduleId == null) { if (hebrew) "לוח שבועי ומצב אישי" else "Weekly schedule and personal mode" } else if (hebrew) "עריכת לוח" else "Edit schedule", style = MaterialTheme.typography.titleMedium)
                if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
                OutlinedTextField(name, { name = it }, label = { Text(if (hebrew) "שם (אופציונלי)" else "Name (optional)") }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    hebrewDayOrder.forEach { day ->
                        val selected = day in days
                        Box(
                            Modifier.weight(1f).aspectRatio(1f)
                                .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                                .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                                .toggleable(value = selected, role = Role.Checkbox) {
                                    days = if (it) days + day else days - day
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (hebrew) hebrewDay(day) else day.name.take(3),
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                ranges.forEachIndexed { index, range ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Column(
                            Modifier.weight(1f)
                                .border(1.dp, MaterialTheme.colorScheme.outline, ManulShapes.extraSmall)
                                .clickable { timePickerTarget = index to true }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(if (hebrew) "התחלה" else "Start", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(range.first.ifBlank { if (hebrew) "בחר שעה" else "Select time" }, style = MaterialTheme.typography.bodyLarge)
                        }
                        Column(
                            Modifier.weight(1f)
                                .border(1.dp, MaterialTheme.colorScheme.outline, ManulShapes.extraSmall)
                                .clickable { timePickerTarget = index to false }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(if (hebrew) "סיום" else "End", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(range.second.ifBlank { if (hebrew) "בחר שעה" else "Select time" }, style = MaterialTheme.typography.bodyLarge)
                        }
                        if (ranges.size > 1) TextButton(onClick = { ranges = ranges.filterIndexed { i, _ -> i != index } }) { Text(if (hebrew) "מחיקה" else "Delete") }
                    }
                }
                if (ranges.any { it.first == "00:00" && it.second == "00:00" }) {
                    Text(
                        if (hebrew) "00:00–00:00 פירושו כל היום בימים שנבחרו."
                        else "00:00-00:00 means all day on the selected days.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                TextButton(onClick = { ranges = ranges + ("" to "") }) {
                    Text(if (hebrew) "+ הוסף טווח שעות" else "+ Add time range")
                }
                Text(if (hebrew) "התנהגות האפליקציות בשעות שנבחרו" else "App behavior during selected hours")
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
                        onClick = { appPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE },
                        label = { Text(if (hebrew) "פתוחות רק בשעות האלה" else "Open only during these hours") },
                    )
                    FilterChip(
                        selected = appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE,
                        onClick = { appPolicy = ScheduledAppPolicy.BLOCK_DURING_RANGE },
                        label = { Text(if (hebrew) "סגורות בשעות האלה" else "Closed during these hours") },
                    )
                }
                if (appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE) {
                    Text(
                        if (hebrew) "✓ מצב פתוח אוטומטי בשעות האלה"
                        else "✓ Automatic open mode during these hours",
                        style = MaterialTheme.typography.titleSmall,
                        color = ManulPalette.success,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (hebrew)
                            "בשעות האלה האפליקציות פתוחות לבד. באמת לא יוסתרו ולא יושבתו."
                        else
                            "During these hours the apps are open by themselves. They truly will not be hidden or disabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE) {
                Text(
                    if (appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE) {
                        if (hebrew) "איך לסגור מחוץ לשעות" else "How to close outside the hours"
                    } else if (hebrew) "איך להחיל את החסימה" else "How to apply the restriction",
                )
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = scheduledAppAction == ScheduledAppAction.HIDE,
                        onClick = { scheduledAppAction = ScheduledAppAction.HIDE },
                        label = { Text(if (hebrew) "הסתרה" else "Hide app") },
                    )
                    FilterChip(
                        selected = scheduledAppAction == ScheduledAppAction.DISABLE,
                        onClick = { scheduledAppAction = ScheduledAppAction.DISABLE },
                        label = { Text(if (hebrew) "השבתה זמנית" else "Temporarily disable") },
                    )
                }
                Text(
                    if (hebrew) {
                        if (scheduledAppAction == ScheduledAppAction.HIDE)
                            "המצב שנבחר כרגע: הסתרה — האפליקציה תוסתר, אך לא תושבת."
                        else
                            "המצב שנבחר כרגע: השבתה זמנית — האפליקציה לא תוכל לפעול עד לסיום הכלל."
                    } else {
                        if (scheduledAppAction == ScheduledAppAction.HIDE)
                            "Current selection: Hide — the app is hidden but not disabled."
                        else
                            "Current selection: Temporarily disable — the app cannot run until the rule ends."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (hebrew) {
                        val timing = if (appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE)
                            "בזמן הטווחים שנבחרו" else "מחוץ לטווחים שנבחרו"
                        val action = if (scheduledAppAction == ScheduledAppAction.HIDE)
                            "יוסתרו בלי לשנות הרשאות או למחוק נתונים" else
                            "יושבתו זמנית באמצעות השעיית החבילה, בלי להסיר אותן, לשנות הרשאות או למחוק נתונים"
                        "האפליקציות $action $timing, ובסיום יוחזר המצב הקודם שלהן."
                    } else {
                        val timing = if (appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE)
                            "during the selected time ranges" else "outside the selected time ranges"
                        val action = if (scheduledAppAction == ScheduledAppAction.HIDE)
                            "are hidden without changing permissions or deleting data" else
                            "are temporarily suspended without uninstalling, changing permissions or deleting data"
                        "Selected apps $action $timing, then their previous state is restored."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                }
                Text(if (hebrew) "מצב בית לפי לוח זמנים" else "Scheduled Home mode")
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        null to if (hebrew) "השאר מצב קיים" else "Keep current mode",
                        ScheduledHomeMode.NORMAL to if (hebrew) "רגיל" else "Normal",
                        ScheduledHomeMode.CONSOLE to if (hebrew) "קונסולה" else "Console",
                        ScheduledHomeMode.MULTI_KIOSK to if (hebrew) "קיוסק מרובה" else "Multi kiosk",
                        ScheduledHomeMode.SINGLE_KIOSK to if (hebrew) "קיוסק יחיד" else "Single kiosk",
                    ).filter { (it.first == null || it.first == ScheduledHomeMode.NORMAL) ||
                        (it.first == ScheduledHomeMode.CONSOLE && consoleModeOptionVisible) ||
                        (it.first == ScheduledHomeMode.MULTI_KIOSK && multiKioskOptionVisible) ||
                        (it.first == ScheduledHomeMode.SINGLE_KIOSK && singleKioskOptionVisible) }
                        .forEach { (mode, label) ->
                            FilterChip(selected = homeMode == mode, onClick = { homeMode = mode }, label = { Text(label) })
                        }
                }
                // Kiosk/console mode chosen (not Normal / No change): let
                // the user pick the floating-menu icons here too, exactly
                // like in kiosk settings.
                if (homeMode != null && homeMode != ScheduledHomeMode.NORMAL && when (homeMode) { ScheduledHomeMode.CONSOLE -> consoleModeOptionVisible; ScheduledHomeMode.MULTI_KIOSK -> multiKioskOptionVisible; ScheduledHomeMode.SINGLE_KIOSK -> singleKioskOptionVisible; else -> false }) {
                    FloatingMenuIconsButton(preferences, hebrew, homeMode?.name)
                }
                // Separation, all inside time management: the
                // restriction list above is not the launcher list.
                if (homeMode == ScheduledHomeMode.CONSOLE ||
                    homeMode == ScheduledHomeMode.MULTI_KIOSK
                ) {
                    Text(
                        if (hebrew) "אפליקציות בתוך הלאונצ׳ר" else "Apps inside the launcher",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        if (hebrew)
                            "מצב לאונצ׳ר לא חוסם ולא פותח שום אפליקציה. מה שמסומן כאן מופיע בתוך הלאונצ׳ר בלבד, והחסימות ממשיכות כרגיל."
                        else
                            "Launcher mode neither blocks nor opens any app. What is marked here appears inside the launcher only, and blocks continue as usual.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (hebrew) "אפליקציות מסך הבית יעברו לבד ללאונצ׳ר"
                                else "Home-screen apps move into the launcher by themselves",
                            )
                            Text(
                                if (launcherAutoHome) {
                                    if (hebrew) "דולק: מה שעל מסך הבית יופיע בתוך הלאונצ׳ר בזמן הלוח."
                                    else "On: whatever is on Home appears inside the launcher during the schedule."
                                } else if (hebrew) {
                                    "כבוי: רק האפליקציות שבחרתם כאן למטה יהיו בתוך הלאונצ׳ר."
                                } else {
                                    "Off: only the apps chosen below are inside the launcher."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = launcherAutoHome,
                            colors = manulSwitchColors(),
                            onCheckedChange = { launcherAutoHome = it },
                        )
                    }
                    if (!launcherAutoHome) {
                        AppPickerButton(
                            launcherPackages.size,
                            hebrew,
                            label = if (hebrew) "בחירת אפליקציות ללאונצ׳ר" else "Choose launcher apps",
                        ) { picker = "launcher" }
                    }
                }
                if (homeMode == ScheduledHomeMode.SINGLE_KIOSK) {
                    Text(
                        if (hebrew) "אפליקציה אחת בתוך הקיוסק" else "One app inside the kiosk",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        if (hebrew) {
                            "רק האפליקציה האחת שנבחרת כאן תהיה בתוך קיוסק יחיד בזמן הלוח, עם הכפתורים של המצב. שום אפליקציה לא מוסתרת או מושבתת בגלל זה; חסימות רגילות ממשיכות כרגיל. בלי בחירה נשארת הבחירה הקבועה של קיוסק יחיד."
                        } else {
                            "Only the one app chosen here is inside single kiosk during the schedule, with this mode's buttons. Nothing is hidden or disabled by this; regular blocks continue as usual. With no choice, the permanent single selection stays."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AppPickerButton(
                        launcherPackages.size,
                        hebrew,
                        label = if (hebrew) "בחירת אפליקציה אחת לקיוסק" else "Choose one kiosk app",
                    ) { picker = "launcher" }
                }
                                Text(if (hebrew) "הגבלות נוספות במצב (אופציונלי)" else "Extra restrictions in this mode (optional)")
                presetSettingRestrictionOptions.forEach { (restriction, englishLabel) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = restriction in scheduleRestrictions,
                            onCheckedChange = { checked ->
                                scheduleRestrictions = if (checked) scheduleRestrictions + restriction else scheduleRestrictions - restriction
                            },
                        )
                        Text(
                            when (restriction) {
                                android.os.UserManager.DISALLOW_CONFIG_WIFI -> if (hebrew) "נעילת הגדרות Wi-Fi" else englishLabel
                                android.os.UserManager.DISALLOW_CONFIG_BLUETOOTH -> if (hebrew) "נעילת הגדרות Bluetooth" else englishLabel
                                else -> if (hebrew) "נעילת הגדרות תאריך ושעה" else englishLabel
                            },
                        )
                    }
                }
                AppPickerButton(
                    selectedPackages.size,
                    hebrew,
                    label = if (hebrew) "בחירת אפליקציות לחסימה / פתיחה" else "Choose apps to block / open",
                ) { picker = "weekly" }
            }
            // Approve/save is always visible, never buried in the scroll.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    showScheduleEditor = false
                    editingScheduleId = null
                    preservedLegacyPresetId = null
                    editingScheduleEnabled = false
                    name = ""
                    days = emptySet()
                    ranges = listOf("" to "")
                    selectedPackages = emptySet()
                    launcherPackages = emptySet()
                    launcherAutoHome = true
                    scheduleRestrictions = emptySet()
                }) { Text(if (hebrew) "ביטול" else "Cancel") }
                Button(modifier = Modifier.weight(1f), onClick = {
                    try {
                        require(days.isNotEmpty()) { if (hebrew) "בחרו לפחות יום אחד." else "Choose at least one day." }
                        require(ranges.all { it.first.isNotBlank() && it.second.isNotBlank() }) {
                            if (hebrew) "יש למלא שעת התחלה ושעת סיום בכל טווח." else "Enter both a start and end time for every range."
                        }
                        val parsed = ranges.mapIndexed { i, range ->
                            val start = LocalTime.parse(range.first)
                            val end = LocalTime.parse(range.second)
                            require(start != end || start == LocalTime.MIDNIGHT) {
                                if (hebrew) "שעת ההתחלה והסיום זהות. שנו אחת מהן, או בחרו 00:00–00:00 כדי שזה יהיה כל היום."
                                else "Start and end are the same. Change one, or choose 00:00-00:00 for all day."
                            }
                            WeeklyTimeRange(start, end)
                            WeeklyScheduleRangeEntity(0, i, start.toSecondOfDay() / 60, end.toSecondOfDay() / 60)
                        }
                        require(
                            homeMode != ScheduledHomeMode.SINGLE_KIOSK ||
                                launcherPackages.size <= 1,
                        ) {
                            if (hebrew) "בקיוסק יחיד בוחרים אפליקציה אחת בלבד."
                            else "Single-app kiosk takes exactly one app."
                        }
                        require(scheduleRestrictions.all { restriction -> presetSettingRestrictionOptions.any { it.first == restriction } }) {
                            if (hebrew) "נבחרה הגבלת הגדרות לא נתמכת." else "An unsupported settings restriction was selected."
                        }
                        scope.launch {
                            try {
                                // One transaction for preset + schedule: a
                                // failure after the preset write used to
                                // leave an orphan/changed preset behind.
                                app.database.withTransaction {
                                // One editor, existing storage: restrictions
                                // stay on the linked personal-mode (preset)
                                // row so saved data and automation are kept.
                                val linkedPresetId = when {
                                    scheduleRestrictions.isEmpty() && preservedLegacyPresetId == null -> null
                                    preservedLegacyPresetId != null -> {
                                        val existing = app.database.automationPresetDao().get(preservedLegacyPresetId!!)
                                        if (existing == null) {
                                            app.database.automationPresetDao().insert(
                                                AutomationPresetEntity(
                                                    name = name.trim(),
                                                    packageNames = selectedPackages.encodePackageList(),
                                                    appPolicy = appPolicy.name,
                                                    homeMode = homeMode?.name,
                                                    userRestrictions = scheduleRestrictions.encodePackageList(),
                                                ),
                                            )
                                        } else {
                                            app.database.automationPresetDao().update(
                                                existing.copy(
                                                    name = name.trim().ifBlank { existing.name },
                                                    packageNames = selectedPackages.encodePackageList(),
                                                    appPolicy = appPolicy.name,
                                                    homeMode = homeMode?.name,
                                                    userRestrictions = scheduleRestrictions.encodePackageList(),
                                                ),
                                            )
                                            existing.id
                                        }
                                    }
                                    else -> app.database.automationPresetDao().insert(
                                        AutomationPresetEntity(
                                            name = name.trim(),
                                            packageNames = selectedPackages.encodePackageList(),
                                            appPolicy = appPolicy.name,
                                            homeMode = homeMode?.name,
                                            userRestrictions = scheduleRestrictions.encodePackageList(),
                                        ),
                                    )
                                }
                                val scheduleEntity = WeeklyScheduleEntity(
                                    id = editingScheduleId ?: 0,
                                    name = name.trim(),
                                    enabled = editingScheduleEnabled,
                                    daysMask = days.fold(0) { mask, day -> mask or (1 shl (day.value - 1)) },
                                    appPolicy = appPolicy.name,
                                    appAction = scheduledAppAction.name,
                                    homeMode = homeMode?.name,
                                    presetId = linkedPresetId,
                                )
                                val savedScheduleId = app.database.weeklyScheduleDao().save(
                                    scheduleEntity,
                                    parsed,
                                    selectedPackages.map { WeeklyScheduleAppEntity(0, it) },
                                )
                                preferences.edit()
                                    .putStringSet(
                                        StageTenAutomation.scheduleLauncherAppsKey(savedScheduleId),
                                        launcherPackages,
                                    )
                                    .putBoolean(
                                        StageTenAutomation.scheduleLauncherAutoHomeKey(savedScheduleId),
                                        launcherAutoHome,
                                    )
                                    .apply()
                                }
                                val savedEnabled = editingScheduleEnabled
                                name = ""
                                days = emptySet()
                                selectedPackages = emptySet()
                                launcherPackages = emptySet()
                                launcherAutoHome = true
                                editingScheduleId = null
                                preservedLegacyPresetId = null
                                editingScheduleEnabled = false
                                scheduleRestrictions = emptySet()
                                ranges = listOf("" to "")
                                showScheduleEditor = false
                                status = if (savedEnabled) (if (hebrew) "לוח הזמנים נשמר ופעיל." else "Schedule saved and on.") else (if (hebrew) "לוח הזמנים נשמר כבוי — הפעילו אותו במתג." else "Schedule saved off — turn it on with the switch.")
                                // Many apps: enforcement on IO, never
                                // on the UI thread, and immediate.
                                withContext(Dispatchers.IO) {
                                    StageTenAutomation.reconcileScheduleRestrictions(app)
                                    StageTenAutomation.refresh(app)
                                }
                                refreshAutomation()
                            } catch (error: Exception) {
                                status = error.localizedMessage ?: "Could not save schedule."
                            }
                        }
                    } catch (error: Exception) {
                        status = error.localizedMessage ?: "Invalid schedule."
                    }
                }) { Text(if (hebrew) "אישור ושמירת לוח" else "Approve and save schedule") }
            }
            }
            }
        }
        timePickerTarget?.let { (rangeIndex, isStart) ->
            if (rangeIndex in ranges.indices) {
                val currentTime = if (isStart) ranges[rangeIndex].first else ranges[rangeIndex].second
                AnalogTimePickerDialog(
                    initialTime = currentTime,
                    hebrew = hebrew,
                    onDismiss = { timePickerTarget = null },
                    onConfirm = { selectedTime ->
                        ranges = ranges.toMutableList().also { old ->
                            val existing = old[rangeIndex]
                            old[rangeIndex] = if (isStart) selectedTime to existing.second else existing.first to selectedTime
                        }
                        timePickerTarget = null
                    },
                )
            } else {
                timePickerTarget = null
            }
        }
        Text(if (hebrew) "לוחות שמורים" else "Saved schedules", style = MaterialTheme.typography.titleMedium)
        schedules.forEach { stored ->
            val storedRule = runCatching { stored.toWeeklyScheduleRule() }.getOrNull()
            // Per app, not all-or-nothing: with location stronger an
            // app an in-force zone governs is decided by the zone now
            // (open or closed), never shown disabled by the clock;
            // "open only during these hours" inside its window is
            // open now, not waiting.
            val blockingNow = storedRule != null && isScheduleDecisionActiveNow(
                priority = timeLocationPriority,
                packages = storedRule.packages,
                scheduleWindowActive = stored.schedule.id in activeScheduleIdsUi,
                scheduleBlockingNow = storedRule.isBlockingNow(
                    stored.schedule.id in activeScheduleIdsUi,
                ),
                zoneGovernedPackages = zoneGovernedPackagesUi,
                zoneActivePackages = zoneActivePackagesUi,
            )
            Card(
                Modifier.fillMaxWidth(),
                colors = manulCardColors(),
                shape = ManulShapes.large,
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { expandedScheduleId = if (expandedScheduleId == stored.schedule.id) null else stored.schedule.id }) {
                            Text(
                                stored.schedule.name.ifBlank { if (hebrew) "לוח ${stored.schedule.id}" else "Schedule ${stored.schedule.id}" },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            // A corrupt/legacy enum value shows as an
                            // error row instead of crashing the screen.
                            val rule = storedRule
                            if (rule == null) {
                                Text(
                                    if (hebrew) "נתון לא תקין בלוח זה; הוא מדולג באוטומציה."
                                    else "Invalid data in this schedule; automation skips it.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            } else {
                                val dayText = rule.days.sortedBy { hebrewDayOrder.indexOf(it) }
                                    .joinToString(" ") { if (hebrew) hebrewDay(it) else it.name.take(3) }
                                val rangeText = rule.ranges.joinToString(", ") {
                                    if (it.isAllDay) (if (hebrew) "כל היום" else "all day")
                                    else "${it.start}–${it.end}"
                                }
                                val actionText = if (rule.appAction == ScheduledAppAction.HIDE) {
                                    if (hebrew) "הסתרה" else "Hide"
                                } else {
                                    if (hebrew) "השבתה זמנית" else "Temporarily disable"
                                }
                                Text("$dayText · $rangeText", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    if (hebrew) "פעולה: $actionText" else "Action: $actionText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ScheduleStatusBadge(
                                enabled = stored.schedule.enabled,
                                activeNow = blockingNow,
                                hebrew = hebrew,
                            )
                            Switch(
                            colors = manulSwitchColors(),
                            checked = stored.schedule.enabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    try {
                                        app.database.weeklyScheduleDao().save(stored.schedule.copy(enabled = enabled), stored.ranges, stored.apps)
                                        // On inside its window = acts now.
                                        withContext(Dispatchers.IO) {
                                            StageTenAutomation.reconcileScheduleRestrictions(app)
                                            StageTenAutomation.refresh(app)
                                        }
                                        ScheduleBoundaryReceiver.requestRefresh(context)
                                    } catch (error: Exception) {
                                        status = error.localizedMessage ?: "Could not update schedule."
                                    }
                                }
                            },
                            )
                        }
                    }
                    Row {
                        TextButton(onClick = {
                            val rule = runCatching { stored.toWeeklyScheduleRule() }.getOrElse {
                                status = if (hebrew) "לא ניתן לערוך לוח עם נתון לא תקין."
                                else "This schedule has invalid data and cannot be edited."
                                return@TextButton
                            }
                            editingScheduleId = stored.schedule.id
                            preservedLegacyPresetId = stored.schedule.presetId
                            editingScheduleEnabled = stored.schedule.enabled
                            name = stored.schedule.name
                            days = rule.days
                            ranges = rule.ranges.map { it.start.toString() to it.end.toString() }
                            selectedPackages = rule.packages
                            appPolicy = rule.appPolicy
                            scheduledAppAction = rule.appAction
                            homeMode = rule.homeMode
                            launcherPackages = preferences.getStringSet(
                                StageTenAutomation.scheduleLauncherAppsKey(stored.schedule.id),
                                emptySet(),
                            ).orEmpty()
                            launcherAutoHome = preferences.getBoolean(
                                StageTenAutomation.scheduleLauncherAutoHomeKey(stored.schedule.id),
                                true,
                            )
                            scheduleRestrictions = presets.firstOrNull { it.id == stored.schedule.presetId }
                                ?.userRestrictions?.parsePackageList().orEmpty()
                            showScheduleEditor = true
                            status = if (hebrew) "עריכת לוח ${stored.schedule.id}" else "Editing schedule ${stored.schedule.id}"
                        }) { Text(if (hebrew) "עריכה" else "Edit") }
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    val presetId = stored.schedule.presetId
                                    app.database.weeklyScheduleDao().delete(stored.schedule.id)
                                    preferences.edit()
                                        .remove(StageTenAutomation.scheduleLauncherAppsKey(stored.schedule.id))
                                        .remove(StageTenAutomation.scheduleLauncherAutoHomeKey(stored.schedule.id))
                                        .apply()
                                    // The linked personal preset belongs to this
                                    // schedule; leaving it would resurrect the
                                    // deleted mode in the personal list below.
                                    if (presetId != null &&
                                        schedules.none { it.schedule.id != stored.schedule.id && it.schedule.presetId == presetId } &&
                                        zones.none { it.presetId == presetId }
                                    ) {
                                        app.database.automationPresetDao().delete(presetId)
                                        if (activePresetId == presetId) {
                                            activePresetId = null
                                            preferences.edit().remove(StageTenAutomation.PREF_ACTIVE_PRESET_ID).apply()
                                        }
                                    }
                                    StageTenAutomation.reconcileScheduleRestrictions(app)
                                    ScheduleBoundaryReceiver.requestRefresh(context)
                                    status = if (hebrew) "הלוח נמחק והאפליקציות שוחזרו." else "Schedule deleted and apps restored."
                                } catch (error: Exception) {
                                    status = error.localizedMessage ?: "Could not delete schedule."
                                }
                            }
                        }) { Text(if (hebrew) "מחיקה" else "Delete") }
                    }
                    if (expandedScheduleId == stored.schedule.id) {
                        Text(if (hebrew) "${stored.apps.size} אפליקציות נבחרו" else "${stored.apps.size} apps selected", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        // Saved personal modes that are not attached to a schedule stay
        // in this same list (existing data, apply/delete unchanged);
        // attached ones are edited through their schedule above, so
        // nothing is shown twice. New ones are created in the one
        // editor above.
        if (presets.any { preset -> schedules.none { it.schedule.presetId == preset.id } }) {
            Text(if (hebrew) "מצבים אישיים שמורים" else "Saved personal modes", style = MaterialTheme.typography.titleMedium)
        presets.filter { preset -> schedules.none { it.schedule.presetId == preset.id } }.forEach { preset ->
            Row(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(preset.name)
                        ScheduleStatusBadge(
                            enabled = activePresetId == preset.id,
                            activeNow = activePresetId == preset.id,
                            hebrew = hebrew,
                        )
                    }
                    Text(
                        "ID ${preset.id} · ${preset.packageNames}" +
                            preset.userRestrictions.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (apps.any { it.hidden && it.packageName in preset.packageNames.parsePackageList() }) {
                        HiddenAppBadge(hebrew)
                    }
                }
                TextButton(onClick = {
                    val editor = preferences.edit()
                    if (activePresetId == preset.id) {
                        editor.remove(StageTenAutomation.PREF_ACTIVE_PRESET_ID)
                    } else {
                        editor.putLong(StageTenAutomation.PREF_ACTIVE_PRESET_ID, preset.id)
                    }
                    if (!editor.commit()) {
                        status = if (hebrew) "לא ניתן לשמור את המצב האישי."
                        else "Could not save the personal mode."
                        return@TextButton
                    }
                    val stoppingPreset = activePresetId == preset.id
                    activePresetId = if (stoppingPreset) null else preset.id
                    if (stoppingPreset) {
                        runCatching {
                            PolicyEnforcementManager.setSourcePackages(
                                app, RestrictionSource.PRESET, emptySet(),
                            )
                            SettingPolicyEnforcementManager.setSourceRestrictions(
                                app, SettingRestrictionSource.PRESET, emptySet(),
                            )
                        }
                    }
                    if (activePresetId == preset.id &&
                        preset.homeMode != null && preset.homeMode != ScheduledHomeMode.NORMAL.name &&
                        !PasswordManager(EncryptedPasswordStore(preferences)).hasMasterPassword
                    ) {
                        status = if (hebrew) {
                            "מצב הקיוסק/קונסולה לא יופעל עד שתוגדר סיסמת מנהל ליציאה."
                        } else {
                            "The kiosk/console mode will not start until a master password is set for exit."
                        }
                    }
                    refreshAutomation()
                }) {
                    Text(
                        if (activePresetId == preset.id) { if (hebrew) "עצירה" else "Stop" }
                        else { if (hebrew) "החל" else "Apply" },
                    )
                }
                TextButton(onClick = {
                    scope.launch {
                        try {
                            app.database.automationPresetDao().delete(preset.id)
                            if (activePresetId == preset.id) {
                                activePresetId = null
                                preferences.edit().remove(StageTenAutomation.PREF_ACTIVE_PRESET_ID).apply()
                                PolicyEnforcementManager.setSourcePackages(
                                    app, RestrictionSource.PRESET, emptySet(),
                                )
                                SettingPolicyEnforcementManager.setSourceRestrictions(
                                    app, SettingRestrictionSource.PRESET, emptySet(),
                                )
                            }
                            refreshAutomation()
                        } catch (error: Exception) {
                            status = error.localizedMessage ?: "Could not delete personal mode."
                        }
                    }
                }) { Text(if (hebrew) "מחיקה" else "Delete") }
            }
        }
        }
        }
        }
        if (quotaOnly) {
        // Direct content, not another collapsible category: the quota
        // controls are visible as soon as the category opens.
        ScheduleSection(
            title = if (hebrew) "מכסת זמן יומית" else "Daily screen-time quotas",
            count = quotas.size,
            expanded = true,
            onClick = {},
            showHeader = false,
        ) {
        Text(
            if (hebrew) "כדי למדוד זמן שימוש באפליקציות ולהפעיל מכסה, מנעול צריך הרשאת גישה לנתוני שימוש. לחצו על הכפתור, בחרו את מנעול ברשימה ואשרו."
            else "To measure app usage and enforce quotas, Manul needs Usage Access. Tap the button, choose Manul in the list and allow it.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "גישה לנתוני שימוש" else "Usage access", modifier = Modifier.weight(1f))
            TextButton(onClick = {
                usagePermission = hasUsageAccess(context)
                if (!usagePermission) status = if (hebrew) "להפעלה: הגדרות ← כל ההרשאות והגדרות החובה." else "Enable it in Settings → All required permissions & settings."
            }) { Text(if (usagePermission) if (hebrew) "מאושר" else "Granted" else if (hebrew) "הענקת הרשאה" else "Grant access") }
        }
        Button(onClick = {
            editingQuotaId = null
            editingQuotaEnabled = false
            quotaName = ""
            quotaPackages = ""
            quotaMinutes = "90"
            quotaHours = "1"
            quotaMinutesPart = "30"
            status = ""
            showQuotaEditor = true
        }) { Text(if (hebrew) "+ הוסף מכסת זמן" else "+ Add time quota") }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = 2,
        ) {
        quotas.forEach { quota ->
            Card(
                modifier = Modifier.fillMaxWidth(0.48f),
                colors = manulCardColors(),
                shape = ManulShapes.medium,
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(quota.name)
                            Text(
                                if (hebrew) "${quota.allowanceMinutes / 60} שעות ו-${quota.allowanceMinutes % 60} דקות ביום · ${quota.packageNames.parsePackageList().size} אפליקציות"
                                else "${quota.allowanceMinutes / 60}h ${quota.allowanceMinutes % 60}m per day · ${quota.packageNames.parsePackageList().size} apps",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(checked = quota.enabled, colors = manulSwitchColors(), onCheckedChange = { enabled ->
                            if (enabled && !hasUsageAccess(context)) {
                                usagePermission = false
                                status = if (hebrew) "יש לאשר גישה לנתוני שימוש בהגדרות ← כל ההרשאות והגדרות החובה." else "Grant Usage Access in Settings → All required permissions & settings."
                            } else {
                                scope.launch {
                                    try {
                                        app.database.dailyQuotaDao().update(quota.copy(enabled = enabled))
                                        if (!enabled) {
                                            StageTenAutomation.releaseSourcePackages(
                                                app, RestrictionSource.QUOTA, null,
                                                quota.packageNames.parsePackageList(),
                                            )
                                        }
                                        ScheduleBoundaryReceiver.requestRefresh(context)
                                    } catch (error: Exception) {
                                        status = error.localizedMessage
                                            ?: if (hebrew) "לא ניתן לעדכן את המכסה." else "Could not update the quota."
                                    }
                                }
                            }
                        })
                    }
                    Row {
                        TextButton(onClick = {
                            editingQuotaId = quota.id
                            editingQuotaEnabled = quota.enabled
                            quotaName = quota.name
                            quotaPackages = quota.packageNames
                            quotaMinutes = quota.allowanceMinutes.toString()
                            quotaHours = (quota.allowanceMinutes / 60).toString()
                            quotaMinutesPart = (quota.allowanceMinutes % 60).toString()
                            status = ""
                            showQuotaEditor = true
                        }) { Text(if (hebrew) "עריכה" else "Edit") }
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    app.database.dailyQuotaDao().delete(quota.id)
                                    StageTenAutomation.releaseSourcePackages(
                                        app, RestrictionSource.QUOTA, null,
                                        quota.packageNames.parsePackageList(),
                                    )
                                    refreshAutomation()
                                } catch (error: Exception) {
                                    status = error.localizedMessage
                                        ?: if (hebrew) "לא ניתן למחוק את המכסה." else "Could not delete the quota."
                                }
                            }
                        }) {
                            Text(if (hebrew) "מחיקה" else "Delete")
                        }
                    }
                }
            }
        }
        }
        if (showQuotaEditor) Dialog(onDismissRequest = { showQuotaEditor = false }) {
            Card(Modifier.fillMaxWidth().heightIn(max = 700.dp), colors = manulCardColors(), shape = ManulShapes.medium, border = null) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (editingQuotaId == null) (if (hebrew) "מכסת זמן יומית" else "Daily time quota")
                    else if (hebrew) "עריכת מכסה" else "Edit quota",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
                OutlinedTextField(quotaName, { quotaName = it }, label = { Text(if (hebrew) "שם מכסה" else "Quota name") }, modifier = Modifier.fillMaxWidth())
                AppPickerButton(quotaPackages.parsePackageList().size, hebrew) { picker = "quota" }
                Text(if (hebrew) "משך ביום" else "Duration per day", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        quotaHours,
                        { value ->
                            quotaHours = value.filter { it.isDigit() }.take(2)
                            quotaMinutes = ((quotaHours.toIntOrNull() ?: 0) * 60 + (quotaMinutesPart.toIntOrNull() ?: 0)).toString()
                        },
                        label = { Text(if (hebrew) "שעות" else "Hours") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        quotaMinutesPart,
                        { value ->
                            quotaMinutesPart = value.filter { it.isDigit() }.take(3)
                            quotaMinutes = ((quotaHours.toIntOrNull() ?: 0) * 60 + (quotaMinutesPart.toIntOrNull() ?: 0)).toString()
                        },
                        label = { Text(if (hebrew) "דקות" else "Minutes") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    if (hebrew) "סך הכול: ${(quotaMinutes.toIntOrNull() ?: 0) / 60} שעות ו-${(quotaMinutes.toIntOrNull() ?: 0) % 60} דקות ביום"
                    else "Total: ${(quotaMinutes.toIntOrNull() ?: 0) / 60}h ${(quotaMinutes.toIntOrNull() ?: 0) % 60}m per day",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(60 to if (hebrew) "שעה" else "1 hour", 90 to if (hebrew) "שעה וחצי" else "1.5 hours", 120 to if (hebrew) "שעתיים" else "2 hours", 180 to if (hebrew) "שלוש שעות" else "3 hours").forEach { (minutes, label) ->
                        FilterChip(selected = quotaMinutes == minutes.toString(), onClick = {
                            quotaMinutes = minutes.toString()
                            quotaHours = (minutes / 60).toString()
                            quotaMinutesPart = (minutes % 60).toString()
                        }, label = { Text(label) })
                    }
                }
            }
            // Approve/save is always visible, never buried in the scroll.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showQuotaEditor = false }) { Text(if (hebrew) "ביטול" else "Cancel") }
                Button(modifier = Modifier.weight(1f), onClick = {
                    try {
                        val packages = quotaPackages.parsePackageList().encodePackageList()
                        val minutes = quotaMinutes.toIntOrNull()
                        require(quotaName.isNotBlank()) { if (hebrew) "יש לתת שם למכסה." else "Give the quota a name." }
                        require(packages.isNotBlank()) { if (hebrew) "יש לבחור לפחות אפליקציה אחת." else "Choose at least one app." }
                        require(minutes != null && minutes in 1..1440) { if (hebrew) "יש לרשום משך בין דקה אחת ל-24 שעות." else "Enter a duration between 1 minute and 24 hours." }
                        scope.launch {
                            try {
                                val quota = DailyQuotaEntity(
                                    id = editingQuotaId ?: 0,
                                    name = quotaName.trim(),
                                    packageNames = packages,
                                    allowanceMinutes = minutes!!,
                                    enabled = editingQuotaEnabled,
                                    windowEnabled = false,
                                )
                                if (editingQuotaId == null) {
                                    app.database.dailyQuotaDao().insert(quota)
                                } else {
                                    app.database.dailyQuotaDao().update(quota)
                                }
                                val savedEnabled = editingQuotaEnabled
                                showQuotaEditor = false
                                editingQuotaId = null
                                editingQuotaEnabled = false
                                quotaName = ""
                                quotaPackages = ""
                                quotaMinutes = "90"
                                quotaHours = "1"
                                quotaMinutesPart = "30"
                                status = if (savedEnabled) {
                                    if (hebrew) "המכסה נשמרה ופעילה." else "Quota saved and on."
                                } else if (hebrew) "המכסה נשמרה כבויה — הפעילו אותה במתג."
                                else "Quota saved off — turn it on with the switch."
                                if (!savedEnabled) {
                                    StageTenAutomation.releaseSourcePackages(
                                        app, RestrictionSource.QUOTA, null,
                                        packages.parsePackageList(),
                                    )
                                }
                                refreshAutomation()
                            } catch (error: Exception) {
                                status = error.localizedMessage ?: "Could not save quota."
                            }
                        }
                    } catch (error: Exception) {
                        status = error.localizedMessage ?: "Invalid quota."
                    }
                }) { Text(if (hebrew) "אישור ושמירת מכסה" else "Approve and save quota") }
            }
            }
            }
        }
        }
        }

        if (!quotaOnly) {
        val zoneGroups = zones.groupBy { it.effectiveGroupId }.values.toList()
        ScheduleSection(if (hebrew) "אזורי מיקום - Geofencing" else "Location zones - Geofencing", zoneGroups.size, expandedSection == "zones", { expandedSection = if (expandedSection == "zones") null else "zones" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "הרשאת מיקום בשני שלבים: 1) מיקום מדויק כאן, 2) אחרי האישור ייפתחו הגדרות המיקום — בחרו אפשר תמיד. בלי שלב 2 האזור נשמר כבוי ולא יעבוד. כשאזור מיקום דולק, המיקום במכשיר נשאר דולק קבוע ואי אפשר לכבות אותו עד שמכבים את האזור האחרון. אין GPS רציף: האזור נבדק ברקע בצורה חסכונית, ו־GPS נדלק רק לרגע לאימות כניסה." else "Location permission in two steps: 1) precise location here, 2) after approval Location settings open — choose Allow all the time. Without step 2 the zone stays disabled. While a location zone is on, device Location stays on and cannot be turned off until the last zone is off. No continuous GPS: zones are checked passively and GPS runs only briefly to verify entry.", modifier = Modifier.weight(1f))
            TextButton(onClick = {
                openLocationSettingsAfterGrant = true
                locationPermissionLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            }) { Text(if (hebrew) "הגדרת הרשאה" else "Permissions") }
        }
        // Exactly like adding a schedule: "+ Add" opens the editor,
        // several places and several hour ranges can be added inside,
        // and approve/save is always visible at the bottom. Repeat to
        // add as many location zones as needed.
        Button(modifier = Modifier.fillMaxWidth(), onClick = {
            editingZoneGroupId = null
            editingZoneEnabled = false
            zoneName = ""
            zonePlaces = listOf(ZonePlaceDraft())
            zonePackages = ""
            zoneHomeMode = null
            zoneAppPolicy = ScheduledAppPolicy.BLOCK_DURING_RANGE
            zoneAppAction = ScheduledAppAction.DISABLE
            zoneActiveHoursEnabled = false
            zoneDays = DayOfWeek.values().toSet()
            zoneRanges = listOf("22:00" to "07:00")
            status = ""
            showZoneEditor = true
        }) { Text(if (hebrew) "+ הוסף אזור מיקום" else "+ Add location zone") }
        if (zoneGroups.isNotEmpty()) {
            Text(if (hebrew) "אזורי מיקום שמורים" else "Saved location zones", style = MaterialTheme.typography.titleMedium)
        }
        zoneGroups.forEach { group ->
            val first = group.first()
            // Partially enabled groups are shown as such; the switch is
            // on only when every place in the group is enabled.
            val groupEnabled = group.all { it.enabled }
            val groupPartial = !groupEnabled && group.any { it.enabled }
            val zonePackagesUi = first.packageNames.parsePackageList()
            // Mirror of the schedule card: the stronger side alone
            // decides, per app; "open only in this zone" inside the
            // zone is open now, not waiting. A zone is in force for
            // its apps exactly when they are in the governed set.
            val zoneBlockingNow = (groupEnabled || groupPartial) &&
                isZoneDecisionActiveNow(
                    priority = timeLocationPriority,
                    packages = zonePackagesUi,
                    zoneActivePackages = zoneActivePackagesUi,
                    scheduleGovernedPackages = scheduleGovernedPackagesUi,
                    scheduleActivePackages = scheduleActivePackagesUi,
                )
            Card(
                Modifier.fillMaxWidth(),
                colors = manulCardColors(),
                shape = ManulShapes.large,
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(first.name, style = MaterialTheme.typography.titleMedium)
                            val placesText = if (hebrew) "${group.size} מקומות" else "${group.size} places"
                            val hoursText = if (!first.activeHoursEnabled) {
                                if (hebrew) "פעיל תמיד" else "always active"
                            } else {
                                first.parsedActiveRanges().joinToString(", ") { (start, end) ->
                                    if (start == 0 && end == 0) (if (hebrew) "כל היום" else "all day")
                                    else "${formatMinuteOfDay(start)}–${formatMinuteOfDay(end)}"
                                }
                            }
                            val daysText = if (first.activeDays().size == 7) {
                                if (hebrew) "כל הימים" else "every day"
                            } else {
                                first.activeDays().sortedBy { hebrewDayOrder.indexOf(it) }
                                    .joinToString(" ") { if (hebrew) hebrewDay(it) else it.name.take(3) }
                            }
                            Text(
                                "$placesText · $daysText · $hoursText" + if (groupPartial) {
                                    if (hebrew) " · מופעל חלקית (${group.count { it.enabled }}/${group.size})"
                                    else " · partially on (${group.count { it.enabled }}/${group.size})"
                                } else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (groupPartial) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            ScheduleStatusBadge(
                                enabled = groupEnabled || groupPartial,
                                activeNow = zoneBlockingNow,
                                hebrew = hebrew,
                            )
                        }
                        Switch(checked = groupEnabled, colors = manulSwitchColors(), onCheckedChange = { enabled ->
                            if (enabled && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                                openLocationSettingsAfterGrant = false
                                locationPermissionLauncher.launch(
                                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                                )
                                status = if (hebrew) "העניקו הרשאת מיקום ואז הפעילו שוב את האזור." else "Grant location permission, then enable the zone again."
                                return@Switch
                            }
                            if (enabled && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
                            ) {
                                status = if (hebrew) "אפשרו מיקום תמיד ואז הפעילו שוב." else "Allow location all the time, then enable the zone again."
                                backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                return@Switch
                            }
                            if (enabled && !runCatching {
                                    GeofenceAutomation.syncLocationLock(context, 1)
                                }.getOrDefault(false)
                            ) {
                                status = if (hebrew) {
                                    "יש להפעיל את שירותי המיקום במכשיר ואז להפעיל את אזור המיקום."
                                } else {
                                    "Turn on device Location services, then enable the location zone."
                                }
                                return@Switch
                            }
                            scope.launch {
                                try {
                                    val updatedGroup = group.map { it.copy(enabled = enabled) }
                                    // All places in one transaction: a
                                    // failure mid-group used to leave the
                                    // zone partially enabled.
                                    app.database.withTransaction {
                                        updatedGroup.forEach {
                                            app.database.geofenceZoneDao().update(it)
                                        }
                                    }
                                    if (!enabled) {
                                        val active = preferences.getStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet()).orEmpty() - group.map { it.id }.toSet()
                                        preferences.edit().putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, active).apply()
                                        StageTenAutomation.releaseSourcePackages(
                                            app, RestrictionSource.GEOFENCE, HiddenAppSources.GEOFENCE,
                                            first.packageNames.parsePackageList(),
                                        )
                                    }
                                    runCatching {
                                        GeofenceAutomation.syncLocationLock(
                                            context,
                                            zones.map { zone ->
                                                updatedGroup.firstOrNull { it.id == zone.id } ?: zone
                                            }.count { it.enabled },
                                        )
                                    }
                                    ScheduleBoundaryReceiver.requestRefresh(context)
                                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                                        val updatedZones = zones.map { zone ->
                                            updatedGroup.firstOrNull { it.id == zone.id } ?: zone
                                        }.filter { it.enabled }
                                        runCatching { GeofenceAutomation.replaceZones(context, updatedZones) }
                                            .onFailure {
                                                status = it.localizedMessage ?: "Could not register geofence."
                                                preferences.edit()
                                                    .putString(StageTenAutomation.PREF_GEOFENCE_ERROR, status)
                                                    .apply()
                                            }

                                    }
                                } catch (error: Exception) {
                                    status = error.localizedMessage
                                        ?: if (hebrew) "לא ניתן לעדכן את האזור." else "Could not update the zone."
                                }
                            }
                        })
                    }
                    Row {
                        TextButton(onClick = {
                            editingZoneGroupId = first.effectiveGroupId
                            // Partial group: editing keeps it on and saving makes it uniform.
                            editingZoneEnabled = group.any { it.enabled }
                            zoneName = first.name
                            zonePlaces = group.map {
                                ZonePlaceDraft(it.id, it.latitude, it.longitude, it.radiusMeters, locationChosen = true)
                            }
                            zonePackages = first.packageNames
                            zoneHomeMode = first.homeMode
                            zoneAppPolicy = runCatching { ScheduledAppPolicy.valueOf(first.appPolicy) }.getOrDefault(ScheduledAppPolicy.BLOCK_DURING_RANGE)
                            zoneAppAction = runCatching { ScheduledAppAction.valueOf(first.appAction) }.getOrDefault(ScheduledAppAction.DISABLE)
                            zoneActiveHoursEnabled = first.activeHoursEnabled
                            zoneDays = first.activeDays()
                            zoneRanges = first.parsedActiveRanges().map { (start, end) ->
                                formatMinuteOfDay(start) to formatMinuteOfDay(end)
                            }
                            status = ""
                            showZoneEditor = true
                        }) { Text(if (hebrew) "עריכה" else "Edit") }
                        TextButton(onClick = {
                            scope.launch {
                              try {
                                app.database.geofenceZoneDao().deleteGroup(first.effectiveGroupId)
                                StageTenAutomation.releaseSourcePackages(
                                    app, RestrictionSource.GEOFENCE, HiddenAppSources.GEOFENCE,
                                    first.packageNames.parsePackageList(),
                                )
                                val active = preferences.getStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet()).orEmpty() - group.map { it.id }.toSet()
                                preferences.edit().putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, active).apply()
                                runCatching {
                                    GeofenceAutomation.syncLocationLock(
                                        context,
                                        zones.count { it.effectiveGroupId != first.effectiveGroupId && it.enabled },
                                    )
                                }
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                                    runCatching {
                                        GeofenceAutomation.replaceZones(
                                            context,
                                            zones.filter { it.effectiveGroupId != first.effectiveGroupId && it.enabled },
                                        )
                                    }
                                }
                                refreshAutomation()
                              } catch (error: Exception) {
                                status = error.localizedMessage
                                    ?: if (hebrew) "לא ניתן למחוק את האזור." else "Could not delete the zone."
                              }
                            }
                        }) { Text(if (hebrew) "מחיקה" else "Delete") }
                    }
                }
            }
        }
        if (showZoneEditor) Dialog(onDismissRequest = { showZoneEditor = false }) {
            Card(Modifier.fillMaxWidth().heightIn(max = 700.dp), colors = manulCardColors(), shape = ManulShapes.medium, border = null) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (editingZoneGroupId == null) (if (hebrew) "אזור מיקום" else "Location zone")
                    else if (hebrew) "עריכת אזור מיקום" else "Edit location zone",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
                OutlinedTextField(zoneName, { zoneName = it }, label = { Text(if (hebrew) "שם אזור" else "Zone name") }, modifier = Modifier.fillMaxWidth())
                Text(if (hebrew) "מקומות באזור" else "Places in this zone", style = MaterialTheme.typography.titleSmall)
                zonePlaces.forEachIndexed { index, place ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (hebrew) "מקום ${index + 1}" else "Place ${index + 1}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        if (zonePlaces.size > 1) {
                            TextButton(onClick = { zonePlaces = zonePlaces.filterIndexed { i, _ -> i != index } }) { Text(if (hebrew) "מחיקה" else "Delete") }
                        }
                    }
                    IsraelMapPicker(
                        hebrew = hebrew,
                        latitude = place.latitude,
                        longitude = place.longitude,
                        radiusMeters = place.radiusMeters,
                        placeLabel = place.label,
                        onPoint = { lat, lon, label ->
                            zonePlaces = zonePlaces.mapIndexed { i, old ->
                                if (i == index) old.copy(
                                    latitude = lat,
                                    longitude = lon,
                                    label = label,
                                    locationChosen = true,
                                ) else old
                            }
                            if (zoneName.isBlank() && label.isNotBlank()) zoneName = label
                        },
                        onRadius = { radius ->
                            zonePlaces = zonePlaces.mapIndexed { i, old ->
                                if (i == index) old.copy(radiusMeters = radius) else old
                            }
                        },
                    )
                }
                TextButton(onClick = { zonePlaces = zonePlaces + ZonePlaceDraft() }) {
                    Text(if (hebrew) "+ הוסף מקום" else "+ Add place")
                }
                AppPickerButton(zonePackages.parsePackageList().size, hebrew) { picker = "zone" }
                Text(if (hebrew) "התנהגות האפליקציות באזור" else "App behavior in this zone")
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = zoneAppPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
                        onClick = { zoneAppPolicy = ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE },
                        label = { Text(if (hebrew) "פתוחות רק באזור הזה" else "Open only in this zone") },
                    )
                    FilterChip(
                        selected = zoneAppPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE,
                        onClick = { zoneAppPolicy = ScheduledAppPolicy.BLOCK_DURING_RANGE },
                        label = { Text(if (hebrew) "סגורות באזור הזה" else "Closed in this zone") },
                    )
                }
                if (zoneAppPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE) {
                    Text(
                        if (hebrew) "✓ מצב פתוח אוטומטי באזור הזה — באמת לא יוסתרו ולא יושבתו."
                        else "✓ Automatic open mode in this zone — truly not hidden or disabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ManulPalette.success,
                        fontWeight = FontWeight.Bold,
                    )
                } else {
                Text(if (hebrew) "איך להחיל את החסימה" else "How to apply the restriction")
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = zoneAppAction == ScheduledAppAction.HIDE,
                        onClick = { zoneAppAction = ScheduledAppAction.HIDE },
                        label = { Text(if (hebrew) "הסתרה" else "Hide app") },
                    )
                    FilterChip(
                        selected = zoneAppAction == ScheduledAppAction.DISABLE,
                        onClick = { zoneAppAction = ScheduledAppAction.DISABLE },
                        label = { Text(if (hebrew) "השבתה זמנית" else "Temporarily disable") },
                    )
                }
                Text(
                    if (hebrew) {
                        val where = if (zoneAppPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE) "בתוך האזור" else "מחוץ לאזור"
                        val action = if (zoneAppAction == ScheduledAppAction.HIDE) "יוסתרו" else "יושבתו זמנית"
                        "האפליקציות $action $where, וביציאה מהמצב יוחזר המצב הקודם שלהן."
                    } else {
                        val where = if (zoneAppPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE) "inside the zone" else "outside the zone"
                        val action = if (zoneAppAction == ScheduledAppAction.HIDE) "are hidden" else "are temporarily suspended"
                        "Selected apps $action $where, then their previous state is restored."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                }
                Text(if (hebrew) "מצב בית באזור" else "Home mode in this zone")
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        null to if (hebrew) "השאר מצב קיים" else "Keep current mode",
                        ScheduledHomeMode.NORMAL.name to if (hebrew) "רגיל" else "Normal",
                        ScheduledHomeMode.CONSOLE.name to if (hebrew) "קונסולה" else "Console",
                        ScheduledHomeMode.MULTI_KIOSK.name to if (hebrew) "קיוסק מרובה" else "Multi kiosk",
                        ScheduledHomeMode.SINGLE_KIOSK.name to if (hebrew) "קיוסק יחיד" else "Single kiosk",
                    ).filter { (it.first == null || it.first == ScheduledHomeMode.NORMAL.name) ||
                        (it.first == ScheduledHomeMode.CONSOLE.name && consoleModeOptionVisible) ||
                        (it.first == ScheduledHomeMode.MULTI_KIOSK.name && multiKioskOptionVisible) ||
                        (it.first == ScheduledHomeMode.SINGLE_KIOSK.name && singleKioskOptionVisible) }
                        .forEach { (mode, label) ->
                            FilterChip(selected = zoneHomeMode == mode, onClick = { zoneHomeMode = mode }, label = { Text(label) })
                        }
                }
                if (zoneHomeMode != null && zoneHomeMode != ScheduledHomeMode.NORMAL.name && when (zoneHomeMode) { ScheduledHomeMode.CONSOLE.name -> consoleModeOptionVisible; ScheduledHomeMode.MULTI_KIOSK.name -> multiKioskOptionVisible; ScheduledHomeMode.SINGLE_KIOSK.name -> singleKioskOptionVisible; else -> false }) {
                    FloatingMenuIconsButton(preferences, hebrew, zoneHomeMode)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (hebrew) "סלולר בלבד, בלי Wi-Fi" else "Cellular only, no Wi-Fi")
                        Text(if (hebrew) "האזור יזוהה לפי תאי הסלולר שנקלטים כאן בעת השמירה, גם בלי מיקום רגיל. בחלק מהמכשירים אנדרואיד לא נותן תא כשמיקום כבוי." else "Zone is detected by cellular cells captured here on save, without regular location. Some devices hide cell identity while Location is off.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = zoneCellOnly, colors = manulSwitchColors(), onCheckedChange = { zoneCellOnly = it })
                }
                Text(if (hebrew) "ימים פעילים" else "Active days", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    hebrewDayOrder.forEach { day ->
                        val selected = day in zoneDays
                        Box(
                            Modifier.weight(1f).aspectRatio(1f)
                                .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                                .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                                .toggleable(value = selected, role = Role.Checkbox) {
                                    zoneDays = if (it) zoneDays + day else zoneDays - day
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (hebrew) hebrewDay(day) else day.name.take(3),
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (hebrew) "שעות פעילות" else "Active hours")
                        Text(
                            if (zoneActiveHoursEnabled) {
                                if (hebrew) "האזור יפעל רק בשעות שנבחרו" else "The zone applies only during the selected hours"
                            } else if (hebrew) "כבוי: האזור פעיל תמיד" else "Off: the zone is always active",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(checked = zoneActiveHoursEnabled, colors = manulSwitchColors(), onCheckedChange = { zoneActiveHoursEnabled = it })
                }
                if (zoneActiveHoursEnabled) {
                    zoneRanges.forEachIndexed { index, range ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            ZoneTimeField(
                                label = if (hebrew) "התחלה" else "Start",
                                value = range.first,
                                modifier = Modifier.weight(1f),
                            ) { zoneTimePickerTarget = index to true }
                            ZoneTimeField(
                                label = if (hebrew) "סיום" else "End",
                                value = range.second,
                                modifier = Modifier.weight(1f),
                            ) { zoneTimePickerTarget = index to false }
                            if (zoneRanges.size > 1) {
                                TextButton(onClick = { zoneRanges = zoneRanges.filterIndexed { i, _ -> i != index } }) { Text(if (hebrew) "מחיקה" else "Delete") }
                            }
                        }
                    }
                    if (zoneRanges.any { it.first == "00:00" && it.second == "00:00" }) {
                        Text(
                            if (hebrew) "00:00–00:00 פירושו כל היום בימים שנבחרו."
                            else "00:00-00:00 means all day on the selected days.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    TextButton(onClick = { zoneRanges = zoneRanges + ("22:00" to "07:00") }) {
                        Text(if (hebrew) "+ הוסף טווח שעות" else "+ Add time range")
                    }
                }
            }
            // Approve/save is always visible, never buried in the scroll.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showZoneEditor = false }) { Text(if (hebrew) "ביטול" else "Cancel") }
                Button(modifier = Modifier.weight(1f), onClick = {
                    try {
                        require(zoneName.isNotBlank()) { if (hebrew) "יש לתת שם לאזור." else "Give the zone a name." }
                        require(zonePlaces.isNotEmpty()) { if (hebrew) "יש להוסיף לפחות מקום אחד." else "Add at least one place." }
                        require(zonePlaces.all { it.locationChosen }) {
                            if (hebrew) "יש לבחור מיקום במפה או בחיפוש עבור כל מקום לפני השמירה."
                            else "Choose a map or search location for every place before saving."
                        }
                        val parsedRanges = zoneRanges.map { (startText, endText) ->
                            val start = parseMinuteOfDay(startText)
                            val end = parseMinuteOfDay(endText)
                            require(start != end || start == 0) {
                                if (hebrew) "שעת ההתחלה והסיום זהות. שנו אחת מהן, או בחרו 00:00–00:00 כדי שזה יהיה כל היום."
                                else "Start and end are the same. Change one, or choose 00:00-00:00 for all day."
                            }
                            start to end
                        }.distinct()
                        require(zoneDays.isNotEmpty()) { if (hebrew) "בחרו לפחות יום אחד." else "Choose at least one day." }
                        require(!zoneActiveHoursEnabled || parsedRanges.isNotEmpty()) {
                            if (hebrew) "יש להוסיף לפחות טווח שעות אחד." else "Add at least one time range."
                        }
                        val groupId = editingZoneGroupId ?: UUID.randomUUID().toString()
                        val hasLocationPermission =
                            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                                (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q ||
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)
                        val locationServicesEnabled = if (editingZoneEnabled && hasLocationPermission) {
                            runCatching { GeofenceAutomation.syncLocationLock(context, 1) }
                                .getOrDefault(false)
                        } else {
                            hasLocationServices()
                        }
                        val savedEnabled = editingZoneEnabled && hasLocationPermission && (locationServicesEnabled || zoneCellOnly)
                        val firstRange = parsedRanges.firstOrNull() ?: (22 * 60 to 7 * 60)
                        val newZones = zonePlaces.map { place ->
                            require(place.latitude.isFinite() && place.latitude in -90.0..90.0)
                            require(place.longitude.isFinite() && place.longitude in -180.0..180.0)
                            require(place.radiusMeters.isFinite() && place.radiusMeters in 100f..100_000f)
                            GeofenceZoneEntity(
                                id = place.id,
                                name = zoneName.trim(),
                                latitude = place.latitude,
                                longitude = place.longitude,
                                radiusMeters = place.radiusMeters,
                                packageNames = zonePackages.parsePackageList().encodePackageList(),
                                homeMode = zoneHomeMode,
                                presetId = null,
                                enabled = savedEnabled,
                                activeHoursEnabled = zoneActiveHoursEnabled,
                                activeStartMinute = firstRange.first,
                                activeEndMinute = firstRange.second,
                                groupId = groupId,
                                activeRanges = encodeActiveRanges(parsedRanges),
                                appPolicy = zoneAppPolicy.name,
                                appAction = zoneAppAction.name,
                                daysMask = zoneDays.fold(0) { mask, day -> mask or (1 shl (day.value - 1)) },
                            )
                        }
                        scope.launch {
                            try {
                                app.database.geofenceZoneDao().saveGroup(groupId, newZones)
                                preferences.edit()
                                    .putBoolean(CellZoneManager.enabledKey(groupId), zoneCellOnly)
                                    .putStringSet(CellZoneManager.prefKey(groupId), if (zoneCellOnly) CellZoneManager.currentCells(context) else emptySet())
                                    .apply()
                                runCatching {
                                    GeofenceAutomation.syncLocationLock(
                                        context,
                                        zones.count { it.effectiveGroupId != groupId && it.enabled } +
                                            newZones.count { it.enabled },
                                    )
                                }
                                val oldGroup = zones.filter { it.effectiveGroupId == groupId }
                                val oldById = oldGroup.associateBy { it.id }
                                val newIds = newZones.mapTo(mutableSetOf()) { it.id }
                                val removedIds = oldGroup.mapTo(mutableSetOf()) { it.id } - newIds
                                // A place whose coordinates/radius changed is a new fence.
                                // Clear only that place's old inside-state; Play services'
                                // INITIAL_TRIGGER_ENTER will mark it active again if the
                                // device is actually inside the updated boundary.
                                val changedFenceIds = newZones.mapNotNullTo(mutableSetOf()) { updated ->
                                    val previous = oldById[updated.id]
                                    updated.id.takeIf {
                                        previous == null ||
                                            previous.latitude != updated.latitude ||
                                            previous.longitude != updated.longitude ||
                                            previous.radiusMeters != updated.radiusMeters
                                    }
                                }
                                val activeIdsToClear = if (savedEnabled) {
                                    removedIds + changedFenceIds
                                } else {
                                    newIds + removedIds
                                }
                                if (activeIdsToClear.isNotEmpty()) {
                                    val active = preferences.getStringSet(
                                        GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet(),
                                    ).orEmpty() - activeIdsToClear
                                    preferences.edit()
                                        .putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, active)
                                        .apply()
                                }
                                val wasEnabled = editingZoneEnabled
                                showZoneEditor = false
                                editingZoneGroupId = null
                                editingZoneEnabled = false
                                zoneName = ""
                                zonePlaces = listOf(ZonePlaceDraft())
                                zonePackages = ""
                                zoneHomeMode = null
                                zoneAppPolicy = ScheduledAppPolicy.BLOCK_DURING_RANGE
                                zoneAppAction = ScheduledAppAction.DISABLE
                                zoneActiveHoursEnabled = false
                                zoneDays = DayOfWeek.values().toSet()
                                zoneRanges = listOf("22:00" to "07:00")
                                status = when {
                                    savedEnabled -> if (hebrew) "אזור המיקום נשמר ופעיל." else "Location zone saved and on."
                                    wasEnabled && !hasLocationPermission ->
                                        if (hebrew) "האזור נשמר כבוי — חסרה הרשאת מיקום תמיד." else "Zone saved off — background location permission is missing."
                                    wasEnabled && !locationServicesEnabled ->
                                        if (hebrew) "האזור נשמר כבוי — יש להפעיל את שירותי המיקום במכשיר ואז להפעיל אותו מחדש."
                                        else "Zone saved off — turn on device Location services, then enable the zone again."
                                    else -> if (hebrew) "האזור נשמר כבוי — הפעילו אותו במתג." else "Zone saved off — turn it on with the switch."
                                }
                                if (!savedEnabled) {
                                    StageTenAutomation.releaseSourcePackages(
                                        app, RestrictionSource.GEOFENCE, HiddenAppSources.GEOFENCE,
                                        newZones.firstOrNull()?.packageNames.parsePackageList(),
                                    )
                                }
                                if (hasLocationPermission) {
                                    val updatedZones = zones.filter { it.effectiveGroupId != groupId && it.enabled } +
                                        newZones.filter { it.enabled }
                                    runCatching { GeofenceAutomation.replaceZones(context, updatedZones) }
                                        .onFailure { status = it.localizedMessage ?: "Could not register geofence." }
                                }
                                refreshAutomation()
                            } catch (error: Exception) {
                                status = error.localizedMessage ?: "Could not save zone."
                            }
                        }
                    } catch (error: Exception) {
                        status = error.localizedMessage ?: "Invalid geofence."
                    }
                }) { Text(if (hebrew) "אישור ושמירת אזור" else "Approve and save zone") }
            }
            }
            }
        }
        }
        }
        if (!quotaOnly) {
            // Ordered summary at the bottom: every marked (enabled)
            // management item on its own row, clearly running now or
            // waiting for its time/place.
            val summaryActiveScheduleIds = activeScheduleIdsUi
            val summaryZoneGoverned = zoneGovernedPackagesUi
            val summaryScheduleGoverned = scheduleGovernedPackagesUi
            val summaryRows = buildList {
                schedules.filter { it.schedule.enabled }.forEach { stored ->
                    val rule = runCatching { stored.toWeeklyScheduleRule() }.getOrNull()
                    val policyText = if (rule?.appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE) {
                        if (hebrew) "פתוחות רק בזמן הזה" else "Open only during this time"
                    } else if (hebrew) "סגורות בזמן הזה" else "Closed during this time"
                    add(Triple(
                        stored.schedule.name.ifBlank { if (hebrew) "לוח ${stored.schedule.id}" else "Schedule ${stored.schedule.id}" },
                        (if (hebrew) "לוח זמנים · " else "Schedule · ") + policyText,
                        rule != null && isScheduleDecisionActiveNow(
                            priority = timeLocationPriority,
                            packages = rule.packages,
                            scheduleWindowActive = stored.schedule.id in summaryActiveScheduleIds,
                            scheduleBlockingNow = rule.isBlockingNow(
                                stored.schedule.id in summaryActiveScheduleIds,
                            ),
                            zoneGovernedPackages = summaryZoneGoverned,
                            zoneActivePackages = zoneActivePackagesUi,
                        ),
                    ))
                }
                zones.filter { it.enabled }.groupBy { it.effectiveGroupId }.values.forEach { group ->
                    val first = group.first()
                    val policyText = if (first.appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE.name) {
                        if (hebrew) "פתוחות רק באזור הזה" else "Open only in this zone"
                    } else if (hebrew) "סגורות באזור הזה" else "Closed in this zone"
                    val zonePackages = first.packageNames.parsePackageList()
                    add(Triple(
                        first.name,
                        (if (hebrew) "מיקום · " else "Location · ") + policyText,
                        isZoneDecisionActiveNow(
                            priority = timeLocationPriority,
                            packages = zonePackages,
                            zoneActivePackages = zoneActivePackagesUi,
                            scheduleGovernedPackages = summaryScheduleGoverned,
                            scheduleActivePackages = scheduleActivePackagesUi,
                        ),
                    ))
                }
                quotas.filter { it.enabled }.forEach { quota ->
                    add(Triple(
                        quota.name,
                        if (hebrew) "מכסת זמן · ${quota.allowanceMinutes / 60} שעות ו-${quota.allowanceMinutes % 60} דקות ביום"
                        else "Quota · ${quota.allowanceMinutes / 60}h ${quota.allowanceMinutes % 60}m per day",
                        true,
                    ))
                }
                presets.filter { it.id == activePresetId }.forEach { preset ->
                    add(Triple(preset.name, if (hebrew) "מצב אישי" else "Personal mode", true))
                }
            }
            Text(
                if (hebrew) "כל ניהול הזמנים שסומן" else "All marked time management",
                style = MaterialTheme.typography.titleMedium,
            )
            if (summaryRows.isEmpty()) {
                Text(
                    if (hebrew) "אין ניהול זמן מסומן כרגע." else "No time management is marked right now.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            summaryRows.forEach { (rowName, rowDetail, runningNow) ->
                Card(
                    Modifier.fillMaxWidth(),
                    colors = manulCardColors(),
                    shape = ManulShapes.large,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(rowName, style = MaterialTheme.typography.titleMedium)
                            Text(rowDetail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        ScheduleStatusBadge(enabled = true, activeNow = runningNow, hebrew = hebrew)
                    }
                }
            }
        }
        TextButton(onClick = {
            refreshAutomation()
            usagePermission = hasUsageAccess(context)
        }) {
            Text(
                when {
                    quotaOnly && hebrew -> "רענון מכסות ואזעקות"
                    quotaOnly -> "Refresh quotas and alarms"
                    hebrew -> "רענון לוחות ואזעקות"
                    else -> "Refresh schedules and alarms"
                },
            )
        }
    
        }
    }
    zoneTimePickerTarget?.let { (rangeIndex, isStart) ->
        if (rangeIndex in zoneRanges.indices) {
            AnalogTimePickerDialog(
                initialTime = if (isStart) zoneRanges[rangeIndex].first else zoneRanges[rangeIndex].second,
                hebrew = hebrew,
                onDismiss = { zoneTimePickerTarget = null },
                onConfirm = { selectedTime ->
                    zoneRanges = zoneRanges.mapIndexed { i, range ->
                        when {
                            i != rangeIndex -> range
                            isStart -> selectedTime to range.second
                            else -> range.first to selectedTime
                        }
                    }
                    zoneTimePickerTarget = null
                },
            )
        } else {
            zoneTimePickerTarget = null
        }
    }
    picker?.let { target ->
        val selected = when (target) {
            "weekly" -> selectedPackages
            "launcher" -> launcherPackages
            "quota" -> quotaPackages.parsePackageList()
            else -> zonePackages.parsePackageList()
        }
        AppPickerDialog(
            context = context,
            apps = apps,
            selected = selected,
            hebrew = hebrew,
            // Weekly schedules and quotas are time management: permanently
            // disabled apps are not offered there, but an app already in
            // another schedule always stays visible (with a badge) so it
            // can be added here even while that schedule disables it.
            timeManagement = target != "zone",
            permanentlyDisabledPackages = PolicyEnforcementManager.sourcePackages(
                preferences, RestrictionSource.DISABLED,
            ),
            otherSchedulePackages = schedules
                .filter { target != "weekly" || it.schedule.id != editingScheduleId }
                .flatMapTo(mutableSetOf()) { stored -> stored.apps.map { it.packageName } },
            scheduleDisabledPackages = PolicyEnforcementManager.sourcePackages(
                preferences, RestrictionSource.SCHEDULE,
            ),
            onDismiss = { picker = null },
        ) { updated ->
            when (target) {
                "weekly" -> selectedPackages = updated
                "launcher" -> launcherPackages = updated
                "quota" -> quotaPackages = updated.encodePackageList()
                else -> zonePackages = updated.encodePackageList()
            }
            picker = null
        }
    }
}

private fun formatMinuteOfDay(minute: Int): String =
    "%02d:%02d".format((minute / 60).coerceIn(0, 23), (minute % 60).coerceIn(0, 59))

private fun parseMinuteOfDay(value: String): Int {
    val parts = value.split(":")
    require(parts.size == 2) { "Invalid time." }
    val hour = parts[0].toInt()
    val minute = parts[1].toInt()
    require(hour in 0..23 && minute in 0..59) { "Invalid time." }
    return hour * 60 + minute
}

/** Clock-wheel time field: tap opens the analog picker, never typing. */
@Composable
private fun ZoneTimeField(label: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .border(1.dp, MaterialTheme.colorScheme.outline, ManulShapes.extraSmall)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * Floating-menu icon picker, identical to the one in kiosk settings
 * (StageNineScreens): same catalog and same `stage9_qs_tile_*`
 * preferences, so both places always agree. Shown in time management
 * only when a console/kiosk mode is selected, not Normal / No change.
 * Only icons switched on here appear in the floating menu inside the
 * mode; anything left off never appears.
 */
@Composable
private fun FloatingMenuIconsButton(
    preferences: android.content.SharedPreferences,
    hebrew: Boolean,
    mode: String?,
) {
    var showFloatingIcons by remember { mutableStateOf(false) }
    var floatingIconsRevision by remember { mutableIntStateOf(0) }
    val enabledFloatingCount = remember(floatingIconsRevision, mode) {
        enabledKioskFloatingIcons(preferences, mode).size
    }
    Text(
        if (hebrew) {
            "כפתורים למצב הזה בלבד, חלים מיד. רק כפתור שהופעל כאן יופיע בתוך המצב; מה שלא הופעל לא יופיע."
        } else {
            "Buttons for this mode only, applied at once. Only buttons switched on here appear inside the mode; anything left off never appears."
        },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
    OutlinedButton(
        onClick = { showFloatingIcons = true },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            if (hebrew) "הוספת אייקונים לתפריט הצף ($enabledFloatingCount פעילים)"
            else "Add icons to the floating menu ($enabledFloatingCount on)",
        )
    }
    if (showFloatingIcons) {
        FloatingIconsDraftDialog(
            preferences = preferences,
            hebrew = hebrew,
            checkboxMode = false,
            controlsOnRight = true,
            detail = if (hebrew) "יופיע בתפריט הצף ובתריס בתוך המצב."
            else "Appears in the floating menu and shade inside the mode.",
            onDismiss = { showFloatingIcons = false },
            onCommitted = { floatingIconsRevision++ },
            mode = mode,
        )
    }
}

/**
 * One large selectable priority card. The selected card gets a thick
 * green frame and a green ✓ pill; the other stays quiet gray. Text
 * wraps inside the card so it fits small and large screens alike.
 */
@Composable
private fun PriorityChoiceCard(
    modifier: Modifier = Modifier,
    title: String,
    detail: String,
    selected: Boolean,
    hebrew: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        colors = if (selected) {
            CardDefaults.cardColors(containerColor = ManulPalette.success.copy(alpha = 0.18f))
        } else {
            manulCardColors()
        },
        shape = ManulShapes.large,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (selected) {
                Row(
                    modifier = Modifier
                        .background(ManulPalette.success, RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (hebrew) "✓ נבחר" else "✓ Selected",
                        style = MaterialTheme.typography.labelSmall,
                        color = ManulPalette.onPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ScheduleSection(
    title: String,
    count: Int,
    expanded: Boolean,
    onClick: () -> Unit,
    showHeader: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    // No outer frame around the section: only the inner cards are
    // framed, so there is never a double border on screen.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showHeader) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                Text("$count  ${if (expanded) "▴" else "▾"}", color = MaterialTheme.colorScheme.primary)
            }
        }
        if (expanded) content()
    }
}

@Composable
private fun AppPickerButton(
    count: Int,
    hebrew: Boolean,
    label: String? = null,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick) {
        Text(
            (label ?: if (hebrew) "בחר אפליקציות" else "Choose apps") +
                if (hebrew) " ($count נבחרו)" else " ($count selected)",
        )
    }
}

@Composable
private fun AppPickerDialog(
    context: Context,
    apps: List<LauncherApp>,
    selected: Set<String>,
    hebrew: Boolean,
    timeManagement: Boolean = false,
    permanentlyDisabledPackages: Set<String> = emptySet(),
    otherSchedulePackages: Set<String> = emptySet(),
    scheduleDisabledPackages: Set<String> = emptySet(),
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    // Keep ordinary system apps (including Google apps) selectable.
    // Exclude only packages that the central policy guard identifies as
    // essential for the device to function.
    val essentialPackages = remember(apps, context) {
        apps.asSequence()
            .filter { isEssentialPackage(context, it.packageName) }
            .map { it.packageName }
            .toSet()
    }
    // Snapshot map: toggling / select-all is O(1) per app and only
    // the changed rows recompose, instead of copying a whole set and
    // recomposing the dialog on every tap.
    val checked = remember(selected, essentialPackages, timeManagement, permanentlyDisabledPackages) {
        androidx.compose.runtime.mutableStateMapOf<String, Boolean>().apply {
            (selected - essentialPackages -
                if (timeManagement) permanentlyDisabledPackages else emptySet())
                .forEach { put(it, true) }
        }
    }
    // Show only apps that have a real launcher icon, plus Android's
    // system file picker. Keep already-selected non-launcher packages
    // visible so an existing schedule can still be edited or cleared.
    // In time management, permanently disabled apps are never offered,
    // while apps from another schedule stay visible even when that
    // schedule currently disables them (no launch intent then).
    val eligiblePackages = remember(
        apps, selected, context, timeManagement,
        permanentlyDisabledPackages, otherSchedulePackages,
    ) {
        val fileManagerPackages = setOf(
            "com.android.documentsui",
            "com.google.android.documentsui",
        )
        apps.asSequence()
            .filter { app ->
                val hasLaunchIntent = app.packageName in fileManagerPackages ||
                    runCatching {
                        context.packageManager.getLaunchIntentForPackage(app.packageName) != null
                    }.getOrDefault(false)
                if (timeManagement) {
                    isVisibleInTimeManagementPicker(
                        packageName = app.packageName,
                        permanentlyDisabledPackages = permanentlyDisabledPackages,
                        otherSchedulePackages = otherSchedulePackages,
                        selectedPackages = selected,
                        hasLaunchIntent = hasLaunchIntent,
                    )
                } else {
                    app.packageName in selected || hasLaunchIntent
                }
            }
            .map { it.packageName }
            .toSet()
    }
    val matching = remember(apps, query, essentialPackages, eligiblePackages) {
        apps.filter { app ->
            app.packageName in eligiblePackages &&
                app.packageName !in essentialPackages &&
                (app.label.contains(query, true) || app.packageName.contains(query, true))
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (hebrew) "בחר אפליקציות" else "Choose apps") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text(if (hebrew) "חיפוש אפליקציות" else "Search apps") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { matching.forEach { checked[it.packageName] = true } }) {
                        Text(if (hebrew) "סמן הכול" else "Select all")
                    }
                    TextButton(onClick = { checked.clear() }) {
                        Text(if (hebrew) "נקה" else "Clear")
                    }
                    Text(
                        if (hebrew) "${checked.size} נבחרו" else "${checked.size} selected",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    items(matching, key = { it.packageName }) { item ->
                        Row(
                            Modifier.fillMaxWidth().toggleable(checked[item.packageName] == true, role = Role.Checkbox) {
                                if (it) checked[item.packageName] = true else checked.remove(item.packageName)
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LauncherAppIcon(item, Modifier.size(40.dp))
                            Column(
                                Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    item.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    item.packageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val showBadges = item.hidden ||
                                    (timeManagement && item.packageName in scheduleDisabledPackages) ||
                                    (timeManagement && item.packageName in otherSchedulePackages)
                                if (showBadges) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (item.hidden) HiddenAppBadge(hebrew)
                                        if (timeManagement && item.packageName in scheduleDisabledPackages) {
                                            DisabledAppBadge(hebrew)
                                        }
                                        if (timeManagement && item.packageName in otherSchedulePackages) {
                                            Box(
                                                Modifier
                                                    .background(
                                                        MaterialTheme.colorScheme.primaryContainer,
                                                        RoundedCornerShape(6.dp),
                                                    )
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                            ) {
                                                Text(
                                                    if (hebrew) "כבר בניהול זמנים אחר" else "In another schedule",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Checkbox(checked[item.packageName] == true, onCheckedChange = null)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(checked.keys.toSet()) }) { Text(if (hebrew) "אישור" else "Confirm") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (hebrew) "ביטול" else "Cancel") } },
    )
}

@Composable
private fun OutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    placeholder: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    MaterialOutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        singleLine = singleLine,
        placeholder = placeholder,
        isError = isError,
        keyboardOptions = keyboardOptions,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = ManulPalette.text,
            unfocusedTextColor = ManulPalette.text,
            focusedContainerColor = ManulPalette.secondary,
            unfocusedContainerColor = ManulPalette.secondary,
            focusedBorderColor = ManulPalette.secondaryBorder,
            unfocusedBorderColor = ManulPalette.border,
            focusedLabelColor = ManulPalette.secondaryBorder,
            unfocusedLabelColor = ManulPalette.secondary,
            cursorColor = ManulPalette.secondaryBorder,
        ),
    )
}

private fun hasUsageAccess(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
    return appOps.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName) ==
        android.app.AppOpsManager.MODE_ALLOWED
}

private fun hebrewDay(day: DayOfWeek): String = when (day) {
    DayOfWeek.SUNDAY -> "א׳"
    DayOfWeek.MONDAY -> "ב׳"
    DayOfWeek.TUESDAY -> "ג׳"
    DayOfWeek.WEDNESDAY -> "ד׳"
    DayOfWeek.THURSDAY -> "ה׳"
    DayOfWeek.FRIDAY -> "ו׳"
    DayOfWeek.SATURDAY -> "ש׳"
}

private val hebrewDayOrder = listOf(
    DayOfWeek.SUNDAY,
    DayOfWeek.MONDAY,
    DayOfWeek.TUESDAY,
    DayOfWeek.WEDNESDAY,
    DayOfWeek.THURSDAY,
    DayOfWeek.FRIDAY,
    DayOfWeek.SATURDAY,
)

private data class CityPlace(
    val hebrewName: String,
    val englishName: String,
    val latitude: Double,
    val longitude: Double,
    val major: Boolean = false,
    val aliases: List<String> = emptyList(),
)

/**
 * Offline Israeli locality catalog for instant search. Coordinates are
 * locality centers; Android Geocoder is used as a fallback for streets
 * and smaller places that are not in this list.
 */
private val israelCities = listOf(
    CityPlace("ירושלים", "Jerusalem", 31.7767, 35.2345, true),
    CityPlace("תל אביב-יפו", "Tel Aviv-Yafo", 32.0853, 34.7818, true, listOf("תל אביב", "יפו", "תא")),
    CityPlace("חיפה", "Haifa", 32.7940, 34.9896, true),
    CityPlace("ראשון לציון", "Rishon LeZion", 31.9730, 34.7925, true),
    CityPlace("פתח תקווה", "Petah Tikva", 32.0840, 34.8878, true, listOf("פת")),
    CityPlace("אשדוד", "Ashdod", 31.8044, 34.6553, true),
    CityPlace("נתניה", "Netanya", 32.3215, 34.8532, true),
    CityPlace("באר שבע", "Beer Sheva", 31.2520, 34.7915, true, listOf("בש")),
    CityPlace("בני ברק", "Bnei Brak", 32.0809, 34.8338, true),
    CityPlace("חולון", "Holon", 32.0117, 34.7748),
    CityPlace("רמת גן", "Ramat Gan", 32.0684, 34.8248),
    CityPlace("אשקלון", "Ashkelon", 31.6688, 34.5743, true),
    CityPlace("רחובות", "Rehovot", 31.8928, 34.8113),
    CityPlace("בת ים", "Bat Yam", 32.0171, 34.7454),
    CityPlace("הרצליה", "Herzliya", 32.1624, 34.8447),
    CityPlace("כפר סבא", "Kfar Saba", 32.1782, 34.9076),
    CityPlace("חדרה", "Hadera", 32.4340, 34.9197, true),
    CityPlace("מודיעין-מכבים-רעות", "Modiin", 31.8980, 35.0105, true, listOf("מודיעין")),
    CityPlace("נצרת", "Nazareth", 32.6996, 35.3035, true),
    CityPlace("רמלה", "Ramla", 31.9275, 34.8625),
    CityPlace("לוד", "Lod", 31.9515, 34.8953),
    CityPlace("רעננה", "Raanana", 32.1848, 34.8713),
    CityPlace("נהריה", "Nahariya", 33.0059, 35.0981, true),
    CityPlace("בית שמש", "Beit Shemesh", 31.7470, 34.9880),
    CityPlace("אילת", "Eilat", 29.5577, 34.9519, true),
    CityPlace("עכו", "Acre", 32.9275, 35.0833),
    CityPlace("עפולה", "Afula", 32.6091, 35.2892, true),
    CityPlace("כרמיאל", "Karmiel", 32.9197, 35.2956),
    CityPlace("טבריה", "Tiberias", 32.7940, 35.5300, true),
    CityPlace("צפת", "Safed", 32.9646, 35.4960),
    CityPlace("קרית גת", "Kiryat Gat", 31.6100, 34.7642),
    CityPlace("דימונה", "Dimona", 31.0686, 35.0334),
    CityPlace("ערד", "Arad", 31.2588, 35.2126),
    CityPlace("שדרות", "Sderot", 31.5250, 34.5960),
    CityPlace("נתיבות", "Netivot", 31.4239, 34.5880),
    CityPlace("אופקים", "Ofakim", 31.3145, 34.6202),
    CityPlace("יבנה", "Yavne", 31.8780, 34.7397),
    CityPlace("גדרה", "Gedera", 31.8127, 34.7792),
    CityPlace("קרית אונו", "Kiryat Ono", 32.0631, 34.8553),
    CityPlace("אור יהודה", "Or Yehuda", 32.0294, 34.8570),
    CityPlace("יהוד-מונוסון", "Yehud", 32.0322, 34.8897, aliases = listOf("יהוד")),
    CityPlace("ראש העין", "Rosh HaAyin", 32.0956, 34.9566),
    CityPlace("הוד השרון", "Hod HaSharon", 32.1500, 34.8883),
    CityPlace("רמת השרון", "Ramat HaSharon", 32.1461, 34.8394),
    CityPlace("גבעתיים", "Givatayim", 32.0718, 34.8123),
    CityPlace("קרית ביאליק", "Kiryat Bialik", 32.8277, 35.0844),
    CityPlace("קרית מוצקין", "Kiryat Motzkin", 32.8382, 35.0781),
    CityPlace("קרית ים", "Kiryat Yam", 32.8483, 35.0708),
    CityPlace("קרית אתא", "Kiryat Ata", 32.8089, 35.1100),
    CityPlace("נשר", "Nesher", 32.7717, 35.0396),
    CityPlace("טירת כרמל", "Tirat Carmel", 32.7603, 34.9717),
    CityPlace("יקנעם עילית", "Yokneam Illit", 32.6590, 35.1094, aliases = listOf("יקנעם")),
    CityPlace("מגדל העמק", "Migdal HaEmek", 32.6765, 35.2412),
    CityPlace("נוף הגליל", "Nof HaGalil", 32.7090, 35.3220),
    CityPlace("מעלות-תרשיחא", "Maalot-Tarshiha", 33.0167, 35.2725, aliases = listOf("מעלות")),
    CityPlace("קצרין", "Katzrin", 32.9925, 35.6910),
    CityPlace("בית שאן", "Beit Shean", 32.4975, 35.4969),
    CityPlace("פרדס חנה-כרכור", "Pardes Hanna-Karkur", 32.4736, 34.9698, aliases = listOf("פרדס חנה", "כרכור")),
    CityPlace("זכרון יעקב", "Zikhron Yaakov", 32.5733, 34.9533),
    CityPlace("בנימינה-גבעת עדה", "Binyamina", 32.5142, 34.9456, aliases = listOf("בנימינה")),
    CityPlace("אור עקיבא", "Or Akiva", 32.5083, 34.9170),
    CityPlace("חריש", "Harish", 32.4597, 35.0414),
    CityPlace("קרית מלאכי", "Kiryat Malakhi", 31.7300, 34.7460),
    CityPlace("מזכרת בתיה", "Mazkeret Batya", 31.8528, 34.8436),
    CityPlace("שהם", "Shoham", 31.9975, 34.9431),
    CityPlace("אלעד", "Elad", 32.0520, 34.9510),
    CityPlace("אריאל", "Ariel", 32.1060, 35.1720),
    CityPlace("מעלה אדומים", "Maale Adumim", 31.7770, 35.2980),
    CityPlace("ביתר עילית", "Beitar Illit", 31.6970, 35.1180),
    CityPlace("מודיעין עילית", "Modiin Illit", 31.9320, 35.0410),
    CityPlace("גבעת שמואל", "Givat Shmuel", 32.0780, 34.8470),
    CityPlace("רהט", "Rahat", 31.3920, 34.7540),
    CityPlace("אום אל-פחם", "Umm al-Fahm", 32.5160, 35.1530),
    CityPlace("סחנין", "Sakhnin", 32.8640, 35.2970),
    CityPlace("שפרעם", "Shfaram", 32.8050, 35.1700),
    CityPlace("טמרה", "Tamra", 32.8530, 35.1990),
    CityPlace("טייבה", "Tayibe", 32.2660, 35.0090),
    CityPlace("קלנסווה", "Qalansawe", 32.2890, 34.9800),
    CityPlace("כפר קאסם", "Kfar Qasim", 32.1140, 34.9760),
    CityPlace("גני תקווה", "Ganei Tikva", 32.0620, 34.8740),
    CityPlace("סביון", "Savyon", 32.0450, 34.8810),
    CityPlace("כוכב יאיר", "Kokhav Yair", 32.2140, 34.9980),
    CityPlace("קדימה-צורן", "Kadima-Tzoran", 32.2790, 34.9170, aliases = listOf("קדימה", "צורן")),
    CityPlace("תל מונד", "Tel Mond", 32.2510, 34.9190),
    CityPlace("אבן יהודה", "Even Yehuda", 32.2710, 34.8870),
    CityPlace("פרדסיה", "Pardesiya", 32.3000, 34.9140),
    CityPlace("כפר יונה", "Kfar Yona", 32.3170, 34.9380),
    CityPlace("גן יבנה", "Gan Yavne", 31.7870, 34.7070),
    CityPlace("קרית עקרון", "Kiryat Ekron", 31.8640, 34.8230),
    CityPlace("נס ציונה", "Ness Ziona", 31.9290, 34.7990),
    CityPlace("באר יעקב", "Beer Yaakov", 31.9410, 34.8370),
    CityPlace("מצפה רמון", "Mitzpe Ramon", 30.6100, 34.8010),
    CityPlace("ירוחם", "Yeruham", 30.9880, 34.9310),
    CityPlace("קרית שמונה", "Kiryat Shmona", 33.2070, 35.5720, true),
    CityPlace("חצור הגלילית", "Hatzor HaGlilit", 32.9820, 35.5440),
    CityPlace("ראש פינה", "Rosh Pinna", 32.9690, 35.5420),
    CityPlace("מטולה", "Metula", 33.2790, 35.5770),
)

private fun normalizePlaceSearch(value: String): String = value
    .lowercase(Locale.ROOT)
    .replace("״", "").replace("\"", "").replace("׳", "").replace("'", "")
    .replace("-", " ").replace(Regex("\\s+"), " ").trim()

private fun loadIsraelLocalities(context: Context): List<CityPlace> {
    val fromAsset = runCatching {
        context.assets.open("israel_localities.tsv").bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { line ->
                val parts = line.split("\t")
                if (parts.size < 5) return@mapNotNull null
                val lat = parts[2].toDoubleOrNull() ?: return@mapNotNull null
                val lon = parts[3].toDoubleOrNull() ?: return@mapNotNull null
                CityPlace(
                    hebrewName = parts[0],
                    englishName = parts[1],
                    latitude = lat,
                    longitude = lon,
                    major = parts[4] == "1",
                    aliases = parts.getOrNull(5).orEmpty().split(";").filter { it.isNotBlank() },
                )
            }.toList()
        }
    }.getOrDefault(emptyList())
    if (fromAsset.isEmpty()) return israelCities
    // Keep the hand-curated aliases/major flags, add every other locality.
    val known = israelCities.map { normalizePlaceSearch(it.hebrewName) }.toSet()
    return israelCities + fromAsset.filter { normalizePlaceSearch(it.hebrewName) !in known }
}

private fun searchIsraelCities(query: String, catalog: List<CityPlace> = israelCities): List<CityPlace> {
    val normalized = normalizePlaceSearch(query)
    if (normalized.length < 2) return emptyList()
    return catalog.mapNotNull { city ->
        val names = listOf(city.hebrewName, city.englishName) + city.aliases
        val score = names.minOfOrNull { name ->
            val candidate = normalizePlaceSearch(name)
            when {
                candidate == normalized -> 0
                candidate.startsWith(normalized) -> 1
                candidate.split(" ").any { it.startsWith(normalized) } -> 2
                candidate.contains(normalized) -> 3
                else -> Int.MAX_VALUE
            }
        } ?: Int.MAX_VALUE
        if (score == Int.MAX_VALUE) null else score to city
    }.sortedWith(compareBy<Pair<Int, CityPlace>> { it.first }.thenBy { it.second.hebrewName })
        .take(8).map { it.second }
}

private data class PlaceSuggestion(val label: String, val latitude: Double, val longitude: Double)

/**
 * Search-first location picker: type a city/place and it is identified
 * automatically (offline catalog first, Android Geocoder for addresses
 * and smaller places). The clearer map remains for fine adjustment.
 */
@Composable
private fun IsraelMapPicker(
    hebrew: Boolean,
    latitude: Double,
    longitude: Double,
    radiusMeters: Float,
    placeLabel: String,
    onPoint: (Double, Double, String) -> Unit,
    onRadius: (Float) -> Unit,
) {
    val context = LocalContext.current
    var query by remember(placeLabel) { mutableStateOf(placeLabel) }
    var remoteSuggestions by remember { mutableStateOf<List<PlaceSuggestion>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchMessage by remember { mutableStateOf("") }
    val localityCatalog = remember { loadIsraelLocalities(context) }
    val localSuggestions = remember(query, localityCatalog) { searchIsraelCities(query, localityCatalog) }

    LaunchedEffect(query) {
        remoteSuggestions = emptyList()
        searching = false
        searchMessage = ""
        val text = query.trim()
        // A bare city can use the offline catalog; an address or postal
        // code (which contains digits) must still go to the geocoder so
        // the center can be the exact building, not the city center.
        if (text.length < 3 || (text.none { it.isDigit() } && localSuggestions.any {
                normalizePlaceSearch(it.hebrewName) == normalizePlaceSearch(text) ||
                    normalizePlaceSearch(it.englishName) == normalizePlaceSearch(text)
            })
        ) return@LaunchedEffect
        delay(650)
        if (!Geocoder.isPresent()) return@LaunchedEffect
        searching = true
        val results = withContext(Dispatchers.IO) {
            runCatching {
                @Suppress("DEPRECATION")
                Geocoder(context, if (hebrew) Locale("he", "IL") else Locale("en", "IL"))
                    .getFromLocationName("$text, Israel", 6, 29.3, 34.0, 33.5, 36.1)
                    .orEmpty()
                    .mapNotNull { address ->
                        // Keep the full street/building line and postal
                        // code so the user can verify this is the exact
                        // building before choosing it.
                        val streetLine = address.getAddressLine(0)?.trim().orEmpty()
                        val label = listOfNotNull(
                            streetLine.takeIf { it.isNotBlank() },
                            address.locality?.takeIf { streetLine.isBlank() },
                            address.postalCode?.takeIf { it.isNotBlank() && !streetLine.contains(it) }
                                ?.let { if (hebrew) "מיקוד $it" else "Postal code $it" },
                        ).distinct().joinToString(", ").ifBlank { text }
                        PlaceSuggestion(label, address.latitude, address.longitude)
                    }
                    .distinctBy { "${it.label}|${it.latitude}|${it.longitude}" }
            }.getOrDefault(emptyList())
        }
        searching = false
        remoteSuggestions = results
        if (results.isEmpty() && localSuggestions.isEmpty()) {
            searchMessage = if (hebrew) "לא נמצא מקום. נסו עיר, כתובת מלאה עם מספר בניין, או מיקוד."
            else "No place found. Try a city, a full address with building number, or a postal code."
        }
    }

    fun choose(label: String, lat: Double, lon: Double) {
        query = label
        remoteSuggestions = emptyList()
        searchMessage = ""
        onPoint(lat, lon, label)
    }

    val minLat = 29.45; val maxLat = 33.35; val minLon = 34.20; val maxLon = 35.95
    val outline = listOf(
        33.28 to 35.57, 33.10 to 35.65, 32.85 to 35.57, 32.60 to 35.57,
        32.45 to 35.60, 32.20 to 35.55, 31.95 to 35.55, 31.75 to 35.50,
        31.45 to 35.45, 31.20 to 35.40, 30.95 to 35.20, 30.70 to 35.10,
        30.45 to 35.05, 30.20 to 35.00, 29.95 to 34.95, 29.55 to 34.95,
        29.50 to 34.90, 29.90 to 34.60, 30.30 to 34.45, 30.70 to 34.35,
        31.05 to 34.30, 31.35 to 34.25, 31.60 to 34.55, 31.85 to 34.65,
        32.05 to 34.75, 32.30 to 34.85, 32.55 to 34.95, 32.80 to 35.00,
        33.00 to 35.10, 33.28 to 35.57,
    )
    val land = MaterialTheme.colorScheme.surfaceVariant
    val border = MaterialTheme.colorScheme.primary
    val marker = MaterialTheme.colorScheme.error
    val sea = MaterialTheme.colorScheme.primaryContainer
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(if (hebrew) "חיפוש עיר, כתובת או מיקוד" else "Search city, address or postal code") },
            placeholder = { Text(if (hebrew) "לדוגמה: רחוב ומספר בניין, אלעד / מיקוד" else "For example: street and building number, Elad / postal code") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        if (searching) {
            Text(
                if (hebrew) "מחפש מקום…" else "Searching…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (searchMessage.isNotBlank()) {
            Text(searchMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (query.isNotBlank() && normalizePlaceSearch(query) != normalizePlaceSearch(placeLabel)) {
            localSuggestions.forEach { city ->
                val label = if (hebrew) city.hebrewName else city.englishName
                TextButton(onClick = { choose(label, city.latitude, city.longitude) }, modifier = Modifier.fillMaxWidth()) {
                    Text("⌖  $label", modifier = Modifier.fillMaxWidth())
                }
            }
            remoteSuggestions.forEach { suggestion ->
                TextButton(
                    onClick = { choose(suggestion.label, suggestion.latitude, suggestion.longitude) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("⌖  ${suggestion.label}", modifier = Modifier.fillMaxWidth()) }
            }
        }
        Text(
            when {
                placeLabel.isNotBlank() -> if (hebrew) "נבחר: $placeLabel" else "Selected: $placeLabel"
                else -> if (hebrew) "אפשר לחפש עיר למעלה או ללחוץ על המפה" else "Search above or tap the map"
            },
            style = MaterialTheme.typography.titleSmall,
        )
        BoxWithConstraints(
            Modifier.fillMaxWidth().aspectRatio(0.72f)
                .background(sea, RoundedCornerShape(16.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val lon = minLon + (offset.x / size.width) * (maxLon - minLon)
                        val lat = maxLat - (offset.y / size.height) * (maxLat - minLat)
                        val chosenLat = lat.coerceIn(minLat, maxLat)
                        val chosenLon = lon.coerceIn(minLon, maxLon)
                        val nearest = localityCatalog.minByOrNull {
                            val dLat = it.latitude - chosenLat
                            val dLon = it.longitude - chosenLon
                            dLat * dLat + dLon * dLon
                        }
                        val nearLabel = nearest?.takeIf {
                            kotlin.math.abs(it.latitude - chosenLat) < 0.08 &&
                                kotlin.math.abs(it.longitude - chosenLon) < 0.08
                        }?.let { if (hebrew) it.hebrewName else it.englishName }.orEmpty()
                        query = nearLabel
                        onPoint(chosenLat, chosenLon, nearLabel)
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                fun point(lat: Double, lon: Double) = Offset(
                    ((lon - minLon) / (maxLon - minLon) * size.width).toFloat(),
                    ((maxLat - lat) / (maxLat - minLat) * size.height).toFloat(),
                )
                val path = Path()
                outline.forEachIndexed { index, (lat, lon) ->
                    val p = point(lat, lon)
                    if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                }
                path.close()
                drawPath(path, land)
                drawPath(path, border, style = Stroke(width = 3f))
                localityCatalog.forEach { city ->
                    drawCircle(
                        border.copy(alpha = if (city.major) 0.95f else 0.45f),
                        radius = if (city.major) 5f else 3f,
                        center = point(city.latitude, city.longitude),
                    )
                }
                val center = point(latitude, longitude)
                val radiusPx = (radiusMeters / 1000f / 111f / (maxLat - minLat) * size.height).toFloat()
                    .coerceAtLeast(14f)
                drawCircle(marker.copy(alpha = 0.22f), radius = radiusPx, center = center)
                drawCircle(marker, radius = radiusPx, center = center, style = Stroke(width = 3f))
                drawCircle(marker, radius = 9f, center = center)
            }
            israelCities.filter { it.major }.forEach { city ->
                Text(
                    if (hebrew) city.hebrewName else city.englishName,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(
                            start = (maxWidth * ((city.longitude - minLon) / (maxLon - minLon)).toFloat() + 4.dp)
                                .coerceAtMost(maxWidth - 64.dp),
                            top = maxHeight * ((maxLat - city.latitude) / (maxLat - minLat)).toFloat(),
                        ),
                )
            }
            Text(
                if (hebrew) "צפון ↑" else "N ↑",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            )
        }
        val sliderValue = remember(radiusMeters) {
            mutableFloatStateOf(
                ((ln(radiusMeters.coerceIn(100f, 50_000f)) - ln(100f)) / (ln(50_000f) - ln(100f))).toFloat(),
            )
        }
        Text(
            when {
                radiusMeters < 400f -> if (hebrew) "גודל אזור: בית" else "Zone size: home"
                radiusMeters < 2_000f -> if (hebrew) "גודל אזור: שכונה" else "Zone size: neighborhood"
                radiusMeters < 10_000f -> if (hebrew) "גודל אזור: עיר" else "Zone size: city"
                else -> if (hebrew) "גודל אזור: אזור רחב" else "Zone size: wide area"
            } + "  •  " + if (radiusMeters < 1000f) "${radiusMeters.toInt()} מ׳"
            else "%.1f ק״מ".format(radiusMeters / 1000f),
            style = MaterialTheme.typography.bodySmall,
        )
        Slider(
            value = sliderValue.floatValue,
            onValueChange = { value ->
                sliderValue.floatValue = value
                onRadius(exp(ln(100f) + value * (ln(50_000f) - ln(100f))).toFloat())
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (hebrew) "בית" else "Home", style = MaterialTheme.typography.labelSmall)
            Text(if (hebrew) "שכונה" else "Neighborhood", style = MaterialTheme.typography.labelSmall)
            Text(if (hebrew) "עיר" else "City", style = MaterialTheme.typography.labelSmall)
            Text(if (hebrew) "אזור רחב" else "Wide", style = MaterialTheme.typography.labelSmall)
        }
        // Exact radius entry: type e.g. 200 meters or 2 km instead of
        // guessing with the slider. Presets cover the common cases.
        var radiusInKm by remember { mutableStateOf(radiusMeters >= 1000f) }
        var radiusText by remember {
            mutableStateOf(
                if (radiusMeters >= 1000f) "%.2f".format(radiusMeters / 1000f).trimEnd('0').trimEnd('.')
                else radiusMeters.toInt().toString(),
            )
        }
        LaunchedEffect(radiusMeters, radiusInKm) {
            val parsed = radiusText.replace(',', '.').toFloatOrNull()
                ?.let { if (radiusInKm) it * 1000f else it }
            if (parsed == null || kotlin.math.abs(parsed - radiusMeters) > 1f) {
                radiusText = if (radiusInKm) {
                    "%.2f".format(radiusMeters / 1000f).trimEnd('0').trimEnd('.')
                } else radiusMeters.toInt().toString()
            }
        }
        val enteredRadiusMeters = radiusText.replace(',', '.').toFloatOrNull()
            ?.let { if (radiusInKm) it * 1000f else it }
        val radiusValid = enteredRadiusMeters != null && enteredRadiusMeters in 100f..50_000f
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = radiusText,
                onValueChange = { value ->
                    radiusText = value.filter { it.isDigit() || it == '.' || it == ',' }
                    value.replace(',', '.').toFloatOrNull()
                        ?.let { if (radiusInKm) it * 1000f else it }
                        ?.takeIf { it in 100f..50_000f }
                        ?.let(onRadius)
                },
                label = { Text(if (hebrew) "רדיוס מדויק" else "Exact radius") },
                isError = radiusText.isNotBlank() && !radiusValid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = !radiusInKm,
                onClick = { radiusInKm = false },
                label = { Text(if (hebrew) "מטרים" else "Meters") },
            )
            FilterChip(
                selected = radiusInKm,
                onClick = { radiusInKm = true },
                label = { Text(if (hebrew) "ק״מ" else "Km") },
            )
        }
        if (radiusText.isNotBlank() && !radiusValid) {
            Text(
                if (hebrew) "רדיוס תקין: 100 מטר עד 50 ק״מ. מתחת ל־100 מטר זיהוי המיקום לא אמין."
                else "Valid radius: 100 meters to 50 km. Below 100 meters location detection is unreliable.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(100f, 200f, 500f, 1_000f, 2_000f, 5_000f).forEach { preset ->
                FilterChip(
                    selected = kotlin.math.abs(radiusMeters - preset) < 1f,
                    onClick = {
                        radiusInKm = preset >= 1000f
                        onRadius(preset)
                    },
                    label = {
                        Text(
                            if (preset < 1000f) "${preset.toInt()} ${if (hebrew) "מ׳" else "m"}"
                            else "${(preset / 1000f).toInt()} ${if (hebrew) "ק״מ" else "km"}",
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun ScheduleStatusBadge(enabled: Boolean, activeNow: Boolean, hebrew: Boolean) {
    val background = when {
        activeNow -> ManulPalette.success
        enabled -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val foreground = when {
        activeNow -> ManulPalette.onPrimary
        enabled -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when {
        activeNow -> if (hebrew) "✓ פועל עכשיו" else "✓ Active now"
        enabled -> if (hebrew) "מחכה" else "Waiting"
        else -> if (hebrew) "כבוי" else "Off"
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = foreground,
        modifier = Modifier
            .background(background, RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}
