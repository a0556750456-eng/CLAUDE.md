package com.manul.lock

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first

internal data class AutomationPreset(
    val id: Long,
    val name: String,
    val packages: Set<String>,
    val homeMode: ScheduledHomeMode? = null,
    val appPolicy: ScheduledAppPolicy = ScheduledAppPolicy.BLOCK_DURING_RANGE,
    val userRestrictions: Set<String> = emptySet(),
)

internal object StageTenAutomation {
    private const val TAG = "ManulAutomation"
    const val PREF_SHABBAT_ENABLED = "stage10_shabbat_enabled"
    const val PREF_SHABBAT_CITY = "stage10_shabbat_city"
    const val PREF_SHABBAT_LAT = "stage10_shabbat_latitude"
    const val PREF_SHABBAT_LON = "stage10_shabbat_longitude"
    const val PREF_CANDLE_MINUTES = "stage10_candle_minutes"
    const val PREF_HAVDALAH = "stage10_havdalah"
    const val PREF_ACTIVE_PRESET_ID = "stage10_active_preset_id"
    const val PREF_SHABBAT_PRESET_ID = "stage10_shabbat_preset_id"
    private const val PREF_LEGACY_SHABBAT_CLEANED = "stage10_legacy_shabbat_cleaned"

    suspend fun refresh(app: ManulApplication, reRegisterGeofences: Boolean = false): Instant? {
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val preferences = app.securePreferences
        if (!preferences.getBoolean(PREF_LEGACY_SHABBAT_CLEANED, false)) {
            check(
                preferences.edit()
                    .putBoolean(PREF_SHABBAT_ENABLED, false)
                    .remove(PREF_SHABBAT_CITY)
                    .remove(PREF_SHABBAT_LAT)
                    .remove(PREF_SHABBAT_LON)
                    .remove("stage10_shabbat_zone")
                    .remove(PREF_CANDLE_MINUTES)
                    .remove(PREF_HAVDALAH)
                    .remove("stage10_shabbat_packages")
                    .remove("stage10_shabbat_home_mode")
                    .remove(PREF_SHABBAT_PRESET_ID)
                    .putBoolean(PREF_LEGACY_SHABBAT_CLEANED, true)
                    .commit(),
            ) { "Could not retire legacy automatic holiday rules." }
        }
        val schedules = app.database.weeklyScheduleDao().getAll().map { it.toWeeklyScheduleRule() }
        val schedule = resolveWeeklySchedules(schedules, now, zone)
        val zones = app.database.geofenceZoneDao().getAll().filter { it.enabled }
        val activeZoneIds = preferences.getStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet()).orEmpty()
        // A zone inside its geofence only applies during its optional
        // active-hours window; with the toggle off it applies always.
        val activeZones = zones.filter {
            it.id in activeZoneIds && it.isWithinActiveHours(now.atZone(zone).toLocalTime())
        }
        val activePresetIds = schedule.activePresetIds.toMutableSet()
        activeZones.mapNotNullTo(activePresetIds) { it.presetId }
        preferences.getLong(PREF_ACTIVE_PRESET_ID, Long.MIN_VALUE)
            .takeIf { it != Long.MIN_VALUE }
            ?.let(activePresetIds::add)

        val customPresets = app.database.automationPresetDao().observeAll().first().map { entity ->
            AutomationPreset(
                entity.id,
                entity.name,
                entity.packageNames.parsePackageList(),
                entity.homeMode?.let(ScheduledHomeMode::valueOf),
                ScheduledAppPolicy.valueOf(entity.appPolicy),
                entity.userRestrictions.parsePackageList(),
            )
        }
        val presetById = customPresets.associateBy { it.id }
        val presetPackages = activePresetIds.flatMapTo(mutableSetOf()) { id ->
            val preset = presetById[id] ?: return@flatMapTo emptySet()
            when (preset.appPolicy) {
                ScheduledAppPolicy.BLOCK_DURING_RANGE -> preset.packages
                ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE -> launchablePackages(app) - preset.packages
            }
        }
        val presetRestrictions = activePresetIds.flatMapTo(mutableSetOf()) { id ->
            presetById[id]?.userRestrictions.orEmpty()
        }
        val linkedHome = schedule.homeScheduleId?.let { scheduleId ->
            schedules.firstOrNull { it.id == scheduleId }?.let { rule ->
                rule.homeMode ?: rule.presetId?.let { presetById[it]?.homeMode }
            }
        }
        val manualPresetHome = if (preferences.getLong(PREF_ACTIVE_PRESET_ID, Long.MIN_VALUE) != Long.MIN_VALUE) {
            presetById[preferences.getLong(PREF_ACTIVE_PRESET_ID, Long.MIN_VALUE)]?.homeMode
        } else null
        val quotaDecision = try {
            evaluateQuotas(app, now, zone)
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Daily quota evaluation is unavailable", error)
            app.recordLog("ERROR", "מכסות זמן יומיות אינן פעילות: ${error.message}")
            QuotaDecision(emptyMap(), emptySet(), null)
        } catch (error: SecurityException) {
            Log.e(TAG, "Daily quota evaluation is unavailable", error)
            app.recordLog("ERROR", "מכסות זמן יומיות דורשות הרשאת Usage Access.")
            QuotaDecision(emptyMap(), emptySet(), null)
        }
        PolicyEnforcementManager.setSourcePackages(
            app,
            RestrictionSource.SCHEDULE,
            schedule.blockedPackages,
        )
        PolicyEnforcementManager.setSourcePackages(app, RestrictionSource.PRESET, presetPackages)
        PolicyEnforcementManager.setSourcePackages(app, RestrictionSource.QUOTA, quotaDecision.blockedPackages)
        PolicyEnforcementManager.setSourcePackages(app, RestrictionSource.SHABBAT, emptySet())
        SettingPolicyEnforcementManager.setSourceRestrictions(
            app,
            SettingRestrictionSource.PRESET,
            presetRestrictions,
        )

        try {
            GeofenceAutomation.replaceZones(app, zones, force = reRegisterGeofences)
        } catch (error: Exception) {
            Log.e(TAG, "Geofence registration is unavailable", error)
            app.recordLog("ERROR", "אזורי מיקום אינם פעילים: ${error.message}")
        }
        val zonePackages = activeZones.flatMapTo(mutableSetOf()) { it.packageNames.parsePackageList() }
        PolicyEnforcementManager.setSourcePackages(app, RestrictionSource.GEOFENCE, zonePackages)

        val chosenHome = linkedHome
            ?: schedule.homeMode
            ?: activeZones.asSequence().mapNotNull { it.homeMode?.let { mode -> runCatching { ScheduledHomeMode.valueOf(mode) }.getOrNull() } }.firstOrNull()
            ?: activeZones.asSequence().mapNotNull { it.presetId?.let { id -> presetById[id]?.homeMode } }.firstOrNull()
            ?: manualPresetHome
        synchronized(ManulHomeLauncher) {
            val oldHome = preferences.getString(ManulHomeLauncher.SCHEDULED_HOME_MODE, null)
            val exitingHome = preferences.getBoolean(ManulHomeLauncher.HOME_EXIT_OVERRIDE, false)
            val scheduledMode = chosenHome?.name
            val newHome = ManulHomeLauncher.scheduledHomeAfterExit(scheduledMode, exitingHome)
            if (exitingHome && (scheduledMode == null || scheduledMode == "NORMAL")) {
                check(preferences.edit().putBoolean(ManulHomeLauncher.HOME_EXIT_OVERRIDE, false).commit()) {
                    "Could not clear the Home exit override."
                }
            }
            if (oldHome != newHome) {
                check(preferences.edit().putString(ManulHomeLauncher.SCHEDULED_HOME_MODE, newHome).commit()) {
                    "Could not save scheduled Home mode."
                }
                val active = ManulHomeLauncher.reconcile(app, preferences)
                if (!MainActivity.settingsVisible) {
                    app.startActivity(if (active) ManulHomeLauncher.launcherIntent(app) else ManulHomeLauncher.stockHomeIntent())
                }
            }
        }
        val zoneBoundary = zones.mapNotNull { it.nextActiveHoursBoundary(now, zone) }.minOrNull()
        return listOfNotNull(schedule.nextBoundary, quotaDecision.nextDeadline, zoneBoundary).minOrNull()
    }

    private suspend fun evaluateQuotas(app: ManulApplication, now: Instant, zone: ZoneId): QuotaDecision {
        val quotas = app.database.dailyQuotaDao().getAll()
            .filter { it.enabled }
            .map { DailyQuotaRule(it.id, true, it.packageNames.parsePackageList(), it.allowanceMinutes * 60_000L) }
        if (quotas.isEmpty()) return QuotaDecision(emptyMap(), emptySet(), null)
        val appOps = app.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val permission = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName)
        check(permission == AppOpsManager.MODE_ALLOWED) { "Usage access is required for daily quotas." }
        val start = zoneLocalStart(now, zone)
        val manager = app.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = manager.queryEvents(start.minusSeconds(24 * 60 * 60L).toEpochMilli(), now.toEpochMilli())
        val parser = UsageEvents.Event()
        val initial = mutableMapOf<String, String>()
        var interactive = true
        val timeline = mutableListOf<QuotaUsageEvent>()
        while (events.hasNextEvent()) {
            events.getNextEvent(parser)
            val at = Instant.ofEpochMilli(parser.timeStamp)
            val activityId = "${parser.packageName}:${parser.className.orEmpty()}"
            val mapped = when (parser.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED ->
                    QuotaUsageEvent.Resumed(at, activityId, parser.packageName)
                UsageEvents.Event.ACTIVITY_PAUSED ->
                    QuotaUsageEvent.Paused(at, activityId)
                UsageEvents.Event.SCREEN_INTERACTIVE -> QuotaUsageEvent.Screen(at, true)
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> QuotaUsageEvent.Screen(at, false)
                else -> null
            } ?: continue
            if (at < start) {
                when (mapped) {
                    is QuotaUsageEvent.Resumed -> initial[activityId] = mapped.packageName
                    is QuotaUsageEvent.Paused -> initial.remove(activityId)
                    is QuotaUsageEvent.Screen -> interactive = mapped.interactive
                }
            } else {
                timeline += mapped
            }
        }
        val today = now.atZone(zone).toLocalDate()
        val nextDayStart = today.plusDays(1).atStartOfDay(zone).toInstant()
        val result = resolveDailyQuotas(quotas, start, now, nextDayStart, initial, interactive, timeline)
        return result.copy(nextDeadline = listOfNotNull(result.nextDeadline, nextDayStart).minOrNull())
    }

    private fun zoneLocalStart(now: Instant, zone: ZoneId): Instant =
        now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()

    private fun launchablePackages(context: Context): Set<String> =
        context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.MATCH_ALL,
        ).mapNotNullTo(mutableSetOf()) { it.activityInfo?.packageName }
            .filterNotTo(mutableSetOf()) { it == context.packageName || isEssentialPackage(context, it) }
}

internal fun String?.parsePackageList(): Set<String> =
    this.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).toSet()

internal fun Set<String>.encodePackageList(): String =
    onEach { require(it.matches(Regex("[A-Za-z0-9_.]+"))) }.sorted().joinToString(",")

