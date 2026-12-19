@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.manul.lock

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import com.manul.lock.security.PasswordManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.util.UUID
import kotlin.math.exp
import kotlin.math.ln

/** One place inside a location-zone editor (several can be added). */
private data class ZonePlaceDraft(
    val id: String = UUID.randomUUID().toString(),
    val latitude: Double = 31.7767,
    val longitude: Double = 35.2345,
    val radiusMeters: Float = 500f,
)

@Composable
internal fun StageTenScreen(app: ManulApplication, hebrew: Boolean, onBack: () -> Unit) {
    // Inherit the caller's theme (Dark/Light + RTL) instead of forcing
    // Dark: this screen is only shown inside MainActivity's theme.
    StageTenContent(app, hebrew, onBack)
}

@Composable
private fun StageTenContent(app: ManulApplication, hebrew: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember { app.securePreferences }
    val scope = rememberCoroutineScope()
    val schedules by app.database.weeklyScheduleDao().observeAll().collectAsState(initial = emptyList())
    val presets by app.database.automationPresetDao().observeAll().collectAsState(initial = emptyList())
    val quotas by app.database.dailyQuotaDao().observeAll().collectAsState(initial = emptyList())
    val zones by app.database.geofenceZoneDao().observeAll().collectAsState(initial = emptyList())
    val apps by androidx.compose.runtime.produceState(initialValue = emptyList<LauncherApp>(), context) {
        value = withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            context.packageManager.getInstalledApplications(0)
                .filter { it.packageName != context.packageName }
                .map {
                    LauncherApp(
                        context.packageManager.getApplicationLabel(it).toString(),
                        it.packageName,
                        it.category,
                        it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0,
                    )
                }.sortedBy { it.label.lowercase() }
        }
    }
    val title = if (hebrew) "לוחות זמנים" else "Schedules"
    var status by rememberSaveable { mutableStateOf("") }
    var activePresetId by remember {
        mutableStateOf(preferences.getLong(StageTenAutomation.PREF_ACTIVE_PRESET_ID, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE })
    }
    // Null until actually requested; "weekly" here opened the warning
    // dialog on entry.
    var protectedSystemPackage by remember { mutableStateOf<String?>(null) }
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
    var homeMode by remember { mutableStateOf<ScheduledHomeMode?>(null) }
    // Null until a picker button is tapped; "weekly" here opened the
    // app picker on entry.
    var picker by remember { mutableStateOf<String?>(null) }
    var timePickerTarget by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    // Personal-mode restrictions live in the same editor as the weekly
    // schedule; they are stored on the linked preset row (existing data).
    var scheduleRestrictions by remember { mutableStateOf(emptySet<String>()) }
    var quotaName by rememberSaveable { mutableStateOf("") }
    var quotaPackages by rememberSaveable { mutableStateOf("") }
    var quotaMinutes by rememberSaveable { mutableStateOf("") }
    var showQuotaTimePicker by remember { mutableStateOf(false) }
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
    // Optional active hours: off = always, on = clock-wheel ranges.
    var zoneActiveHoursEnabled by rememberSaveable { mutableStateOf(false) }
    var zoneRanges by remember { mutableStateOf(listOf("22:00" to "07:00")) }
    // Range index + isStart for the active-hours clock wheel.
    var zoneTimePickerTarget by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    var expandedSection by rememberSaveable { mutableStateOf<String?>("weekly") }
    var usagePermission by remember { mutableStateOf(hasUsageAccess(context)) }
    val backgroundLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        status = if (granted) {
            if (hebrew) "הרשאת המיקום מוכנה." else "Location permission is ready."
        } else if (hebrew) {
            "בחרו מיקום ← אפשר תמיד, ואז חזרו לכאן."
        } else {
            "Choose Location, Allow all the time, then return here."
        }
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        ) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) {
                // In-task system request only. Opening app-details in a new
                // task cancelled the pending Home-app role request.
                backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            } else {
                scope.launch {
                    try {
                        zones.filter { it.enabled }.let { GeofenceAutomation.replaceZones(context, it) }
                        status = if (hebrew) "אזורי המיקום עודכנו." else "Geofences updated."
                    } catch (error: Exception) {
                        status = error.localizedMessage ?: "Could not register geofences."
                    }
                }
            }
        } else {
            status = if (hebrew) "נדרשת הרשאת מיקום מדויק." else "Precise location permission is required."
        }
    }


    fun refreshAutomation() {
        ScheduleBoundaryReceiver.requestRefresh(context)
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
        listOf(
            StageTenAutomation.PREF_AUTOMATION_ERROR,
            StageTenAutomation.PREF_QUOTA_ERROR,
            StageTenAutomation.PREF_GEOFENCE_ERROR,
        ).mapNotNull { preferences.getString(it, null)?.takeIf(String::isNotBlank) }
            .distinct()
            .forEach { message ->
                Text(message, color = MaterialTheme.colorScheme.error)
            }
        ScheduleSection(if (hebrew) "לוח שבועי ומצב אישי" else "Weekly schedule and personal mode", schedules.size + presets.count { preset -> schedules.none { it.schedule.presetId == preset.id } }, expandedSection == "weekly" || expandedSection == "presets", { expandedSection = if (expandedSection == "weekly" || expandedSection == "presets") null else "weekly" }) {
        Button(onClick = {
            editingScheduleId = null
            preservedLegacyPresetId = null
            editingScheduleEnabled = false
            name = ""
            days = emptySet()
            ranges = listOf("" to "")
            selectedPackages = emptySet()
            appPolicy = ScheduledAppPolicy.BLOCK_DURING_RANGE
            homeMode = null
            scheduleRestrictions = emptySet()
            status = ""
            showScheduleEditor = true
        }) { Text(if (hebrew) "+ הוסף לוח / מצב אישי" else "+ Add schedule / personal mode") }
        if (showScheduleEditor) Dialog(onDismissRequest = { showScheduleEditor = false }) {
            Card(Modifier.fillMaxWidth().heightIn(max = 700.dp)) {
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
                        if (ranges.size > 1) TextButton(onClick = { ranges = ranges.filterIndexed { i, _ -> i != index } }) { Text("×") }
                    }
                }
                TextButton(onClick = { ranges = ranges + ("" to "") }) {
                    Text(if (hebrew) "+ הוסף טווח שעות" else "+ Add time range")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
                        onCheckedChange = {
                            val protected = if (!it) apps.firstOrNull { app -> app.system && app.packageName in selectedPackages } else null
                            if (protected != null) {
                                protectedSystemPackage = protected.packageName
                            } else {
                                appPolicy = if (it) ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE else ScheduledAppPolicy.BLOCK_DURING_RANGE
                            }
                        },
                    )
                    Text(if (hebrew) "אפשר אפליקציות אלה רק בשעות הנבחרות" else "Allow selected apps only during these hours")
                }
                Text(if (hebrew) "מצב בית לפי לוח זמנים" else "Scheduled Home mode")
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        null to if (hebrew) "השאר מצב קיים" else "Keep current mode",
                        ScheduledHomeMode.NORMAL to if (hebrew) "רגיל" else "Normal",
                        ScheduledHomeMode.CONSOLE to if (hebrew) "קונסולה" else "Console",
                        ScheduledHomeMode.MULTI_KIOSK to if (hebrew) "קיוסק מרובה" else "Multi kiosk",
                        ScheduledHomeMode.SINGLE_KIOSK to if (hebrew) "קיוסק יחיד" else "Single kiosk",
                    ).forEach { (mode, label) ->
                        FilterChip(selected = homeMode == mode, onClick = { homeMode = mode }, label = { Text(label) })
                    }
                }
                // Kiosk/console mode chosen (not Normal / No change): let
                // the user pick the floating-menu icons here too, exactly
                // like in kiosk settings.
                if (homeMode != null && homeMode != ScheduledHomeMode.NORMAL) {
                    FloatingMenuIconsButton(preferences, hebrew)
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
                AppPickerButton(selectedPackages.size, hebrew) { picker = "weekly" }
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
                    scheduleRestrictions = emptySet()
                }) { Text(if (hebrew) "ביטול" else "Cancel") }
                Button(modifier = Modifier.weight(1f), onClick = {
                    try {
                        val protected = if (appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE) {
                            apps.firstOrNull { it.system && it.packageName in selectedPackages }
                        } else null
                        if (protected != null) {
                            protectedSystemPackage = protected.packageName
                            return@Button
                        }
                        require(days.isNotEmpty()) { if (hebrew) "בחרו לפחות יום אחד." else "Choose at least one day." }
                        require(ranges.all { it.first.isNotBlank() && it.second.isNotBlank() }) {
                            if (hebrew) "יש למלא שעת התחלה ושעת סיום בכל טווח." else "Enter both a start and end time for every range."
                        }
                        val parsed = ranges.mapIndexed { i, range ->
                            val start = LocalTime.parse(range.first)
                            val end = LocalTime.parse(range.second)
                            WeeklyTimeRange(start, end)
                            WeeklyScheduleRangeEntity(0, i, start.toSecondOfDay() / 60, end.toSecondOfDay() / 60)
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
                                    homeMode = homeMode?.name,
                                    presetId = linkedPresetId,
                                )
                                app.database.weeklyScheduleDao().save(
                                    scheduleEntity,
                                    parsed,
                                    selectedPackages.map { WeeklyScheduleAppEntity(0, it) },
                                )
                                }
                                val savedEnabled = editingScheduleEnabled
                                name = ""
                                days = emptySet()
                                selectedPackages = emptySet()
                                editingScheduleId = null
                                preservedLegacyPresetId = null
                                editingScheduleEnabled = false
                                scheduleRestrictions = emptySet()
                                ranges = listOf("" to "")
                                showScheduleEditor = false
                                status = if (savedEnabled) (if (hebrew) "לוח הזמנים נשמר ופעיל." else "Schedule saved and on.") else (if (hebrew) "לוח הזמנים נשמר כבוי — הפעילו אותו במתג." else "Schedule saved off — turn it on with the switch.")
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
        if (showQuotaTimePicker) {
            val total = quotaMinutes.toIntOrNull() ?: 60
            AnalogTimePickerDialog(
                initialTime = "%02d:%02d".format((total / 60).coerceIn(0, 23), total % 60),
                hebrew = hebrew,
                onDismiss = { showQuotaTimePicker = false },
                onConfirm = { selected ->
                    val parts = selected.split(":")
                    val minutes = parts[0].toInt() * 60 + parts[1].toInt()
                    quotaMinutes = minutes.coerceIn(1, 1440).toString()
                    showQuotaTimePicker = false
                },
            )
        }
        Text(if (hebrew) "לוחות שמורים" else "Saved schedules", style = MaterialTheme.typography.titleMedium)
        schedules.forEach { stored ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { expandedScheduleId = if (expandedScheduleId == stored.schedule.id) null else stored.schedule.id }) {
                            Text(stored.schedule.name.ifBlank { if (hebrew) "לוח ${stored.schedule.id}" else "Schedule ${stored.schedule.id}" })
                            // A corrupt/legacy enum value shows as an
                            // error row instead of crashing the screen.
                            val rule = runCatching { stored.toWeeklyScheduleRule() }.getOrNull()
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
                                val rangeText = rule.ranges.joinToString(", ") { "${it.start}–${it.end}" }
                                Text("$dayText · $rangeText", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Switch(
                            colors = manulSwitchColors(),
                            checked = stored.schedule.enabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    try {
                                        app.database.weeklyScheduleDao().save(stored.schedule.copy(enabled = enabled), stored.ranges, stored.apps)
                                        ScheduleBoundaryReceiver.requestRefresh(context)
                                    } catch (error: Exception) {
                                        status = error.localizedMessage ?: "Could not update schedule."
                                    }
                                }
                            },
                        )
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
                            homeMode = rule.homeMode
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
                                    ScheduleBoundaryReceiver.requestRefresh(context)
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(preset.name)
                    Text(
                        "ID ${preset.id} · ${preset.packageNames}" +
                            preset.userRestrictions.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                    )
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
                    activePresetId = if (activePresetId == preset.id) null else preset.id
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
        ScheduleSection(if (hebrew) "מכסת זמן יומית" else "Daily screen-time quotas", quotas.size, expandedSection == "quotas", { expandedSection = if (expandedSection == "quotas") null else "quotas" }) {
        Text(
            if (hebrew) "כדי למדוד זמן שימוש באפליקציות ולהפעיל מכסה, מנעול צריך הרשאת גישה לנתוני שימוש. לחצו על הכפתור, בחרו את מנעול ברשימה ואשרו."
            else "To measure app usage and enforce quotas, Manul needs Usage Access. Tap the button, choose Manul in the list and allow it.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "גישה לנתוני שימוש" else "Usage access", modifier = Modifier.weight(1f))
            TextButton(onClick = {
                usagePermission = hasUsageAccess(context)
                if (!usagePermission) context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text(if (usagePermission) if (hebrew) "מאושר" else "Granted" else if (hebrew) "הענקת הרשאה" else "Grant access") }
        }
        Button(onClick = {
            editingQuotaId = null
            editingQuotaEnabled = false
            quotaName = ""
            quotaPackages = ""
            quotaMinutes = ""
            status = ""
            showQuotaEditor = true
        }) { Text(if (hebrew) "+ הוסף מכסת זמן" else "+ Add time quota") }
        quotas.forEach { quota ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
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
                                status = if (hebrew) "יש לאשר גישה לנתוני שימוש למנעול לפני הפעלת מכסה." else "Grant Usage Access before enabling a quota."
                                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } else {
                                scope.launch {
                                    try {
                                        app.database.dailyQuotaDao().update(quota.copy(enabled = enabled))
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
                            status = ""
                            showQuotaEditor = true
                        }) { Text(if (hebrew) "עריכה" else "Edit") }
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    app.database.dailyQuotaDao().delete(quota.id)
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
        if (showQuotaEditor) Dialog(onDismissRequest = { showQuotaEditor = false }) {
            Card(Modifier.fillMaxWidth().heightIn(max = 700.dp)) {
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
                // Quota duration is picked on the analog clock wheel
                // (hours -> minutes -> automatic confirm), never typed.
                Column(
                    Modifier.fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, ManulShapes.extraSmall)
                        .clickable { showQuotaTimePicker = true }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(if (hebrew) "משך ביום" else "Duration per day", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        quotaMinutes.toIntOrNull()?.let { total ->
                            if (hebrew) "${total / 60} שעות ו-${total % 60} דקות" else "${total / 60}h ${total % 60}m"
                        } ?: if (hebrew) "בחר בגלגל השעון" else "Pick on the clock wheel",
                        style = MaterialTheme.typography.bodyLarge,
                    )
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
                        require(minutes != null && minutes in 1..1440) { if (hebrew) "יש לבחור משך בגלגל השעון." else "Pick a duration on the clock wheel." }
                        scope.launch {
                            try {
                                val quota = DailyQuotaEntity(
                                    id = editingQuotaId ?: 0,
                                    name = quotaName.trim(),
                                    packageNames = packages,
                                    allowanceMinutes = minutes,
                                    enabled = editingQuotaEnabled,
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
                                quotaMinutes = ""
                                status = if (savedEnabled) {
                                    if (hebrew) "המכסה נשמרה ופעילה." else "Quota saved and on."
                                } else if (hebrew) "המכסה נשמרה כבויה — הפעילו אותה במתג."
                                else "Quota saved off — turn it on with the switch."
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

        val zoneGroups = zones.groupBy { it.effectiveGroupId }.values.toList()
        ScheduleSection(if (hebrew) "אזורי מיקום - Geofencing" else "Location zones - Geofencing", zoneGroups.size, expandedSection == "zones", { expandedSection = if (expandedSection == "zones") null else "zones" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "הרשאת מיקום בשני שלבים: 1) מיקום מדויק כאן, 2) בהגדרות האפליקציה בחרו מיקום ← אפשר תמיד. בלי שלב 2 האזור נשמר כבוי ולא יעבוד. עשוי להשפיע על הסוללה." else "Location permission in two steps: 1) precise location here, 2) in app settings choose Location, Allow all the time. Without step 2 the zone stays disabled. May affect battery.", modifier = Modifier.weight(1f))
            TextButton(onClick = {
                locationPermissionLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            }) { Text(if (hebrew) "הגדרת הרשאה" else "Permissions") }
        }
        // Exactly like adding a schedule: "+ Add" opens the editor,
        // several places and several hour ranges can be added inside,
        // and approve/save is always visible at the bottom. Repeat to
        // add as many location zones as needed.
        Button(onClick = {
            editingZoneGroupId = null
            editingZoneEnabled = false
            zoneName = ""
            zonePlaces = listOf(ZonePlaceDraft())
            zonePackages = ""
            zoneHomeMode = null
            zoneActiveHoursEnabled = false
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
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(first.name)
                            val placesText = if (hebrew) "${group.size} מקומות" else "${group.size} places"
                            val hoursText = if (!first.activeHoursEnabled) {
                                if (hebrew) "פעיל תמיד" else "always active"
                            } else {
                                first.parsedActiveRanges().joinToString(", ") { (start, end) ->
                                    "${formatMinuteOfDay(start)}–${formatMinuteOfDay(end)}"
                                }
                            }
                            Text(
                                "$placesText · $hoursText" + if (groupPartial) {
                                    if (hebrew) " · מופעל חלקית (${group.count { it.enabled }}/${group.size})"
                                    else " · partially on (${group.count { it.enabled }}/${group.size})"
                                } else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (groupPartial) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = groupEnabled, colors = manulSwitchColors(), onCheckedChange = { enabled ->
                            if (enabled && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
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
                                            .onSuccess {
                                                preferences.edit()
                                                    .remove(StageTenAutomation.PREF_GEOFENCE_ERROR)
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
                            zonePlaces = group.map { ZonePlaceDraft(it.id, it.latitude, it.longitude, it.radiusMeters) }
                            zonePackages = first.packageNames
                            zoneHomeMode = first.homeMode
                            zoneActiveHoursEnabled = first.activeHoursEnabled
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
                                val active = preferences.getStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet()).orEmpty() - group.map { it.id }.toSet()
                                preferences.edit().putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, active).apply()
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
            Card(Modifier.fillMaxWidth().heightIn(max = 700.dp)) {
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
                            TextButton(onClick = { zonePlaces = zonePlaces.filterIndexed { i, _ -> i != index } }) { Text("×") }
                        }
                    }
                    IsraelMapPicker(
                        hebrew = hebrew,
                        latitude = place.latitude,
                        longitude = place.longitude,
                        radiusMeters = place.radiusMeters,
                        onPoint = { lat, lon ->
                            zonePlaces = zonePlaces.mapIndexed { i, old ->
                                if (i == index) old.copy(latitude = lat, longitude = lon) else old
                            }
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
                Text(if (hebrew) "מצב בית באזור" else "Home mode in this zone")
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        null to if (hebrew) "השאר מצב קיים" else "Keep current mode",
                        ScheduledHomeMode.NORMAL.name to if (hebrew) "רגיל" else "Normal",
                        ScheduledHomeMode.CONSOLE.name to if (hebrew) "קונסולה" else "Console",
                        ScheduledHomeMode.MULTI_KIOSK.name to if (hebrew) "קיוסק מרובה" else "Multi kiosk",
                        ScheduledHomeMode.SINGLE_KIOSK.name to if (hebrew) "קיוסק יחיד" else "Single kiosk",
                    ).forEach { (mode, label) ->
                        FilterChip(selected = zoneHomeMode == mode, onClick = { zoneHomeMode = mode }, label = { Text(label) })
                    }
                }
                if (zoneHomeMode != null && zoneHomeMode != ScheduledHomeMode.NORMAL.name) {
                    FloatingMenuIconsButton(preferences, hebrew)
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
                                TextButton(onClick = { zoneRanges = zoneRanges.filterIndexed { i, _ -> i != index } }) { Text("×") }
                            }
                        }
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
                        val parsedRanges = zoneRanges.map { (startText, endText) ->
                            val start = parseMinuteOfDay(startText)
                            val end = parseMinuteOfDay(endText)
                            require(start != end) {
                                if (hebrew) "שעת ההתחלה והסיום חייבות להיות שונות." else "Start and end times must differ."
                            }
                            start to end
                        }.distinct()
                        require(!zoneActiveHoursEnabled || parsedRanges.isNotEmpty()) {
                            if (hebrew) "יש להוסיף לפחות טווח שעות אחד." else "Add at least one time range."
                        }
                        val groupId = editingZoneGroupId ?: UUID.randomUUID().toString()
                        val hasLocationPermission =
                            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                                (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q ||
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)
                        val savedEnabled = editingZoneEnabled && hasLocationPermission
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
                            )
                        }
                        scope.launch {
                            try {
                                app.database.geofenceZoneDao().saveGroup(groupId, newZones)
                                val removedIds = zones
                                    .filter { it.effectiveGroupId == groupId }
                                    .map { it.id }.toSet() - newZones.map { it.id }.toSet()
                                if (removedIds.isNotEmpty() || !savedEnabled) {
                                    val active = preferences.getStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet()).orEmpty() -
                                        if (savedEnabled) removedIds else newZones.map { it.id }.toSet() + removedIds
                                    preferences.edit().putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, active).apply()
                                }
                                val wasEnabled = editingZoneEnabled
                                showZoneEditor = false
                                editingZoneGroupId = null
                                editingZoneEnabled = false
                                zoneName = ""
                                zonePlaces = listOf(ZonePlaceDraft())
                                zonePackages = ""
                                zoneHomeMode = null
                                zoneActiveHoursEnabled = false
                                zoneRanges = listOf("22:00" to "07:00")
                                status = when {
                                    savedEnabled -> if (hebrew) "אזור המיקום נשמר ופעיל." else "Location zone saved and on."
                                    wasEnabled && !hasLocationPermission ->
                                        if (hebrew) "האזור נשמר כבוי — חסרה הרשאת מיקום תמיד." else "Zone saved off — background location permission is missing."
                                    else -> if (hebrew) "האזור נשמר כבוי — הפעילו אותו במתג." else "Zone saved off — turn it on with the switch."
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
        TextButton(onClick = {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                if (!alarm.canScheduleExactAlarms()) {
                    context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            refreshAutomation()
            usagePermission = hasUsageAccess(context)
        }) { Text(if (hebrew) "רענון לוחות, מכסות ואזעקות" else "Refresh schedules, quotas and alarms") }
    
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
            "quota" -> quotaPackages.parsePackageList()
            else -> zonePackages.parsePackageList()
        }
        AppPickerDialog(apps, selected, hebrew, onDismiss = { picker = null }) { updated ->
            when (target) {
                "weekly" -> selectedPackages = updated
                "quota" -> quotaPackages = updated.encodePackageList()
                else -> zonePackages = updated.encodePackageList()
            }
            picker = null
        }
    }
    protectedSystemPackage?.let { packageName ->
        SystemAppWarningDialog(
            onDismiss = { protectedSystemPackage = null },
            onHide = {
                protectedSystemPackage = null
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { hideSystemApp(context, packageName) }
                        status = if (hebrew) "האפליקציה הוסתרה." else "App hidden."
                    } catch (failure: SecurityException) {
                        status = failure.localizedMessage ?: "Android denied hiding the app."
                    } catch (failure: IllegalStateException) {
                        status = failure.localizedMessage ?: "Android did not hide the app."
                    } catch (failure: IllegalArgumentException) {
                        status = failure.localizedMessage ?: "Invalid app."
                    }
                }
            },
        )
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
) {
    var showFloatingIcons by remember { mutableStateOf(false) }
    var floatingIconsRevision by remember { mutableIntStateOf(0) }
    val enabledFloatingCount = remember(floatingIconsRevision) {
        enabledKioskFloatingIcons(preferences).size
    }
    Text(
        if (hebrew) {
            "הגדרה כללית לכל מצבי קונסולה/קיוסק, חלה מיד. רק אייקון שהופעל כאן יופיע בתפריט הצף; מה שלא הופעל לא יופיע."
        } else {
            "Only icons switched on here are added automatically to the floating menu inside console/kiosk mode. Anything left off never appears."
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
        )
    }
}

@Composable
private fun ScheduleSection(
    title: String,
    count: Int,
    expanded: Boolean,
    onClick: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("$count  ${if (expanded) "▴" else "▾"}", color = MaterialTheme.colorScheme.primary)
            }
            if (expanded) content()
        }
    }
}

@Composable
private fun AppPickerButton(count: Int, hebrew: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(if (hebrew) "בחר אפליקציות ($count נבחרו)" else "Choose apps ($count selected)")
    }
}

@Composable
private fun AppPickerDialog(
    apps: List<LauncherApp>,
    selected: Set<String>,
    hebrew: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf(selected) }
    val matching = remember(apps, query) {
        apps.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (hebrew) "בחר אפליקציות" else "Choose apps") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text(if (hebrew) "חיפוש אפליקציות" else "Search apps") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    items(matching, key = { it.packageName }) { item ->
                        Row(
                            Modifier.fillMaxWidth().toggleable(item.packageName in checked, role = Role.Checkbox) {
                                checked = if (it) checked + item.packageName else checked - item.packageName
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LauncherAppIcon(item, Modifier.size(40.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                Text(item.label)
                                Text(item.packageName, style = MaterialTheme.typography.bodySmall)
                            }
                            Checkbox(item.packageName in checked, onCheckedChange = null)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(checked) }) { Text(if (hebrew) "אישור" else "Confirm") } },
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
) {
    MaterialOutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        singleLine = singleLine,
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

private val englishCityNames = mapOf(
    "ירושלים" to "Jerusalem",
    "תל אביב" to "Tel Aviv",
    "חיפה" to "Haifa",
    "באר שבע" to "Beersheba",
    "אילת" to "Eilat",
)


/**
 * Lightweight offline Israel map: a drawn outline with major cities.
 * Tap to place the zone, slide to size it. No numeric entry, no tiles,
 * no extra weight in the APK.
 */
@Composable
private fun IsraelMapPicker(
    hebrew: Boolean,
    latitude: Double,
    longitude: Double,
    radiusMeters: Float,
    onPoint: (Double, Double) -> Unit,
    onRadius: (Float) -> Unit,
) {
    // Bounding box covering Israel.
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
    val cities = listOf(
        Triple(if (hebrew) "חיפה" else "Haifa", 32.79, 34.99),
        Triple(if (hebrew) "תל אביב" else "Tel Aviv", 32.08, 34.78),
        Triple(if (hebrew) "ירושלים" else "Jerusalem", 31.78, 35.21),
        Triple(if (hebrew) "באר שבע" else "Beer Sheva", 31.25, 34.79),
        Triple(if (hebrew) "אילת" else "Eilat", 29.56, 34.95),
    )
    val land = MaterialTheme.colorScheme.surfaceVariant
    val border = MaterialTheme.colorScheme.primary
    val marker = MaterialTheme.colorScheme.error
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            if (hebrew) "לחצו על המפה לבחירת האזור" else "Tap the map to choose the zone",
            style = MaterialTheme.typography.titleSmall,
        )
        BoxWithConstraints(
            Modifier.fillMaxWidth().aspectRatio(0.72f)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val lon = minLon + (offset.x / size.width) * (maxLon - minLon)
                        val lat = maxLat - (offset.y / size.height) * (maxLat - minLat)
                        onPoint(lat.coerceIn(minLat, maxLat), lon.coerceIn(minLon, maxLon))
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
                cities.forEach { (_, lat, lon) ->
                    drawCircle(border, radius = 5f, center = point(lat, lon))
                }
                val center = point(latitude, longitude)
                // ~111 km per latitude degree; map height spans maxLat-minLat.
                val radiusPx = (radiusMeters / 1000f / 111f / (maxLat - minLat) * size.height).toFloat()
                    .coerceAtLeast(14f)
                drawCircle(marker.copy(alpha = 0.22f), radius = radiusPx, center = center)
                drawCircle(marker, radius = radiusPx, center = center, style = Stroke(width = 3f))
                drawCircle(marker, radius = 9f, center = center)
            }
            cities.forEach { (name, lat, lon) ->
                Text(
                    name,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(
                            start = maxWidth * ((lon - minLon) / (maxLon - minLon)).toFloat(),
                            top = maxHeight * ((maxLat - lat) / (maxLat - minLat)).toFloat(),
                        ),
                )
            }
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
            },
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
    }
}
