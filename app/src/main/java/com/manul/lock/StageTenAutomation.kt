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
import com.manul.lock.security.PasswordManager
import kotlinx.coroutines.CancellationException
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
    // Time vs location priority, chosen at the top of time management.
    // Default: location is stronger.
    const val PREF_TIME_LOCATION_PRIORITY = "stage10_time_location_priority"

    // Scheduled-launcher app list, separate from the restriction list,
    // configured only inside time management. The overlay keys are what
    // the launcher screens read while a scheduled launcher is active;
    // permanent launcher selections are never overwritten.
    const val PREF_SCHEDULED_LAUNCHER_MODE = "stage10_scheduled_launcher_mode"
    const val PREF_SCHEDULED_LAUNCHER_APPS = "stage10_scheduled_launcher_apps"

    fun scheduleLauncherAppsKey(scheduleId: Long): String =
        "stage10_schedule_launcher_apps_$scheduleId"

    fun scheduleLauncherAutoHomeKey(scheduleId: Long): String =
        "stage10_schedule_launcher_auto_home_$scheduleId"

    fun timeLocationPriority(preferences: android.content.SharedPreferences): TimeLocationPriority =
        runCatching {
            TimeLocationPriority.valueOf(
                preferences.getString(PREF_TIME_LOCATION_PRIORITY, null)
                    ?: TimeLocationPriority.LOCATION_STRONGER.name,
            )
        }.getOrDefault(TimeLocationPriority.LOCATION_STRONGER)
    const val PREF_SHABBAT_PRESET_ID = "stage10_shabbat_preset_id"
    private const val PREF_LEGACY_SHABBAT_CLEANED = "stage10_legacy_shabbat_cleaned"
    // Last automation failures, shown in StageTenScreen instead of only
    // being logged: a quota/geofence/enum problem must be visible where
    // the user configured it. Cleared on the next successful refresh.
    const val PREF_QUOTA_ERROR = "stage10_quota_error"
    const val PREF_ACTIVE_QUOTA_IDS = "stage10_active_quota_ids"
    const val PREF_GEOFENCE_ERROR = "stage10_geofence_error"
    const val PREF_AUTOMATION_ERROR = "stage10_automation_error"

    suspend fun refresh(
        app: ManulApplication,
        reRegisterGeofences: Boolean = false,
        skipGeofenceRegistration: Boolean = false,
    ): Instant? {
        val now = Instant.now()
        val timeZone = ZoneId.systemDefault()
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
        val schedules = app.database.weeklyScheduleDao().getAll().mapNotNull { stored ->
            // One corrupt/legacy enum value must not kill every
            // automation refresh; skip that rule and surface the error.
            runCatching { stored.toWeeklyScheduleRule() }
                .onFailure { error ->
                    Log.e(TAG, "Skipping schedule ${stored.schedule.id} with invalid data", error)
                    app.recordLog("ERROR", "לוח זמנים ${stored.schedule.id} דולג בגלל נתון לא תקין: ${error.message}")
                    preferences.edit()
                        .putString(PREF_AUTOMATION_ERROR, "schedule:${stored.schedule.id}:${error.message}")
                        .apply()
                }
                .getOrNull()
        }.filter { !it.enabled || (it.days.isNotEmpty() && it.ranges.isNotEmpty()) }
        val schedule = resolveWeeklySchedules(schedules, now, timeZone)
        val zones = app.database.geofenceZoneDao().getAll().filter { it.enabled }
        // Hard GPS entry, easy exit. Cellular data never enters and
        // never revives a zone after exit proof; it only proves a
        // drastic far exit after entry. Open-in-zone is a finite
        // lease; closed-in-zone stays closed until exit proof.
        try { GeofenceTransitionReceiver.evaluateCellularExit(app) } catch (error: Exception) { Log.w(TAG, "Cellular exit check failed", error) }
        val rebootUnknown = GeofenceTransitionReceiver.consumeRebootUnknown(preferences)
        val activeZoneIds = preferences.getStringSet(
            GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet(),
        ).orEmpty().toMutableSet()
        val nowMs = now.toEpochMilli()
        val zoneGroups = zones.groupBy { it.effectiveGroupId }.values
        val speakingGroupIds = mutableSetOf<String>()
        var nextLocationBoundaryMs: Long? = null
        fun noteBoundary(atMs: Long) {
            if (atMs > nowMs) {
                nextLocationBoundaryMs = minOf(nextLocationBoundaryMs ?: atMs, atMs)
            }
        }
        for (group in zoneGroups) {
            val first = group.first()
            val groupId = first.effectiveGroupId
            val openPolicy =
                first.appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE.name
            val provenInside = preferences.getBoolean(
                GeofenceTransitionReceiver.provenInsideKey(groupId), false,
            )
            val exitProven = preferences.getBoolean(
                GeofenceTransitionReceiver.exitProvenKey(groupId), false,
            )
            if (rebootUnknown) {
                if (openPolicy || !provenInside || exitProven) {
                    // First start / reboot indoors: waiting, never
                    // opened by cellular data.
                    activeZoneIds -= group.map { it.id }.toSet()
                } else {
                    // Closed-in-zone with entry proof before reboot
                    // stays closed until exit proof.
                    activeZoneIds += group.map { it.id }
                }
            }
            val leaseUntil = preferences.getLong(
                GeofenceTransitionReceiver.leaseUntilKey(groupId), 0L,
            )
            val suspectSince = listOf(
                preferences.getLong(GeofenceTransitionReceiver.suspectSinceKey(groupId), 0L),
            ).plus(group.map {
                preferences.getLong(GeofenceTransitionReceiver.suspectSinceKey(it.id), 0L)
            }).filter { it > 0L }.minOrNull() ?: 0L
            val candidateSince = preferences.getString(
                GeofenceTransitionReceiver.drasticCandidateKey(groupId), null,
            )?.split('|')?.getOrNull(1)?.toLongOrNull() ?: 0L
            if (candidateSince > 0L) noteBoundary(candidateSince + DrasticCellExit.STABLE_MS)
            val groupActive = group.any { it.id in activeZoneIds }
            if (groupActive && openPolicy) {
                noteBoundary(leaseUntil)
                if (suspectSince > 0L) {
                    noteBoundary(suspectSince + GeofenceTransitionReceiver.SUSPECT_GRACE_MS)
                }
                // No GPS in a shelter, a geofence EXIT hint, motion
                // or an antenna change is not exit proof and never
                // disconnects by itself. Only the long lease ending
                // (or proven GPS / drastic cellular exit) ends it.
                val leaseExpired = leaseUntil <= nowMs
                if (leaseExpired) {
                    activeZoneIds -= group.map { it.id }.toSet()
                    preferences.edit()
                        .putBoolean(GeofenceTransitionReceiver.provenInsideKey(groupId), false)
                        .remove(GeofenceTransitionReceiver.leaseUntilKey(groupId))
                        .remove(GeofenceTransitionReceiver.suspectSinceKey(groupId))
                        .apply()
                }
            }
            val stillActive = group.any { it.id in activeZoneIds }
            val leaseValid = !openPolicy || leaseUntil > nowMs
            if (stillActive && provenInside && !exitProven && leaseValid &&
                first.isActiveAt(now.atZone(timeZone))
            ) {
                speakingGroupIds += groupId
            }
            // Clear legacy city state: it must never speak again.
            preferences.edit()
                .remove(GeofenceTransitionReceiver.cityActiveKey(groupId))
                .remove(GeofenceTransitionReceiver.cityCellsKey(groupId))
                .remove(CellZoneManager.enabledKey(groupId))
                .remove(CellZoneManager.prefKey(groupId))
                .apply()
        }
        preferences.edit()
            .putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, activeZoneIds)
            .apply()
        val activeZones = zones.filter {
            it.effectiveGroupId in speakingGroupIds
        }
        val activePresetIds = schedule.activePresetIds.toMutableSet()
        activeZones.mapNotNullTo(activePresetIds) { it.presetId }
        preferences.getLong(PREF_ACTIVE_PRESET_ID, Long.MIN_VALUE)
            .takeIf { it != Long.MIN_VALUE }
            ?.let(activePresetIds::add)

        val customPresets = app.database.automationPresetDao().observeAll().first().mapNotNull { entity ->
            runCatching {
                AutomationPreset(
                    entity.id,
                    entity.name,
                    entity.packageNames.parsePackageList(),
                    entity.homeMode?.let(ScheduledHomeMode::valueOf),
                    ScheduledAppPolicy.valueOf(entity.appPolicy),
                    entity.userRestrictions.parsePackageList(),
                )
            }.onFailure { error ->
                Log.e(TAG, "Skipping preset ${entity.id} with invalid data", error)
                app.recordLog("ERROR", "מצב אישי ${entity.id} דולג בגלל נתון לא תקין: ${error.message}")
                preferences.edit()
                    .putString(PREF_AUTOMATION_ERROR, "preset:${entity.id}:${error.message}")
                    .apply()
            }.getOrNull()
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
            evaluateQuotas(app, now, timeZone).also {
                if (preferences.contains(PREF_QUOTA_ERROR)) {
                    preferences.edit().remove(PREF_QUOTA_ERROR).apply()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Any quota failure (permission, usage-stats, bad data) is a
            // visible state, not a silent "no quota": keep enforcing
            // nothing for quotas, record why, and retry soon below.
            Log.e(TAG, "Daily quota evaluation is unavailable", error)
            val message = if (error is SecurityException) {
                "מכסות זמן יומיות דורשות הרשאת Usage Access."
            } else {
                "מכסות זמן יומיות אינן פעילות: ${error.message}"
            }
            app.recordLog("ERROR", message)
            preferences.edit().putString(PREF_QUOTA_ERROR, message).apply()
            QuotaDecision(emptyMap(), emptySet(), now.plusSeconds(300))
        }
        preferences.edit().putStringSet(
            PREF_ACTIVE_QUOTA_IDS,
            quotaDecision.exhaustedQuotaIds.mapTo(mutableSetOf()) { it.toString() },
        ).apply()
        // Geofence registration first: if it fails, the recorded active
        // zones are stale, so zone enforcement is dropped (and the
        // failure is a visible state) instead of enforcing old zones.
        var geofenceFailed = preferences.contains(PREF_GEOFENCE_ERROR)
        if (!skipGeofenceRegistration) {
            try {
                GeofenceAutomation.replaceZones(app, zones, force = reRegisterGeofences)
                // replaceZones is asynchronous. Do not clear a previous error
                // just because the request was queued; GeofenceAutomation clears
                // it only after Play services confirms registration succeeded.
                geofenceFailed = preferences.contains(PREF_GEOFENCE_ERROR)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                geofenceFailed = true
                Log.e(TAG, "Geofence registration is unavailable", error)
                val message = "אזורי מיקום אינם פעילים: ${error.message}"
                app.recordLog("ERROR", message)
                preferences.edit().putString(PREF_GEOFENCE_ERROR, message).apply()
            }
        }
        // Speak-only-when-true: a zone speaks only after hard GPS
        // entry, inside its lease and active days/hours. Outside,
        // unknown, expired or exit-proven: silent and waiting.
        val zoneDecisions = zoneGroups.map { group ->
            val zone = group.first()
            val groupId = zone.effectiveGroupId
            val exitProven = preferences.getBoolean(
                GeofenceTransitionReceiver.exitProvenKey(groupId), false,
            )
            val presence = when {
                groupId in speakingGroupIds -> ZonePresence.GPS_INSIDE
                exitProven -> ZonePresence.GPS_OUTSIDE
                else -> ZonePresence.UNKNOWN
            }
            resolveZoneRule(
                policy = runCatching { ScheduledAppPolicy.valueOf(zone.appPolicy) }
                    .getOrDefault(ScheduledAppPolicy.BLOCK_DURING_RANGE),
                action = runCatching { ScheduledAppAction.valueOf(zone.appAction) }
                    .getOrDefault(ScheduledAppAction.DISABLE),
                insideVerified = presence == ZonePresence.GPS_INSIDE,
                inActiveHours = zone.isActiveAt(now.atZone(timeZone)),
                placeKnown = !geofenceFailed || presence == ZonePresence.GPS_INSIDE,
                packages = zone.packageNames.parsePackageList(),
                presence = presence,
            )
        }
        val rawZoneSuspendedPackages = zoneDecisions.flatMapTo(mutableSetOf()) { it.suspendedPackages }
        val rawZoneHiddenPackages = zoneDecisions.flatMapTo(mutableSetOf()) { it.hiddenPackages }
        val zoneGovernedPackages = zoneDecisions.flatMapTo(mutableSetOf()) { it.governedPackages }
        val priority = timeLocationPriority(preferences)
        val priorityDecision = resolveTimeLocationPriority(
            priority = priority,
            scheduleHiddenPackages = schedule.hiddenPackages,
            scheduleSuspendedPackages = schedule.suspendedPackages,
            scheduleGovernedPackages = schedule.governedPackages,
            zoneHiddenPackages = rawZoneHiddenPackages,
            zoneSuspendedPackages = rawZoneSuspendedPackages,
            zoneGovernedPackages = zoneGovernedPackages,
        )
        val zoneSuspendedPackages = priorityDecision.zoneSuspendedPackages
        val zoneHiddenPackages = priorityDecision.zoneHiddenPackages
        // Automatic open truly opens inside its clock window, right
        // now -- except where location is stronger and an in-force
        // zone governs the same app: there the zone alone decides
        // open or closed, and the clock must not reopen a zone-closed
        // app or keep a zone-open app disabled. Publish only that
        // effective open set before any source is applied, so
        // suspension reconciliation drops these packages from every
        // source, and unhide them below.
        val effectiveOpenPackages = effectiveOpenWindowPackages(
            priority = priority,
            openPackages = schedule.openPackages,
            zoneGovernedPackages = zoneGovernedPackages,
        )
        val previousOpenPackages = preferences.getStringSet(
            "stage10_open_window_packages", emptySet(),
        ).orEmpty()
        preferences.edit()
            .putStringSet("stage10_open_window_packages", effectiveOpenPackages)
            .apply()
        (previousOpenPackages - effectiveOpenPackages).forEach { packageName ->
            runCatching { setOpenWindowHiddenOverride(app, packageName, open = false) }
        }

        // Apply every restriction source as one unit with one retry: a
        // failure halfway used to leave a mix of old and new sources
        // enforced with no indication. All decisions above are already
        // computed, so retrying the apply block is idempotent.
        var enforcementError: Exception? = null
        repeat(2) { attempt ->
            if (attempt == 0 || enforcementError != null) {
                try {
                    // Weekly schedules use true app hiding, not Android package
                    // suspension. Clearing this source also releases any
                    // legacy schedule-owned suspension without touching
                    // suspensions owned by manual, remote, quota or other sources.
                    PolicyEnforcementManager.setSourcePackages(
                        app,
                        RestrictionSource.SCHEDULE,
                        priorityDecision.scheduleSuspendedPackages,
                    )
                    PolicyEnforcementManager.setSourcePackages(app, RestrictionSource.PRESET, presetPackages - effectiveOpenPackages)
                    PolicyEnforcementManager.setSourcePackages(app, RestrictionSource.QUOTA, quotaDecision.blockedPackages - effectiveOpenPackages)
                    PolicyEnforcementManager.setSourcePackages(app, RestrictionSource.SHABBAT, emptySet())
                    PolicyEnforcementManager.setSourcePackages(app, RestrictionSource.GEOFENCE, zoneSuspendedPackages)
                    SettingPolicyEnforcementManager.setSourceRestrictions(
                        app,
                        SettingRestrictionSource.PRESET,
                        presetRestrictions,
                    )
                    enforcementError = null
                    return@repeat
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    enforcementError = error
                    Log.e(TAG, "Automation enforcement attempt ${attempt + 1} failed", error)
                }
            }
        }
        if (enforcementError != null) {
            val message = "החלת הגבלות האוטומציה נכשלה. נסה שוב מאוחר יותר."
            app.recordLog("ERROR", message)
            preferences.edit().putString(PREF_AUTOMATION_ERROR, message).apply()
            // Do not change the Home mode on top of failed enforcement;
            // ask for a near retry instead of waiting for a boundary.
            val zoneBoundary = zones.mapNotNull { it.nextActiveHoursBoundary(now, timeZone) }.minOrNull()
            return listOfNotNull(
                schedule.nextBoundary,
                quotaDecision.nextDeadline,
                zoneBoundary,
                now.plusSeconds(300),
            ).minOrNull()
        }
        // Weekly schedules hide apps with DevicePolicyManager.setApplicationHidden.
        // This preserves app data, account state and runtime permissions; it
        // does not disable the package or uninstall it.
        // Defense in depth: never let a stale or edited schedule hide an
        // essential system package. The picker already filters these, but
        // enforcement must validate persisted rules too.
        val safeScheduledHiddenPackages = priorityDecision.scheduleHiddenPackages.filterNot { packageName ->
            isEssentialPackage(app, packageName)
        }.toSet()
        val scheduleHideFailures = mutableListOf<Pair<String, Exception>>()
        safeScheduledHiddenPackages.forEach { packageName ->
            runCatching {
                setManulApplicationHidden(
                    app,
                    packageName,
                    hidden = true,
                    source = HiddenAppSources.SCHEDULE,
                )
            }.onFailure { error ->
                val exception = error as? Exception ?: RuntimeException(error)
                scheduleHideFailures += packageName to exception
                Log.e(TAG, "Could not hide scheduled app $packageName", error)
                app.recordLog(
                    "ERROR",
                    "הסתרת אפליקציה לפי לוח זמנים נכשלה ($packageName): ${error.message}",
                )
            }
        }

        // If a schedule itself hid an app, the end of its window
        // releases only the schedule source. A manual/remote/parental
        // hide underneath stays hidden until explicitly unhidden.
        hiddenAppLedger(app).values
            .filter {
                HiddenAppSources.SCHEDULE in it.sources &&
                    it.packageName !in safeScheduledHiddenPackages
            }
            .forEach { record ->
                runCatching {
                    unhideManulApplicationForSource(
                        app,
                        record.packageName,
                        HiddenAppSources.SCHEDULE,
                    )
                }.onFailure { error ->
                    Log.e(TAG, "Could not release schedule-hidden ${record.packageName}", error)
                    app.recordLog(
                        "ERROR",
                        "החזרת ${record.label} בסוף חלון התזמון נכשלה: ${error.message}",
                    )
                }
            }
        val safeZoneHiddenPackages = zoneHiddenPackages.filterNot { packageName ->
            isEssentialPackage(app, packageName)
        }.toSet()
        val zoneHideFailures = mutableSetOf<String>()
        safeZoneHiddenPackages.forEach { packageName ->
            runCatching {
                setManulApplicationHidden(app, packageName, hidden = true, source = HiddenAppSources.GEOFENCE)
            }.onFailure { error ->
                zoneHideFailures += packageName
                Log.e(TAG, "Could not hide zone app $packageName", error)
            }
        }
        if (zoneHideFailures.isNotEmpty()) {
            zoneHideFailures.forEach { packageName ->
                runCatching { removeHiddenAppSource(app, packageName, HiddenAppSources.GEOFENCE) }
            }
            runCatching {
                PolicyEnforcementManager.setSourcePackages(
                    app, RestrictionSource.GEOFENCE, zoneSuspendedPackages + zoneHideFailures,
                )
            }
        }
        hiddenAppLedger(app).values
            .filter { HiddenAppSources.GEOFENCE in it.sources && it.packageName !in safeZoneHiddenPackages }
            .forEach { record ->
                runCatching { unhideManulApplicationForSource(app, record.packageName, HiddenAppSources.GEOFENCE) }
                    .onFailure { error ->
                        Log.e(TAG, "Could not release zone-hidden ${record.packageName}", error)
                        app.recordLog("ERROR", "החזרת ${record.label} ביציאה מהאזור נכשלה: ${error.message}")
                    }
            }
        effectiveOpenPackages.forEach { packageName ->
            runCatching { setOpenWindowHiddenOverride(app, packageName, open = true) }
                .onFailure { Log.e(TAG, "Could not open $packageName", it) }
        }
        if (scheduleHideFailures.isNotEmpty()) {
            // Some packages refuse hiding (protected system apps).
            // Fall back to suspension so they are still blocked, and
            // never show the technical rejection to the user.
            val fallback = scheduleHideFailures.map { it.first }.toSet()
            fallback.forEach { packageName ->
                runCatching { removeHiddenAppSource(app, packageName, HiddenAppSources.SCHEDULE) }
            }
            val fallbackOk = runCatching {
                PolicyEnforcementManager.setSourcePackages(
                    app,
                    RestrictionSource.SCHEDULE,
                    priorityDecision.scheduleSuspendedPackages + fallback,
                )
            }.isSuccess
            if (!fallbackOk) {
                preferences.edit()
                    .putString(
                        PREF_AUTOMATION_ERROR,
                        "חלק מהאפליקציות לא נחסמו כרגע. זה ינוסה שוב אוטומטית.",
                    )
                    .apply()
                return listOfNotNull(schedule.nextBoundary, now.plusSeconds(300)).minOrNull()
            }
            if (preferences.getString(PREF_AUTOMATION_ERROR, "").orEmpty()
                    .startsWith("schedule-hide:")
            ) {
                preferences.edit().remove(PREF_AUTOMATION_ERROR).apply()
            }
        }

        if (preferences.contains(PREF_AUTOMATION_ERROR) &&
            !preferences.getString(PREF_AUTOMATION_ERROR, "").orEmpty().startsWith("schedule:") &&
            !preferences.getString(PREF_AUTOMATION_ERROR, "").orEmpty().startsWith("preset:")
        ) {
            preferences.edit().remove(PREF_AUTOMATION_ERROR).apply()
        }

        val scheduleHome = linkedHome ?: schedule.homeMode
        val zoneHome = activeZones.asSequence().mapNotNull { it.homeMode?.let { mode -> runCatching { ScheduledHomeMode.valueOf(mode) }.getOrNull() } }.firstOrNull()
            ?: activeZones.asSequence().mapNotNull { it.presetId?.let { id -> presetById[id]?.homeMode } }.firstOrNull()
        // Same priority as app restrictions: the stronger side's Home
        // mode wins when both a schedule and a zone ask for one.
        val chosenHome = when (priority) {
            TimeLocationPriority.LOCATION_STRONGER -> zoneHome ?: scheduleHome
            TimeLocationPriority.TIME_STRONGER -> scheduleHome ?: zoneHome
        } ?: manualPresetHome
        // Automation must never trap the user: a scheduled/zone/preset
        // kiosk or console is applied only when a master password exists
        // to exit with (same rule as manual setMode). Without one the
        // scheduled mode is dropped, which is also the free-exit path
        // for a mode that was already active when the password was removed.
        val hasMaster = PasswordManager(EncryptedPasswordStore(preferences)).hasMasterPassword
        val guardedHome = if (!hasMaster && chosenHome != null &&
            chosenHome != ScheduledHomeMode.NORMAL
        ) {
            val message = "מצב קיוסק/קונסולה מתוזמן לא הופעל כי לא הוגדרה סיסמת מנהל ליציאה."
            Log.e(TAG, message)
            app.recordLog("ERROR", message)
            preferences.edit().putString(PREF_AUTOMATION_ERROR, message).apply()
            null
        } else {
            chosenHome
        }
        // Scheduled-launcher overlay: only when the winning Home mode
        // came from a schedule (not a zone or manual preset). The
        // launcher screens read this instead of the permanent lists
        // while it is set, and it is cleared with the window.
        val homeRule = schedules.firstOrNull { it.id == schedule.homeScheduleId }
            ?: schedules.firstOrNull {
                it.id in schedule.activeScheduleIds && it.homeMode != null
            }
        val scheduleWonHome = guardedHome != null &&
            guardedHome != ScheduledHomeMode.NORMAL &&
            scheduleHome == guardedHome &&
            !(priority == TimeLocationPriority.LOCATION_STRONGER && zoneHome != null)
        val scheduledLauncherApps = if (scheduleWonHome && homeRule != null) {
            val approved = preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty()
            val homeApps = resolveHomeMembership(
                initialized = preferences.getBoolean(MULTI_HOME_INITIALIZED, false),
                savedHomeApps = preferences.getStringSet(MULTI_HOME_APPS, emptySet()).orEmpty(),
                approvedApps = approved,
                drawerOnlyApps = preferences.getStringSet("stage9_multi_drawer_only", emptySet()).orEmpty(),
                folderMembers = loadKioskFolders(preferences).values.flatten().toSet(),
                dockApps = preferences.getStringSet("stage9_multi_dock_apps", emptySet()).orEmpty(),
            )
            // Launcher selection only, per mode: single takes its one
            // chosen app, console/multi take auto-Home or their list.
            // The restriction/open list adds and removes nothing here.
            if (guardedHome == ScheduledHomeMode.SINGLE_KIOSK) {
                resolveScheduledSingleKioskApp(
                    preferences.getStringSet(
                        scheduleLauncherAppsKey(homeRule.id), emptySet(),
                    ).orEmpty(),
                )?.let { setOf(it) } ?: emptySet()
            } else {
                resolveScheduledLauncherApps(
                    autoHomeApps = preferences.getBoolean(
                        scheduleLauncherAutoHomeKey(homeRule.id), true,
                    ),
                    homeApps = homeApps,
                    launcherApps = preferences.getStringSet(
                        scheduleLauncherAppsKey(homeRule.id), emptySet(),
                    ).orEmpty(),
                )
            }
        } else null
        synchronized(ManulHomeLauncher) {
            val overlayEditor = preferences.edit()
            if (scheduledLauncherApps != null) {
                overlayEditor
                    .putString(PREF_SCHEDULED_LAUNCHER_MODE, guardedHome?.name)
                    .putStringSet(PREF_SCHEDULED_LAUNCHER_APPS, scheduledLauncherApps)
            } else {
                overlayEditor
                    .remove(PREF_SCHEDULED_LAUNCHER_MODE)
                    .remove(PREF_SCHEDULED_LAUNCHER_APPS)
            }
            check(overlayEditor.commit()) { "Could not save scheduled launcher apps." }
            val oldHome = preferences.getString(ManulHomeLauncher.SCHEDULED_HOME_MODE, null)
            val exitingHome = preferences.getBoolean(ManulHomeLauncher.HOME_EXIT_OVERRIDE, false)
            val overrideMode = preferences.getString(ManulHomeLauncher.HOME_EXIT_OVERRIDE_MODE, null)
            val scheduledMode = guardedHome?.name
            val newHome = ManulHomeLauncher.scheduledHomeAfterExit(
                scheduledMode, exitingHome, overrideMode,
            )
            // The override ends with its own window: once that window is
            // gone, or a different scheduled mode takes over, clear it so
            // the next window applies normally.
            if (exitingHome && newHome == scheduledMode) {
                check(
                    preferences.edit()
                        .putBoolean(ManulHomeLauncher.HOME_EXIT_OVERRIDE, false)
                        .remove(ManulHomeLauncher.HOME_EXIT_OVERRIDE_MODE)
                        .commit(),
                ) { "Could not clear the Home exit override." }
            }
            if (oldHome != newHome) {
                check(preferences.edit().putString(ManulHomeLauncher.SCHEDULED_HOME_MODE, newHome).commit()) {
                    "Could not save scheduled Home mode."
                }
            }
            // Reconcile on every refresh, not only on a stored-mode change:
            // after boot the stored mode may already match while the Home
            // role itself was lost/never granted, and at window end the
            // normal Home must be restored even if a manual mode remains.
            val active = ManulHomeLauncher.reconcile(app, preferences)
            val homeValidUntil = when {
                // Geofence/preset home can change outside the weekly
                // boundary; do not claim the boot cache lasts until then.
                activeZones.isNotEmpty() || manualPresetHome != null -> 0L
                else -> schedule.nextBoundary?.toEpochMilli() ?: Long.MAX_VALUE
            }
            ManulHomeLauncher.cacheBootState(app, preferences, homeValidUntil)
            if (oldHome != newHome) {
                when {
                    active -> {
                        // Window start: owner was set silently in reconcile.
                        // Without ownership and Manul not default, open the
                        // launcher foreground so it issues the valid
                        // ROLE_HOME request / shows the refusal banner,
                        // even if Settings happened to be in front.
                        if (!ManulHomeLauncher.isDefaultHome(app) ||
                            !MainActivity.settingsVisible
                        ) {
                            app.startActivity(ManulHomeLauncher.launcherIntent(app))
                        }
                    }
                    ManulHomeLauncher.isDefaultHome(app) -> {
                        // Window end, no manual mode underneath: owner
                        // restore already ran; without ownership open the
                        // exact Home selection instead of leaving Manul
                        // default behind the stock launcher.
                        ManulHomeLauncher.goHomeAfterExit(app)
                    }
                    !MainActivity.settingsVisible -> {
                        app.startActivity(ManulHomeLauncher.stockHomeIntent(app))
                    }
                }
            }
        }
        val zoneBoundary = zones.mapNotNull { it.nextActiveHoursBoundary(now, timeZone) }.minOrNull()
        // Retry a failed registration in the background without requiring
        // the user to reopen the location screen.
        val geofenceRetry = if (geofenceFailed) now.plusSeconds(5 * 60) else null
        return listOfNotNull(
                schedule.nextBoundary, quotaDecision.nextDeadline, zoneBoundary, geofenceRetry,
                nextLocationBoundaryMs?.let { Instant.ofEpochMilli(it) },
            ).minOrNull()
    }

    /**
     * Immediately re-apply only the remaining schedules' restrictions.
     * Used after stopping/deleting a schedule so its apps are restored
     * even if the full refresh broadcast is delayed or another part of
     * automation fails; other active schedules keep holding their apps.
     */
    suspend fun reconcileScheduleRestrictions(app: ManulApplication) {
        val schedules = app.database.weeklyScheduleDao().getAll()
            .mapNotNull { runCatching { it.toWeeklyScheduleRule() }.getOrNull() }
            .filter { !it.enabled || (it.days.isNotEmpty() && it.ranges.isNotEmpty()) }
        val now = Instant.now()
        val decision = resolveWeeklySchedules(schedules, now, ZoneId.systemDefault())
        // Respect time-vs-location priority in the immediate reconcile
        // too: with location stronger, a schedule must not re-block a
        // package a speaking zone governs. The full refresh that
        // follows recomputes the zone side itself.
        val preferences = app.securePreferences
        val zoneGoverned = if (
            timeLocationPriority(preferences) == TimeLocationPriority.LOCATION_STRONGER
        ) {
            val geofenceFailed = preferences.contains(PREF_GEOFENCE_ERROR)
            val allZones = app.database.geofenceZoneDao().getAll().filter { it.enabled }
            val activeIds = preferences.getStringSet(
                GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet(),
            ).orEmpty()
            // Speaking zones only: inside verified + active hours.
            // A silent zone must not suppress a speaking schedule.
            allZones.groupBy { it.effectiveGroupId }.values.map { it.first() }
                .filter { zone ->
                    val placeKnown = !geofenceFailed ||
                        preferences.getBoolean(
                            GeofenceTransitionReceiver.provenInsideKey(zone.effectiveGroupId),
                            false,
                        )
                    placeKnown &&
                        preferences.getBoolean(
                            GeofenceTransitionReceiver.provenInsideKey(zone.effectiveGroupId),
                            false,
                        ) &&
                        !preferences.getBoolean(
                            GeofenceTransitionReceiver.exitProvenKey(zone.effectiveGroupId),
                            false,
                        ) &&
                        zone.effectiveGroupId in allZones.filter { it.id in activeIds }
                            .map { it.effectiveGroupId }.toSet() &&
                        zone.isActiveAt(now.atZone(ZoneId.systemDefault()))
                }
                .flatMapTo(mutableSetOf()) { it.packageNames.parsePackageList() }
        } else emptySet()
        val overlap = decision.governedPackages intersect zoneGoverned
        // Same priority for the immediate path: an open clock window
        // opens now, but never over a stronger speaking zone.
        val effectiveOpenPackages = effectiveOpenWindowPackages(
            priority = timeLocationPriority(preferences),
            openPackages = decision.openPackages,
            zoneGovernedPackages = zoneGoverned,
        )
        val previousOpen = preferences.getStringSet(
            "stage10_open_window_packages", emptySet(),
        ).orEmpty()
        preferences.edit()
            .putStringSet("stage10_open_window_packages", effectiveOpenPackages)
            .apply()
        (previousOpen - effectiveOpenPackages).forEach { packageName ->
            runCatching { setOpenWindowHiddenOverride(app, packageName, open = false) }
        }
        PolicyEnforcementManager.setSourcePackages(
            app, RestrictionSource.SCHEDULE, decision.suspendedPackages - overlap,
        )
        val safeHidden = (decision.hiddenPackages - overlap)
            .filterNot { isEssentialPackage(app, it) }.toSet()
        val hideFailures = mutableSetOf<String>()
        safeHidden.forEach { packageName ->
            runCatching {
                setManulApplicationHidden(app, packageName, hidden = true, source = HiddenAppSources.SCHEDULE)
            }.onFailure {
                hideFailures += packageName
                Log.e(TAG, "Could not hide scheduled app $packageName", it)
            }
        }
        if (hideFailures.isNotEmpty()) {
            hideFailures.forEach { packageName ->
                runCatching { removeHiddenAppSource(app, packageName, HiddenAppSources.SCHEDULE) }
            }
            runCatching {
                PolicyEnforcementManager.setSourcePackages(
                    app, RestrictionSource.SCHEDULE,
                    decision.suspendedPackages - overlap + hideFailures,
                )
            }
        }
        hiddenAppLedger(app).values
            .filter { HiddenAppSources.SCHEDULE in it.sources && it.packageName !in safeHidden }
            .forEach { record ->
                unhideManulApplicationForSource(app, record.packageName, HiddenAppSources.SCHEDULE)
            }
        effectiveOpenPackages.forEach { packageName ->
            runCatching { setOpenWindowHiddenOverride(app, packageName, open = true) }
        }
        // Re-apply suspensions now that the open set is published, so
        // turning a schedule on inside its window acts immediately.
        PolicyEnforcementManager.reconcile(app, preferences)
    }

    /** Immediately release one zone/quota source for its packages; refresh re-applies any other holder. */
    fun releaseSourcePackages(
        app: ManulApplication,
        source: RestrictionSource,
        hiddenSource: String?,
        packages: Set<String>,
    ) {
        val preferences = app.securePreferences
        val current = PolicyEnforcementManager.sourcePackages(preferences, source)
        PolicyEnforcementManager.setSourcePackages(app, source, current - packages)
        if (hiddenSource != null) {
            packages.forEach { packageName ->
                if (hiddenAppLedger(app)[packageName]?.sources?.contains(hiddenSource) == true) {
                    runCatching { unhideManulApplicationForSource(app, packageName, hiddenSource) }
                        .onFailure { Log.e(TAG, "Could not release $hiddenSource hide for $packageName", it) }
                }
            }
        }
    }

    private suspend fun evaluateQuotas(app: ManulApplication, now: Instant, zone: ZoneId): QuotaDecision {
        val enabledQuotas = app.database.dailyQuotaDao().getAll().filter { it.enabled }
        val windowBoundary: Instant? = null
        // Duration-only: legacy start/end windows are ignored.
        val quotas = enabledQuotas
            .map { DailyQuotaRule(it.id, true, it.packageNames.parsePackageList(), it.allowanceMinutes * 60_000L) }
        if (quotas.isEmpty()) return QuotaDecision(emptyMap(), emptySet(), windowBoundary)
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
        return result.copy(nextDeadline = listOfNotNull(result.nextDeadline, nextDayStart, windowBoundary).minOrNull())
    }

    private fun zoneLocalStart(now: Instant, zone: ZoneId): Instant =
        now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()

    private fun launchablePackages(context: Context): Set<String> =
        context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.MATCH_ALL,
        ).mapNotNullTo(mutableSetOf()) { it.activityInfo?.packageName }
            .apply { addAll(manulHiddenPackages(context)) }
            .filterNotTo(mutableSetOf()) { it == context.packageName || isEssentialPackage(context, it) }
}

internal fun String?.parsePackageList(): Set<String> =
    this.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).toSet()

internal fun Set<String>.encodePackageList(): String =
    onEach { require(it.matches(Regex("[A-Za-z0-9_.]+"))) }.sorted().joinToString(",")

