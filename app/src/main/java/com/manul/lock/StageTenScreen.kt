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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField as MaterialOutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

@Composable
internal fun StageTenScreen(app: ManulApplication, hebrew: Boolean, onBack: () -> Unit) {
    val colors = darkColorScheme(
        primary = ManulPalette.primary,
        onPrimary = Color.White,
        primaryContainer = Color(0xFF075985),
        onPrimaryContainer = Color(0xFFF8FAFC),
        secondaryContainer = ManulPalette.secondary,
        onSecondaryContainer = Color(0xFFF8FAFC),
        background = ManulPalette.background,
        onBackground = ManulPalette.text,
        surface = ManulPalette.surface,
        surfaceContainerLowest = ManulPalette.background,
        surfaceContainerLow = ManulPalette.surface,
        surfaceContainer = ManulPalette.surface,
        surfaceContainerHigh = ManulPalette.surface,
        surfaceContainerHighest = ManulPalette.surface,
        surfaceVariant = ManulPalette.surface,
        onSurface = ManulPalette.text,
        onSurfaceVariant = ManulPalette.secondaryText,
        outline = ManulPalette.border,
        outlineVariant = ManulPalette.border,
    )
    MaterialTheme(colorScheme = colors) {
        StageTenContent(app, hebrew, onBack)
    }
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
    var status by remember { mutableStateOf("") }
    var protectedSystemPackage by remember { mutableStateOf<String?>(null) }
    var editingScheduleId by remember { mutableStateOf<Long?>(null) }
    var editingScheduleEnabled by remember { mutableStateOf(false) }
    var showScheduleEditor by remember { mutableStateOf(false) }
    var expandedScheduleId by remember { mutableStateOf<Long?>(null) }
    var name by remember { mutableStateOf("") }
    var days by remember { mutableStateOf(emptySet<DayOfWeek>()) }
    var ranges by remember { mutableStateOf(listOf("09:00" to "17:00")) }
    var selectedPackages by remember { mutableStateOf(emptySet<String>()) }
    var appPolicy by remember { mutableStateOf(ScheduledAppPolicy.BLOCK_DURING_RANGE) }
    var homeMode by remember { mutableStateOf<ScheduledHomeMode?>(null) }
    var presetId by remember { mutableStateOf("") }
    var picker by remember { mutableStateOf<String?>(null) }
    var presetName by remember { mutableStateOf("") }
    var presetPackages by remember { mutableStateOf("") }
    var presetPolicy by remember { mutableStateOf(ScheduledAppPolicy.BLOCK_DURING_RANGE) }
    var presetHomeMode by remember { mutableStateOf<ScheduledHomeMode?>(null) }
    var presetRestrictions by remember { mutableStateOf(emptySet<String>()) }
    var quotaName by remember { mutableStateOf("") }
    var quotaPackages by remember { mutableStateOf("") }
    var quotaMinutes by remember { mutableStateOf("45") }
    var zoneName by remember { mutableStateOf("") }
    var zoneLatitude by remember { mutableStateOf("31.7683") }
    var zoneLongitude by remember { mutableStateOf("35.2137") }
    var zoneRadius by remember { mutableStateOf("250") }
    var zonePackages by remember { mutableStateOf("") }
    var zonePresetId by remember { mutableStateOf("") }
    var zoneHomeMode by remember { mutableStateOf<String?>(null) }
    var holidayCity by remember { mutableStateOf(preferences.getInt(StageTenAutomation.PREF_SHABBAT_CITY, 0).coerceIn(0, israeliHolidayCities.size)) }
    var holidayLatitude by remember { mutableStateOf(preferences.getString(StageTenAutomation.PREF_SHABBAT_LAT, "31.7683") ?: "31.7683") }
    var holidayLongitude by remember { mutableStateOf(preferences.getString(StageTenAutomation.PREF_SHABBAT_LON, "35.2137") ?: "35.2137") }
    var holidayZone by remember { mutableStateOf(preferences.getString("stage10_shabbat_zone", "Asia/Jerusalem") ?: "Asia/Jerusalem") }
    var holidayPackages by remember { mutableStateOf(preferences.getString("stage10_shabbat_packages", "") ?: "") }
    var holidayHomeMode by remember { mutableStateOf(preferences.getString("stage10_shabbat_home_mode", null)) }
    var holidayPresetId by remember {
        mutableStateOf(
            preferences.getLong(StageTenAutomation.PREF_SHABBAT_PRESET_ID, Long.MIN_VALUE)
                .takeIf { it != Long.MIN_VALUE }?.toString().orEmpty(),
        )
    }
    var candleMinutes by remember { mutableStateOf(preferences.getInt(StageTenAutomation.PREF_CANDLE_MINUTES, 20)) }
    var havdalah by remember {
        mutableStateOf(
            runCatching {
                HavdalahOption.valueOf(preferences.getString(StageTenAutomation.PREF_HAVDALAH, HavdalahOption.MINUTES_42.name)!!)
            }.getOrDefault(HavdalahOption.MINUTES_42),
        )
    }
    var holidayEnabled by remember { mutableStateOf(preferences.getBoolean(StageTenAutomation.PREF_SHABBAT_ENABLED, false)) }
    var expandedSection by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(Instant.now()) }
    var usagePermission by remember { mutableStateOf(hasUsageAccess(context)) }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        ) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) {
                status = if (hebrew) "אפשרו מיקום ברקע בהגדרות האפליקציה." else "Allow background location in app settings."
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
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

    fun saveHolidaySettings(enabled: Boolean) {
        val valid = runCatching {
            HolidayLocation("Custom", holidayLatitude.toDouble(), holidayLongitude.toDouble(), ZoneId.of(holidayZone))
        }.getOrNull()
        if (holidayCity == israeliHolidayCities.size && valid == null) {
            status = if (hebrew) "קואורדינטות לא תקינות." else "Invalid coordinates."
            return
        }
        preferences.edit()
            .putBoolean(StageTenAutomation.PREF_SHABBAT_ENABLED, enabled)
            .putInt(StageTenAutomation.PREF_SHABBAT_CITY, holidayCity)
            .putString(StageTenAutomation.PREF_SHABBAT_LAT, holidayLatitude)
            .putString(StageTenAutomation.PREF_SHABBAT_LON, holidayLongitude)
            .putString("stage10_shabbat_zone", holidayZone)
            .putInt(StageTenAutomation.PREF_CANDLE_MINUTES, candleMinutes)
            .putString(StageTenAutomation.PREF_HAVDALAH, havdalah.name)
            .putString("stage10_shabbat_packages", holidayPackages)
            .putString("stage10_shabbat_home_mode", holidayHomeMode)
            .putLong(StageTenAutomation.PREF_SHABBAT_PRESET_ID, holidayPresetId.toLongOrNull() ?: Long.MIN_VALUE)
            .apply()
        holidayEnabled = enabled
        refreshAutomation()
    }

    val customLocation = holidayCity == israeliHolidayCities.size
    val holidayPreview = remember(holidayCity, holidayLatitude, holidayLongitude, holidayZone, candleMinutes, havdalah, now, hebrew) {
        runCatching {
            val location = if (customLocation) {
                HolidayLocation(
                    if (hebrew) "מיקום מותאם" else "Custom location",
                    holidayLatitude.toDouble(),
                    holidayLongitude.toDouble(),
                    ZoneId.of(holidayZone),
                )
            } else israeliHolidayCities[holidayCity]
            location to shabbatHolidayWindows(
                now.atZone(location.zone).toLocalDate(),
                now.atZone(location.zone).toLocalDate().plusDays(60),
                location,
                candleMinutes,
                havdalah,
            ).filter { it.end > now }
        }
    }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
        Text(title, style = MaterialTheme.typography.headlineSmall)
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
        ScheduleSection(if (hebrew) "לוחות זמנים שבועיים" else "Weekly schedules", schedules.size, expandedSection == "weekly", { expandedSection = if (expandedSection == "weekly") null else "weekly" }) {
        Button(onClick = {
            editingScheduleId = null
            editingScheduleEnabled = false
            name = ""
            days = emptySet()
            ranges = listOf("09:00" to "17:00")
            selectedPackages = emptySet()
            appPolicy = ScheduledAppPolicy.BLOCK_DURING_RANGE
            homeMode = null
            presetId = ""
            status = ""
            showScheduleEditor = true
        }) { Text(if (hebrew) "+ הוסף לוח זמנים חדש" else "+ Add new schedule") }
        if (showScheduleEditor) Dialog(onDismissRequest = { showScheduleEditor = false }) {
            Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp).heightIn(max = 650.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (editingScheduleId == null) { if (hebrew) "לוח שבועי חדש" else "New weekly schedule" } else if (hebrew) "עריכת לוח" else "Edit schedule", style = MaterialTheme.typography.titleMedium)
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
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { days = hebrewDayOrder.toSet() }) { Text(if (hebrew) "כל השבוע" else "All week") }
                    TextButton(onClick = { days = setOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY) }) {
                    Text(if (hebrew) "א׳–ה׳" else "Sun–Thu")
                    }
                    TextButton(onClick = { days = emptySet() }) { Text(if (hebrew) "נקה" else "Clear") }
                }
                ranges.forEachIndexed { index, range ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            range.first,
                            { value -> ranges = ranges.toMutableList().also { it[index] = value to range.second } },
                            label = { Text(if (hebrew) "התחלה" else "Start") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            range.second,
                            { value -> ranges = ranges.toMutableList().also { it[index] = range.first to value } },
                            label = { Text(if (hebrew) "סיום" else "End") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        if (ranges.size > 1) TextButton(onClick = { ranges = ranges.filterIndexed { i, _ -> i != index } }) { Text("×") }
                    }
                }
                TextButton(onClick = { ranges = ranges + ("09:00" to "17:00") }) {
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
                        null to if (hebrew) "ללא שינוי" else "No change",
                        ScheduledHomeMode.NORMAL to if (hebrew) "רגיל" else "Normal",
                        ScheduledHomeMode.CONSOLE to if (hebrew) "קונסולה" else "Console",
                        ScheduledHomeMode.MULTI_KIOSK to if (hebrew) "קיוסק מרובה" else "Multi kiosk",
                        ScheduledHomeMode.SINGLE_KIOSK to if (hebrew) "קיוסק יחיד" else "Single kiosk",
                    ).forEach { (mode, label) ->
                        FilterChip(selected = homeMode == mode, onClick = { homeMode = mode }, label = { Text(label) })
                    }
                }
                OutlinedTextField(
                    presetId,
                    { presetId = it },
                    label = { Text(if (hebrew) "מזהה מסלול (אופציונלי)" else "Preset ID (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                AppPickerButton(selectedPackages.size, hebrew) { picker = "weekly" }
                Button(onClick = {
                    try {
                        val protected = if (appPolicy == ScheduledAppPolicy.BLOCK_DURING_RANGE) {
                            apps.firstOrNull { it.system && it.packageName in selectedPackages }
                        } else null
                        if (protected != null) {
                            protectedSystemPackage = protected.packageName
                            return@Button
                        }
                        require(days.isNotEmpty()) { if (hebrew) "בחרו לפחות יום אחד." else "Choose at least one day." }
                        val parsed = ranges.mapIndexed { i, range ->
                            WeeklyTimeRange(LocalTime.parse(range.first), LocalTime.parse(range.second))
                            WeeklyScheduleRangeEntity(0, i, LocalTime.parse(range.first).toSecondOfDay() / 60, LocalTime.parse(range.second).toSecondOfDay() / 60)
                        }
                        val selectedPreset = presetId.toLongOrNull()
                        scope.launch {
                            try {
                                val scheduleEntity = WeeklyScheduleEntity(
                                    id = editingScheduleId ?: 0,
                                    name = name.trim(),
                                    enabled = editingScheduleEnabled,
                                    daysMask = days.fold(0) { mask, day -> mask or (1 shl (day.value - 1)) },
                                    appPolicy = appPolicy.name,
                                    homeMode = homeMode?.name,
                                    presetId = selectedPreset,
                                )
                                app.database.weeklyScheduleDao().save(
                                    scheduleEntity,
                                    parsed,
                                    selectedPackages.map { WeeklyScheduleAppEntity(0, it) },
                                )
                                name = ""
                                days = emptySet()
                                selectedPackages = emptySet()
                                editingScheduleId = null
                                editingScheduleEnabled = false
                                ranges = listOf("09:00" to "17:00")
                                presetId = ""
                                showScheduleEditor = false
                                status = if (hebrew) "לוח הזמנים נשמר." else "Schedule saved."
                                refreshAutomation()
                            } catch (error: Exception) {
                                status = error.localizedMessage ?: "Could not save schedule."
                            }
                        }
                    } catch (error: Exception) {
                        status = error.localizedMessage ?: "Invalid schedule."
                    }
                }) { Text(if (hebrew) "שמור לוח זמנים" else "Save schedule") }
                TextButton(onClick = {
                    showScheduleEditor = false
                    editingScheduleId = null
                    editingScheduleEnabled = false
                    name = ""
                    days = emptySet()
                    ranges = listOf("09:00" to "17:00")
                    selectedPackages = emptySet()
                    presetId = ""
                }) { Text(if (hebrew) "ביטול" else "Cancel") }
            }
            }
        }
        Text(if (hebrew) "לוחות שמורים" else "Saved schedules", style = MaterialTheme.typography.titleMedium)
        schedules.forEach { stored ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { expandedScheduleId = if (expandedScheduleId == stored.schedule.id) null else stored.schedule.id }) {
                            Text(stored.schedule.name.ifBlank { if (hebrew) "לוח ${stored.schedule.id}" else "Schedule ${stored.schedule.id}" })
                            val rule = stored.toWeeklyScheduleRule()
                            val dayText = rule.days.sortedBy { hebrewDayOrder.indexOf(it) }
                                .joinToString(" ") { if (hebrew) hebrewDay(it) else it.name.take(3) }
                            val rangeText = rule.ranges.joinToString(", ") { "${it.start}–${it.end}" }
                            Text("$dayText · $rangeText", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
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
                            val rule = stored.toWeeklyScheduleRule()
                            editingScheduleId = stored.schedule.id
                            editingScheduleEnabled = stored.schedule.enabled
                            name = stored.schedule.name
                            days = rule.days
                            ranges = rule.ranges.map { it.start.toString() to it.end.toString() }
                            selectedPackages = rule.packages
                            appPolicy = rule.appPolicy
                            homeMode = rule.homeMode
                            presetId = stored.schedule.presetId?.toString().orEmpty()
                            showScheduleEditor = true
                            status = if (hebrew) "עריכת לוח ${stored.schedule.id}" else "Editing schedule ${stored.schedule.id}"
                        }) { Text(if (hebrew) "עריכה" else "Edit") }
                        TextButton(onClick = {
                            scope.launch {
                                app.database.weeklyScheduleDao().delete(stored.schedule.id)
                                ScheduleBoundaryReceiver.requestRefresh(context)
                            }
                        }) { Text(if (hebrew) "מחיקה" else "Delete") }
                    }
                    if (expandedScheduleId == stored.schedule.id) {
                        Text(if (hebrew) "${stored.apps.size} אפליקציות נבחרו" else "${stored.apps.size} apps selected", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        }
        ScheduleSection(if (hebrew) "מסלולים מוכנים ואישיים" else "Built-in and custom presets", builtInAutomationPresets.size + presets.size, expandedSection == "presets", { expandedSection = if (expandedSection == "presets") null else "presets" }) {
        builtInAutomationPresets.forEach { preset ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(preset.name)
                    Text(
                        "${preset.packages.size} ${if (preset.appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE) if (hebrew) "אפליקציות מותרות" else "allowed apps" else if (hebrew) "חסימות מובנות" else "built-in restrictions"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = {
                    preferences.edit().putLong(StageTenAutomation.PREF_ACTIVE_PRESET_ID, preset.id).apply()
                    refreshAutomation()
                }) { Text(if (hebrew) "החל" else "Apply") }
            }
        }
        TextButton(onClick = {
            preferences.edit().remove(StageTenAutomation.PREF_ACTIVE_PRESET_ID).apply()
            refreshAutomation()
        }) { Text(if (hebrew) "הסר מסלול פעיל" else "Clear active preset") }
        presets.forEach { preset ->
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
                    preferences.edit().putLong(StageTenAutomation.PREF_ACTIVE_PRESET_ID, preset.id).apply()
                    refreshAutomation()
                }) { Text(if (hebrew) "החל" else "Apply") }
                TextButton(onClick = {
                    scope.launch {
                        app.database.automationPresetDao().delete(preset.id)
                        if (preferences.getLong(StageTenAutomation.PREF_ACTIVE_PRESET_ID, Long.MIN_VALUE) == preset.id) {
                            preferences.edit().remove(StageTenAutomation.PREF_ACTIVE_PRESET_ID).apply()
                        }
                        refreshAutomation()
                    }
                }) { Text(if (hebrew) "מחיקה" else "Delete") }
            }
        }
        OutlinedTextField(presetName, { presetName = it }, label = { Text(if (hebrew) "שם מסלול אישי" else "Custom preset name") }, modifier = Modifier.fillMaxWidth())
        AppPickerButton(presetPackages.parsePackageList().size, hebrew) { picker = "preset" }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = presetPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE,
                onCheckedChange = {
                    presetPolicy = if (it) ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE else ScheduledAppPolicy.BLOCK_DURING_RANGE
                },
            )
            Text(if (hebrew) "רק האפליקציות שנבחרו מותרות" else "Allow only these apps")
        }
        Text(if (hebrew) "הגבלות הגדרות מערכת במסלול" else "System settings restrictions in this preset")
        presetSettingRestrictionOptions.forEach { (restriction, englishLabel) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = restriction in presetRestrictions,
                    onCheckedChange = { checked ->
                        presetRestrictions = if (checked) presetRestrictions + restriction else presetRestrictions - restriction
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
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                null to if (hebrew) "ללא שינוי" else "No change",
                ScheduledHomeMode.NORMAL to if (hebrew) "רגיל" else "Normal",
                ScheduledHomeMode.CONSOLE to if (hebrew) "קונסולה" else "Console",
                ScheduledHomeMode.MULTI_KIOSK to if (hebrew) "קיוסק מרובה" else "Multi kiosk",
                ScheduledHomeMode.SINGLE_KIOSK to if (hebrew) "קיוסק יחיד" else "Single kiosk",
            ).forEach { (mode, label) ->
                FilterChip(selected = presetHomeMode == mode, onClick = { presetHomeMode = mode }, label = { Text(label) })
            }
        }
        Button(onClick = {
            try {
                val encoded = presetPackages.parsePackageList().encodePackageList()
                require(presetName.isNotBlank() && encoded.isNotBlank())
                require(presetRestrictions.all { restriction -> presetSettingRestrictionOptions.any { it.first == restriction } }) {
                    if (hebrew) "נבחרה הגבלת הגדרות לא נתמכת." else "An unsupported settings restriction was selected."
                }
                scope.launch {
                    try {
                        app.database.automationPresetDao().insert(
                            AutomationPresetEntity(
                                name = presetName.trim(),
                                packageNames = encoded,
                                appPolicy = presetPolicy.name,
                                homeMode = presetHomeMode?.name,
                                userRestrictions = presetRestrictions.encodePackageList(),
                            ),
                        )
                        presetName = ""
                        presetPackages = ""
                        presetHomeMode = null
                        presetRestrictions = emptySet()
                        status = if (hebrew) "המסלול האישי נשמר כבוי." else "Custom preset saved disabled."
                    } catch (error: Exception) {
                        status = error.localizedMessage ?: "Could not save preset."
                    }
                }
            } catch (error: Exception) {
                status = error.localizedMessage ?: "Invalid preset."
            }
        }) { Text(if (hebrew) "שמור מסלול" else "Save preset") }
        }

        ScheduleSection(if (hebrew) "מכסת זמן יומית" else "Daily screen-time quotas", quotas.size, expandedSection == "quotas", { expandedSection = if (expandedSection == "quotas") null else "quotas" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "Usage Access" else "Usage access", modifier = Modifier.weight(1f))
            TextButton(onClick = {
                usagePermission = hasUsageAccess(context)
                if (!usagePermission) context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text(if (usagePermission) if (hebrew) "מאושר" else "Granted" else if (hebrew) "הענקת הרשאה" else "Grant access") }
        }
        quotas.forEach { quota ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${quota.name} · ${quota.allowanceMinutes} min")
                    Text(quota.packageNames, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = quota.enabled, onCheckedChange = { enabled ->
                    if (enabled && !hasUsageAccess(context)) {
                        usagePermission = false
                        status = if (hebrew) "יש להעניק Usage Access לפני הפעלת מכסה." else "Grant Usage Access before enabling a quota."
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } else {
                        scope.launch {
                            app.database.dailyQuotaDao().update(quota.copy(enabled = enabled))
                            ScheduleBoundaryReceiver.requestRefresh(context)
                        }
                    }
                })
                TextButton(onClick = { scope.launch { app.database.dailyQuotaDao().delete(quota.id); refreshAutomation() } }) { Text("×") }
            }
        }
        OutlinedTextField(quotaName, { quotaName = it }, label = { Text(if (hebrew) "שם מכסה" else "Quota name") })
        AppPickerButton(quotaPackages.parsePackageList().size, hebrew) { picker = "quota" }
        OutlinedTextField(quotaMinutes, { quotaMinutes = it.filter(Char::isDigit) }, label = { Text(if (hebrew) "דקות ביום" else "Minutes per day") })
        Button(onClick = {
            try {
                val packages = quotaPackages.parsePackageList().encodePackageList()
                val minutes = quotaMinutes.toInt()
                require(packages.isNotBlank() && minutes in 1..1440 && quotaName.isNotBlank())
                scope.launch {
                    try {
                        app.database.dailyQuotaDao().insert(DailyQuotaEntity(name = quotaName.trim(), packageNames = packages, allowanceMinutes = minutes))
                        quotaName = ""
                        quotaPackages = ""
                        status = if (hebrew) "המכסה נשמרה כבויה." else "Quota saved disabled."
                    } catch (error: Exception) {
                        status = error.localizedMessage ?: "Could not save quota."
                    }
                }
            } catch (error: Exception) {
                status = error.localizedMessage ?: "Invalid quota."
            }
        }) { Text(if (hebrew) "הוסף מכסת זמן" else "Add time quota") }
        }

        ScheduleSection(if (hebrew) "שבת וחגים באופליין" else "Shabbat and holidays offline", holidayPreview.getOrNull()?.second?.size ?: 0, expandedSection == "holiday", { expandedSection = if (expandedSection == "holiday") null else "holiday" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "הפעלה אוטומטית (כבויה כברירת מחדל)" else "Automation (off by default)", modifier = Modifier.weight(1f))
            Switch(
                checked = holidayEnabled,
                onCheckedChange = { saveHolidaySettings(it) },
            )
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            israeliHolidayCities.forEachIndexed { index, city ->
                FilterChip(
                    selected = holidayCity == index,
                    onClick = { holidayCity = index; saveHolidaySettings(holidayEnabled) },
                    label = { Text(if (hebrew) city.name else englishCityNames[city.name] ?: city.name) },
                )
            }
            FilterChip(
                selected = customLocation,
                onClick = { holidayCity = israeliHolidayCities.size; saveHolidaySettings(holidayEnabled) },
                label = { Text(if (hebrew) "קואורדינטות" else "Coordinates") },
            )
        }
        if (customLocation) {
            OutlinedTextField(holidayLatitude, { holidayLatitude = it }, label = { Text(if (hebrew) "קו רוחב" else "Latitude") })
            OutlinedTextField(holidayLongitude, { holidayLongitude = it }, label = { Text(if (hebrew) "קו אורך" else "Longitude") })
            OutlinedTextField(holidayZone, { holidayZone = it }, label = { Text(if (hebrew) "אזור זמן (למשל Asia/Jerusalem)" else "Time zone (for example Asia/Jerusalem)") })
        }
        Text(if (hebrew) "הדלקת נרות לפני השקיעה" else "Candle lighting before sunset")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(20, 30, 40).forEach { minutes ->
                FilterChip(selected = candleMinutes == minutes, onClick = { candleMinutes = minutes; saveHolidaySettings(holidayEnabled) }, label = { Text("$minutes min") })
            }
        }
        Text(if (hebrew) "צאת שבת וחג" else "Havdalah")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                HavdalahOption.MINUTES_42 to "42m",
                HavdalahOption.MINUTES_50 to "50m",
                HavdalahOption.MINUTES_72 to "72m",
                HavdalahOption.DEGREES_8_5 to "8.5°",
            ).forEach { (option, label) ->
                FilterChip(selected = havdalah == option, onClick = { havdalah = option; saveHolidaySettings(holidayEnabled) }, label = { Text(label) })
            }
        }
        TextButton(onClick = { now = Instant.now() }) { Text(if (hebrew) "רענון חישוב" else "Refresh calculation") }
        AppPickerButton(holidayPackages.parsePackageList().size, hebrew) { picker = "holiday" }
        OutlinedTextField(
            holidayPresetId,
            { holidayPresetId = it.filter { char -> char == '-' || char.isDigit() } },
            label = { Text(if (hebrew) "מזהה מסלול שבת (אופציונלי)" else "Shabbat preset ID (optional)") },
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                null to if (hebrew) "ללא שינוי" else "No change",
                ScheduledHomeMode.NORMAL.name to if (hebrew) "רגיל" else "Normal",
                ScheduledHomeMode.CONSOLE.name to if (hebrew) "קונסולה" else "Console",
                ScheduledHomeMode.MULTI_KIOSK.name to if (hebrew) "קיוסק מרובה" else "Multi kiosk",
                ScheduledHomeMode.SINGLE_KIOSK.name to if (hebrew) "קיוסק יחיד" else "Single kiosk",
            ).forEach { (mode, label) ->
                FilterChip(
                    selected = holidayHomeMode == mode,
                    onClick = { holidayHomeMode = mode; saveHolidaySettings(holidayEnabled) },
                    label = { Text(label) },
                )
            }
        }
        holidayPreview.fold(
            onSuccess = { (location, windows) ->
                windows.take(6).forEach { Text(formatHolidayWindow(it, location.zone, hebrew)) }
            },
            onFailure = { Text(it.localizedMessage ?: "Could not calculate holiday times.", color = MaterialTheme.colorScheme.error) },
        )
        Text(if (hebrew) "החישוב לפי לוח ישראל ואינו תחליף להנחיה הלכתית מקומית." else "Israeli calendar calculation; consult local rabbinic guidance.")
        }

        ScheduleSection(if (hebrew) "אזורי מיקום - Geofencing" else "Location zones - Geofencing", zones.size, expandedSection == "zones", { expandedSection = if (expandedSection == "zones") null else "zones" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (hebrew) "הרשאות מיקום ברקע נדרשות; עשויות להשפיע על הסוללה." else "Background location permission is required and may affect battery life.", modifier = Modifier.weight(1f))
            TextButton(onClick = {
                locationPermissionLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            }) { Text(if (hebrew) "הגדרת הרשאה" else "Permissions") }
        }
        zones.forEach { zone ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(zone.name)
                    Text("${zone.latitude}, ${zone.longitude} · ${zone.radiusMeters}m", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = zone.enabled, onCheckedChange = { enabled ->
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
                        status = if (hebrew) "אפשרו מיקום ברקע בהגדרות האפליקציה ואז הפעילו שוב." else "Allow background location in app settings, then enable the zone again."
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                        return@Switch
                    }
                    scope.launch {
                        val updated = zone.copy(enabled = enabled)
                        app.database.geofenceZoneDao().update(updated)
                        if (!enabled) {
                            val active = preferences.getStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet()).orEmpty() - zone.id
                            preferences.edit().putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, active).apply()
                        }
                        ScheduleBoundaryReceiver.requestRefresh(context)
                        if (enabled && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                            runCatching { GeofenceAutomation.replaceZones(context, zones.map { if (it.id == zone.id) updated else it }.filter { it.enabled }) }
                                .onFailure { status = it.localizedMessage ?: "Could not register geofence." }
                        }
                    }
                })
                TextButton(onClick = {
                    scope.launch {
                        app.database.geofenceZoneDao().delete(zone.id)
                        val active = preferences.getStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet()).orEmpty() - zone.id
                        preferences.edit().putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, active).apply()
                        refreshAutomation()
                    }
                }) { Text("×") }
            }
        }
        OutlinedTextField(zoneName, { zoneName = it }, label = { Text(if (hebrew) "שם אזור" else "Zone name") })
        OutlinedTextField(zoneLatitude, { zoneLatitude = it }, label = { Text(if (hebrew) "קו רוחב" else "Latitude") })
        OutlinedTextField(zoneLongitude, { zoneLongitude = it }, label = { Text(if (hebrew) "קו אורך" else "Longitude") })
        OutlinedTextField(zoneRadius, { zoneRadius = it.filter { char -> char.isDigit() || char == '.' } }, label = { Text(if (hebrew) "רדיוס (מטרים)" else "Radius (meters)") })
        AppPickerButton(zonePackages.parsePackageList().size, hebrew) { picker = "zone" }
        OutlinedTextField(
            zonePresetId,
            { zonePresetId = it.filter { char -> char == '-' || char.isDigit() } },
            label = { Text(if (hebrew) "מזהה מסלול (אופציונלי)" else "Preset ID (optional)") },
        )
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                null to if (hebrew) "ללא שינוי" else "No change",
                ScheduledHomeMode.NORMAL.name to if (hebrew) "רגיל" else "Normal",
                ScheduledHomeMode.CONSOLE.name to if (hebrew) "קונסולה" else "Console",
                ScheduledHomeMode.MULTI_KIOSK.name to if (hebrew) "קיוסק מרובה" else "Multi kiosk",
                ScheduledHomeMode.SINGLE_KIOSK.name to if (hebrew) "קיוסק יחיד" else "Single kiosk",
            ).forEach { (mode, label) ->
                FilterChip(selected = zoneHomeMode == mode, onClick = { zoneHomeMode = mode }, label = { Text(label) })
            }
        }
        Button(onClick = {
            try {
                val zone = GeofenceZoneEntity(
                    UUID.randomUUID().toString(),
                    zoneName.trim().also { require(it.isNotBlank()) },
                    zoneLatitude.toDouble(),
                    zoneLongitude.toDouble(),
                    zoneRadius.toFloat(),
                    zonePackages.parsePackageList().encodePackageList(),
                    homeMode = zoneHomeMode,
                    presetId = zonePresetId.toLongOrNull(),
                )
                require(zone.latitude.isFinite() && zone.latitude in -90.0..90.0)
                require(zone.longitude.isFinite() && zone.longitude in -180.0..180.0)
                require(zone.radiusMeters.isFinite() && zone.radiusMeters in 100f..100_000f)
                scope.launch {
                    try {
                        app.database.geofenceZoneDao().insert(zone)
                        zoneName = ""
                        status = if (hebrew) "האזור נשמר כבוי." else "Zone saved disabled."
                    } catch (error: Exception) {
                        status = error.localizedMessage ?: "Could not save zone."
                    }
                }
            } catch (error: Exception) {
                status = error.localizedMessage ?: "Invalid geofence."
            }
        }) { Text(if (hebrew) "הוסף אזור מיקום" else "Add location zone") }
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
    picker?.let { target ->
        if (target == "weekly") {
            ScheduleAppPickerDialog(
                apps = apps,
                selectedActions = selectedAppActions,
                launcherMode = homeMode != ScheduledHomeMode.NORMAL,
                hebrew = hebrew,
                onDismiss = { picker = null },
            ) { updated ->
                selectedAppActions = updated
                selectedPackages = updated.keys
                picker = null
            }
        } else {
            val selected = when (target) {
                "preset" -> presetPackages.parsePackageList()
                "quota" -> quotaPackages.parsePackageList()
                "holiday" -> holidayPackages.parsePackageList()
                else -> zonePackages.parsePackageList()
            }
            AppPickerDialog(apps, selected, hebrew, onDismiss = { picker = null }) { updated ->
                when (target) {
                    "preset" -> presetPackages = updated.encodePackageList()
                    "quota" -> quotaPackages = updated.encodePackageList()
                    "holiday" -> {
                        holidayPackages = updated.encodePackageList()
                        saveHolidaySettings(holidayEnabled)
                    }
                    else -> zonePackages = updated.encodePackageList()
                }
                picker = null
            }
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
private fun ScheduleAppPickerDialog(
    apps: List<LauncherApp>,
    selectedActions: Map<String, ScheduledAppAction>,
    launcherMode: Boolean,
    hebrew: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Map<String, ScheduledAppAction>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf(selectedActions) }
    val matching = remember(apps, query) {
        apps.filter { it.label.contains(query, true) || it.packageName.contains(query, true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (hebrew) "בחירת אפליקציות" else "Choose apps") },
        text = {
            Column {
                OutlinedTextField(
                    query,
                    { query = it },
                    label = { Text(if (hebrew) "חיפוש אפליקציות" else "Search apps") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                if (!launcherMode) {
                    Text(
                        if (hebrew) "בחר פעולה לכל אפליקציה שסימנת." else "Choose an action for every selected app.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    items(matching, key = { it.packageName }) { item ->
                        val action = checked[item.packageName]
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LauncherAppIcon(item, Modifier.size(40.dp))
                                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                    Text(item.label)
                                    Text(item.packageName, style = MaterialTheme.typography.bodySmall)
                                }
                                Checkbox(
                                    checked = action != null,
                                    onCheckedChange = { selected ->
                                        checked = if (!selected) {
                                            checked - item.packageName
                                        } else {
                                            checked + (item.packageName to if (launcherMode || item.system) {
                                                ScheduledAppAction.NORMAL
                                            } else {
                                                ScheduledAppAction.SUSPEND
                                            })
                                        }
                                    },
                                )
                            }
                            if (action != null && !launcherMode) {
                                if (item.system) {
                                    Text(
                                        if (hebrew) "אפליקציית מערכת: נבחר מצב רגיל בלבד." else "System app: normal mode only.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                } else {
                                    FlowRow(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        listOf(
                                            ScheduledAppAction.NORMAL to if (hebrew) "רגיל" else "Normal",
                                            ScheduledAppAction.HIDE to if (hebrew) "הסתרה מלאה" else "Hide",
                                            ScheduledAppAction.SUSPEND to if (hebrew) "הקפאה" else "Suspend",
                                        ).forEach { (option, label) ->
                                            FilterChip(
                                                selected = action == option,
                                                onClick = { checked = checked + (item.packageName to option) },
                                                label = { Text(label) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(checked) }) {
                Text(if (hebrew) "אישור" else "Confirm")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (hebrew) "ביטול" else "Cancel") }
        },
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
            focusedTextColor = Color(0xFFF8FAFC),
            unfocusedTextColor = Color(0xFFF8FAFC),
            focusedContainerColor = ManulPalette.secondary,
            unfocusedContainerColor = ManulPalette.secondary,
            focusedBorderColor = ManulPalette.secondaryBorder,
            unfocusedBorderColor = Color(0xFF1E293B),
            focusedLabelColor = ManulPalette.secondaryBorder,
            unfocusedLabelColor = Color(0xFF94A3B8),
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
