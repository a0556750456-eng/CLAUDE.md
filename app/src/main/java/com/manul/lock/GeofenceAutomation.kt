package com.manul.lock

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.Build
import android.os.Looper
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Serializes geofence replacement. The Play services API is asynchronous;
 * without this queue, a screen save and the automation refresh could both
 * remove/add the same PendingIntent concurrently and leave no active fences.
 */
internal object GeofenceAutomation {
    private const val TAG = "ManulGeofence"
    private const val REGISTERED_SIGNATURE = "stage10_registered_geofence_signature"
    private const val REGISTRATION_COUNT = "stage10_registered_geofence_count"
    private const val MAX_REGISTERED_GEOFENCES = 100
    private const val PREF_LOCATION_LOCK_OWNED = "location_zones_lock_owned"
    private const val PREF_LOCATION_WAS_ON = "location_zones_was_on_before_lock"

    private data class RegistrationRequest(
        val context: Context,
        val zones: List<GeofenceZoneEntity>,
        val force: Boolean,
    )

    private val registrationLock = Any()
    private var registrationInProgress = false
    private var queuedRequest: RegistrationRequest? = null

    fun replaceZones(context: Context, zones: List<GeofenceZoneEntity>, force: Boolean = false) {
        // Location lock follows the newest desired zone set immediately,
        // even if geofence registration itself is queued behind another.
        runCatching { syncLocationLock(context, zones.count { it.enabled }) }
            .onFailure { Log.e(TAG, "Could not sync location lock", it) }
        val request = RegistrationRequest(context.applicationContext, zones.toList(), force)
        val shouldStart = synchronized(registrationLock) {
            if (registrationInProgress) {
                // Keep only the newest desired configuration. It will be
                // applied after the current remove/add transaction completes.
                queuedRequest = request
                false
            } else {
                registrationInProgress = true
                true
            }
        }
        if (shouldStart) applyRequest(request)
    }


    /**
     * While any location zone is on, device Location stays on and cannot
     * be turned off: as Device Owner Manul turns it on with
     * setLocationEnabled and holds DISALLOW_CONFIG_LOCATION from its own
     * LOCATION_ZONES source, so a manual/preset/remote lock is a separate
     * holder and is never cleared here. Turning the last zone off releases
     * only this source and restores the exact prior state (off again only
     * if it was off before the lock and no other source holds the lock).
     *
     * Battery: Location services being on is not continuous GPS. Zones
     * use passive Play-services geofences; satellite GPS runs only for the
     * short verification fix on ENTER/DWELL. No polling is added here.
     *
     * Returns whether Location services are on afterwards. Without Device
     * Owner Android does not allow forcing it, so this only reports state.
     */
    fun syncLocationLock(context: Context, enabledZoneCount: Int): Boolean {
        val app = context.applicationContext as? ManulApplication ?: return isLocationOn(context)
        val preferences = app.securePreferences
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val isDeviceOwner = dpm?.isDeviceOwnerApp(context.packageName) == true
        if (LocationLockPolicy.shouldLock(enabledZoneCount)) {
            if (!preferences.getBoolean(PREF_LOCATION_LOCK_OWNED, false)) {
                check(
                    preferences.edit()
                        .putBoolean(PREF_LOCATION_WAS_ON, isLocationOn(context))
                        .putBoolean(PREF_LOCATION_LOCK_OWNED, true)
                        .commit(),
                ) { "Could not record location lock ownership." }
            }
            // Lock first, then turn on: the owner may still call
            // setLocationEnabled while DISALLOW_CONFIG_LOCATION is held,
            // and there is no window to switch it back off in between.
            SettingPolicyEnforcementManager.setSourceRestrictions(
                context,
                SettingRestrictionSource.LOCATION_ZONES,
                setOf(UserManager.DISALLOW_CONFIG_LOCATION),
            )
            if (isDeviceOwner && dpm != null && !isLocationOn(context)) {
                dpm.setLocationEnabled(manulAdminComponent(context), true)
            }
            return isLocationOn(context)
        }
        // No enabled zones: release only the location-zones source.
        SettingPolicyEnforcementManager.setSourceRestrictions(
            context,
            SettingRestrictionSource.LOCATION_ZONES,
            emptySet(),
        )
        if (preferences.getBoolean(PREF_LOCATION_LOCK_OWNED, false)) {
            val wasOn = preferences.getBoolean(PREF_LOCATION_WAS_ON, true)
            val heldElsewhere = SettingPolicyEnforcementManager.isRestrictionRequested(
                context, UserManager.DISALLOW_CONFIG_LOCATION,
            )
            if (LocationLockPolicy.shouldRestoreOff(wasOn, heldElsewhere) &&
                isDeviceOwner && dpm != null && isLocationOn(context)
            ) {
                dpm.setLocationEnabled(manulAdminComponent(context), false)
            }
            preferences.edit()
                .remove(PREF_LOCATION_LOCK_OWNED)
                .remove(PREF_LOCATION_WAS_ON)
                .apply()
        }
        return isLocationOn(context)
    }

    private fun isLocationOn(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
        } else {
            Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.LOCATION_MODE,
                Settings.Secure.LOCATION_MODE_OFF,
            ) != Settings.Secure.LOCATION_MODE_OFF
        }

    private fun applyRequest(request: RegistrationRequest) {
        val context = request.context
        val app = context as? ManulApplication
        val preferences = app?.securePreferences
        try {
            check(app != null && preferences != null) { "Manul application context is unavailable." }
            val zones = request.zones.filter { it.enabled }
            syncLocationLock(context, zones.size)
            require(zones.size <= MAX_REGISTERED_GEOFENCES) {
                "Android supports at most $MAX_REGISTERED_GEOFENCES registered location places."
            }
            val signature = zones.sortedBy { it.id }.joinToString("|") {
                "${it.id}:${it.latitude}:${it.longitude}:${it.effectiveRadiusMeters}"
            }
            val client = LocationServices.getGeofencingClient(context)
            val pendingIntent = pendingIntent(context)

            if (zones.isEmpty()) {
                if (!request.force &&
                    preferences.getString(REGISTERED_SIGNATURE, null) == "" &&
                    !preferences.contains(StageTenAutomation.PREF_GEOFENCE_ERROR)
                ) {
                    preferences.edit()
                        .putInt(REGISTRATION_COUNT, 0)
                        .putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet())
                        .apply()
                    finishRequest()
                    return
                }
                preferences.edit()
                    .remove(REGISTERED_SIGNATURE)
                    .putInt(REGISTRATION_COUNT, 0)
                    .putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet())
                    .apply()
                client.removeGeofences(pendingIntent).addOnCompleteListener { task ->
                    try {
                        if (task.isSuccessful) {
                            preferences.edit()
                                .putString(REGISTERED_SIGNATURE, "")
                                .putInt(REGISTRATION_COUNT, 0)
                                .putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet())
                                .remove(StageTenAutomation.PREF_GEOFENCE_ERROR)
                                .apply()
                            Log.i(TAG, "All geofences removed")
                        } else {
                            reportFailure(context, preferences, "Could not remove old geofences.", task.exception)
                        }
                    } catch (error: Exception) {
                        reportFailure(context, preferences, "Could not complete geofence removal.", error)
                    } finally {
                        finishRequest()
                    }
                }
                return
            }

            val locationEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                context.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
            } else {
                Settings.Secure.getInt(
                    context.contentResolver,
                    Settings.Secure.LOCATION_MODE,
                    Settings.Secure.LOCATION_MODE_OFF,
                ) != Settings.Secure.LOCATION_MODE_OFF
            }
            check(locationEnabled) {
                "Device location services are turned off. Turn on Location to use location zones."
            }
            check(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                "Precise location permission is required for geofencing."
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                check(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    "Background location permission is required for geofence automation. Set Location to Allow all the time."
                }
            }
            if (!request.force &&
                preferences.getString(REGISTERED_SIGNATURE, null) == signature &&
                !preferences.contains(StageTenAutomation.PREF_GEOFENCE_ERROR)
            ) {
                preferences.edit()
                    .putInt(REGISTRATION_COUNT, zones.size)
                    .remove(StageTenAutomation.PREF_GEOFENCE_ERROR)
                    .apply()
                finishRequest()
                return
            }

            val geofences = zones.map { zone ->
                require(zone.latitude.isFinite() && zone.latitude in -90.0..90.0)
                require(zone.longitude.isFinite() && zone.longitude in -180.0..180.0)
                // Radius floor 500 m, only enlarged above it: a legacy
                // smaller radius is raised, never honoured.
                Geofence.Builder()
                    .setRequestId(zone.id)
                    .setCircularRegion(zone.latitude, zone.longitude, zone.effectiveRadiusMeters)
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(
                        Geofence.GEOFENCE_TRANSITION_ENTER or
                            Geofence.GEOFENCE_TRANSITION_EXIT or
                            Geofence.GEOFENCE_TRANSITION_DWELL,
                    )
                    // Second chance to verify with a real GPS fix if the
                    // first ENTER arrived indoors with no satellite fix.
                    .setLoiteringDelay(2 * 60 * 1000)
                    // One minute: five minutes made zones feel stuck on
                    // the wrong state long after arriving or leaving.
                    .setNotificationResponsiveness(60 * 1000)
                    .build()
            }
            val geofencingRequest = GeofencingRequest.Builder()
                // EXIT too, so a device that moved while off (or while
                // registration was down) is re-checked at registration;
                // the receiver still demands GPS/cellular proof before
                // actually leaving, and UNKNOWN keeps the old state.
                .setInitialTrigger(
                    GeofencingRequest.INITIAL_TRIGGER_ENTER or
                        GeofencingRequest.INITIAL_TRIGGER_EXIT,
                )
                .addGeofences(geofences)
                .build()

            // Invalidate the cache before removing the old fences. If the
            // process dies between remove and add, the next refresh must
            // register again instead of trusting a stale signature.
            // Proven inside-state is never erased by re-registration
            // (boot, location-mode change): it is UNKNOWN until a
            // verified ENTER/EXIT or a drastic cellular exit decides.
            preferences.edit()
                .remove(REGISTERED_SIGNATURE)
                .putInt(REGISTRATION_COUNT, 0)
                .apply()
            client.removeGeofences(pendingIntent).addOnCompleteListener { removed ->
                if (!removed.isSuccessful) {
                    try {
                        reportFailure(context, preferences, "Could not replace prior geofences.", removed.exception)
                    } finally {
                        finishRequest()
                    }
                    return@addOnCompleteListener
                }
                try {
                    client.addGeofences(geofencingRequest, pendingIntent)
                        .addOnCompleteListener { added ->
                            try {
                                if (added.isSuccessful) {
                                    preferences.edit()
                                        .putString(REGISTERED_SIGNATURE, signature)
                                        .putInt(REGISTRATION_COUNT, zones.size)
                                        .remove(StageTenAutomation.PREF_GEOFENCE_ERROR)
                                        .apply()
                                    Log.i(TAG, "Registered ${zones.size} geofences")
                                    app.recordLog("INFO", "אזורי מיקום נרשמו בהצלחה: ${zones.size}")
                                } else {
                                    reportFailure(context, preferences, "Could not register geofences.", added.exception)
                                }
                            } catch (error: Exception) {
                                reportFailure(context, preferences, "Could not finalize geofence registration.", error)
                            } finally {
                                finishRequest()
                            }
                        }
                } catch (error: Exception) {
                    try {
                        reportFailure(context, preferences, "Could not start geofence registration.", error)
                    } finally {
                        finishRequest()
                    }
                }
            }
        } catch (error: Exception) {
            if (preferences != null) {
                reportFailure(context, preferences, error.localizedMessage ?: "Geofence registration failed.", error)
            } else {
                Log.e(TAG, "Geofence registration failed before preferences were available", error)
            }
            // Synchronous validation/permission failures have no Task callback
            // to release the serialized registration queue.
            finishRequest()
        }
    }

    private fun reportFailure(
        context: Context,
        preferences: android.content.SharedPreferences,
        message: String,
        error: Exception?,
    ) {
        val detail = error?.localizedMessage?.takeIf(String::isNotBlank)
        val fullMessage = if (detail == null) message else "$message $detail"
        Log.e(TAG, fullMessage, error)
        // A registration failure is UNKNOWN, not proof of exit: the
        // proven inside-state stays exactly as it was. The error is
        // visible and retried; only verified evidence changes state.
        preferences.edit()
            .remove(REGISTERED_SIGNATURE)
            .putInt(REGISTRATION_COUNT, 0)
            .putString(StageTenAutomation.PREF_GEOFENCE_ERROR, fullMessage)
            .apply()
        (context.applicationContext as? ManulApplication)?.recordLog("ERROR", "אזורי מיקום: $fullMessage")
        runCatching { ScheduleBoundaryReceiver.requestGeofenceFailureRefresh(context) }
            .onFailure { Log.e(TAG, "Could not schedule geofence failure reconciliation", it) }
    }

    private fun finishRequest() {
        val next = synchronized(registrationLock) {
            val queued = queuedRequest
            queuedRequest = null
            if (queued == null) registrationInProgress = false
            queued
        }
        if (next != null) applyRequest(next)
    }

    /**
     * Google Play services must be able to add geofence transition data to
     * this PendingIntent. Android 12 (API 31)+ requires it to be mutable;
     * before Android 12, FLAG_UPDATE_CURRENT alone is the compatible form.
     * Keep the Intent explicit so the mutable token can only target our
     * non-exported GeofenceTransitionReceiver.
     */
    internal fun pendingIntentFlagsForSdk(sdkInt: Int): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or
            if (sdkInt >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            41,
            Intent(context, GeofenceTransitionReceiver::class.java).setAction(ACTION_GEOFENCE),
            pendingIntentFlagsForSdk(Build.VERSION.SDK_INT),
        )

    const val ACTION_GEOFENCE = "com.manul.lock.GEOFENCE_TRANSITION"
}

/** Pure decision for the always-on location lock. */
internal object LocationLockPolicy {
    fun shouldLock(enabledZoneCount: Int): Boolean = enabledZoneCount > 0

    /** Restore off only if it was off before and nobody else holds the lock. */
    fun shouldRestoreOff(wasOnBeforeLock: Boolean, heldByOtherSource: Boolean): Boolean =
        !wasOnBeforeLock && !heldByOtherSource
}

/**
 * Pure decision for "real location only": entry and exit alike need a
 * fresh satellite (GPS) fix. Network/Wi-Fi locations are never proof
 * of presence or of leaving -- a club or mall access point can be
 * registered in Google's database at a completely different place,
 * which made zones show "active now" in the wrong location, and a
 * shelter with no fix must not disconnect a zone without proof of
 * exit. Entry is hard (confidently inside, error included); the
 * uncertain band at the edge is UNKNOWN and keeps the previous
 * proven state instead of flapping or erasing it.
 */
internal object RealLocationGate {
    enum class Verdict { INSIDE, OUTSIDE, UNKNOWN }

    const val MAX_ACCURACY_METERS = 75f
    const val MAX_FIX_AGE_MS = 2 * 60 * 1000L

    fun decide(
        provider: String?,
        isMock: Boolean,
        fixAgeMs: Long,
        accuracyMeters: Float,
        distanceMeters: Float,
        radiusMeters: Float,
    ): Verdict {
        if (provider != LocationManager.GPS_PROVIDER || isMock) return Verdict.UNKNOWN
        if (fixAgeMs !in 0..MAX_FIX_AGE_MS) return Verdict.UNKNOWN
        if (!accuracyMeters.isFinite() || accuracyMeters <= 0f ||
            accuracyMeters > MAX_ACCURACY_METERS
        ) return Verdict.UNKNOWN
        if (!distanceMeters.isFinite() || !radiusMeters.isFinite()) return Verdict.UNKNOWN
        val radius = ZoneRadiusPolicy.normalize(radiusMeters)
        // Proven exit: clearly outside even after allowing for the
        // fix error. Anything less is not proof of leaving.
        if (distanceMeters - accuracyMeters > radius) return Verdict.OUTSIDE
        // Hard entry: confidently inside even after allowing for the
        // fix error. With the 500 m floor a real arrival at the place
        // passes easily; merely touching the edge does not enter.
        if (distanceMeters + accuracyMeters <= radius) return Verdict.INSIDE
        // Edge band: neither proven in nor proven out.
        return Verdict.UNKNOWN
    }
}

/**
 * Proven inside-state transitions. INSIDE enters, OUTSIDE leaves,
 * and UNKNOWN -- no GPS fix, stale/mock/inaccurate fix, edge band,
 * registration or Play-services error -- never erases or invents a
 * state: whatever was proven before stays until real proof changes
 * it (verified GPS, or a drastic cellular exit).
 */
internal object ZonePresenceState {
    fun apply(
        activeZoneIds: Set<String>,
        zoneId: String,
        verdict: RealLocationGate.Verdict,
    ): Set<String> = when (verdict) {
        RealLocationGate.Verdict.INSIDE -> activeZoneIds + zoneId
        RealLocationGate.Verdict.OUTSIDE -> activeZoneIds - zoneId
        RealLocationGate.Verdict.UNKNOWN -> activeZoneIds
    }
}

/**
 * Bounded re-verification when a geofence hint cannot be proven with
 * GPS (arrival home indoors: ENTER hint, no satellite fix, DWELL
 * two minutes later still none). Without this, nothing ever retried
 * and the zone stayed inactive until the next leave/return cycle.
 * Attempts are sparse and finite (battery: one short GPS fix each);
 * UNKNOWN still never changes the proven state.
 */
internal object ZoneReverifyPolicy {
    const val MAX_ATTEMPTS = 4
    private val DELAYS_MILLIS = longArrayOf(
        3 * 60_000L, 8 * 60_000L, 20 * 60_000L, 45 * 60_000L,
    )

    fun delayMillis(attempt: Int): Long =
        DELAYS_MILLIS[attempt.coerceIn(0, DELAYS_MILLIS.lastIndex)]

    fun shouldRetry(attempt: Int): Boolean = attempt in 0 until MAX_ATTEMPTS
}

class GeofenceTransitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // A malformed intent / unexpected Application must never
        // crash the process from a location broadcast (#168):
        // UNKNOWN keeps the proven zone state, exactly like a
        // Play-services error.
        runCatching { handleReceive(context, intent) }
            .onFailure { Log.e(TAG, "Geofence broadcast ignored", it) }
    }

    private fun handleReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REVERIFY) {
            val app = context.applicationContext as? ManulApplication ?: return
            val zoneId = intent.getStringExtra(EXTRA_ZONE_ID) ?: return
            val attempt = intent.getIntExtra(EXTRA_ATTEMPT, 0)
            val pending = goAsync()
            scope.launch {
                try {
                    reverifyZone(app, zoneId, attempt)
                } catch (error: Exception) {
                    Log.e(TAG, "Could not re-verify geofence zone", error)
                } finally {
                    pending.finish()
                }
            }
            return
        }
        if (intent.action != GeofenceAutomation.ACTION_GEOFENCE) return
        val event = GeofencingEvent.fromIntent(intent) ?: return
        val app = context.applicationContext as? ManulApplication ?: return
        if (event.hasError()) {
            Log.e(TAG, "Geofence transition error ${event.errorCode}")
            app.recordLog("ERROR", "שגיאת אזור מיקום: ${event.errorCode}")
            // Play-services error is UNKNOWN: keep the proven state.
            app.securePreferences.edit()
                .putString(StageTenAutomation.PREF_GEOFENCE_ERROR, "שגיאת שירותי מיקום: ${event.errorCode}")
                .apply()
            ScheduleBoundaryReceiver.requestGeofenceFailureRefresh(app)
            return
        }
        val ids = event.triggeringGeofences.orEmpty().mapTo(mutableSetOf()) { it.requestId }
        if (ids.isEmpty()) return
        val transition = event.geofenceTransition
        if (transition != Geofence.GEOFENCE_TRANSITION_ENTER &&
            transition != Geofence.GEOFENCE_TRANSITION_EXIT &&
            transition != Geofence.GEOFENCE_TRANSITION_DWELL
        ) return
        val pending = goAsync()
        scope.launch {
            try {
                applyTransition(app, transition, ids, event.triggeringLocation)
            } catch (error: Exception) {
                Log.e(TAG, "Could not apply geofence transition", error)
                app.recordLog("ERROR", "הפעלת אוטומציית מיקום נכשלה: ${error.message}")
                app.securePreferences.edit()
                    .putString(StageTenAutomation.PREF_GEOFENCE_ERROR, "הפעלת פעולות אזור המיקום נכשלה: ${error.message}")
                    .apply()
            } finally {
                pending.finish()
            }
        }
    }

    /**
     * Applies an entered/exited delta to the freshest proven set
     * under [activeZonesLock]. Transitions await a GPS fix for up to
     * 20 s; writing back the whole set read before that wait lost
     * concurrent transitions of other zones (last writer won).
     * Returns false when the write failed (UNKNOWN: state kept).
     */
    private fun commitZoneDelta(
        app: ManulApplication,
        entered: Set<String>,
        exited: Set<String>,
        removed: Set<String>,
        cellCaptures: Map<String, Set<String>> = emptyMap(),
    ): Boolean {
        val prefs = app.securePreferences
        synchronized(activeZonesLock) {
            val fresh = prefs.getStringSet(ACTIVE_ZONES, emptySet()).orEmpty()
            val updated = (fresh - removed - exited) + entered
            val editor = prefs.edit().putStringSet(ACTIVE_ZONES, updated)
            // Cellular capture only ever happens here, on GPS-proven
            // presence (see applyTransition): cells captured while
            // editing a zone from somewhere else caused false
            // drastic exits at the real place.
            for ((groupId, cells) in cellCaptures) {
                if (cells.isEmpty()) continue
                val existing = prefs.getStringSet(
                    CellZoneManager.prefKey(groupId), emptySet(),
                ).orEmpty()
                val union = existing + cells
                // Bounded: a huge union would make drastic exit
                // unreachable; keep the proven set once it is large.
                if (union.size <= MAX_CAPTURED_CELLS) {
                    editor.putStringSet(CellZoneManager.prefKey(groupId), union)
                }
            }
            return editor.commit()
        }
    }

    private fun scheduleReverify(app: ManulApplication, zoneId: String, attempt: Int) {
        if (!ZoneReverifyPolicy.shouldRetry(attempt)) return
        val alarms = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return
        val intent = Intent(app, GeofenceTransitionReceiver::class.java)
            .setAction(ACTION_REVERIFY)
            .putExtra(EXTRA_ZONE_ID, zoneId)
            .putExtra(EXTRA_ATTEMPT, attempt)
        val pending = PendingIntent.getBroadcast(
            app,
            zoneId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching {
            alarms.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + ZoneReverifyPolicy.delayMillis(attempt),
                pending,
            )
        }.onFailure { Log.e(TAG, "Could not schedule zone re-verification", it) }
    }

    private fun verdictFor(
        fix: Location?,
        zone: GeofenceZoneEntity,
    ): RealLocationGate.Verdict {
        if (fix == null) return RealLocationGate.Verdict.UNKNOWN
        val distance = FloatArray(1)
        Location.distanceBetween(
            fix.latitude, fix.longitude, zone.latitude, zone.longitude, distance,
        )
        return RealLocationGate.decide(
            provider = fix.provider,
            isMock = isMock(fix),
            fixAgeMs = System.currentTimeMillis() - fix.time,
            accuracyMeters = if (fix.hasAccuracy()) fix.accuracy else Float.NaN,
            distanceMeters = distance[0],
            radiusMeters = zone.effectiveRadiusMeters,
        )
    }

    /** One bounded retry of an unproven ENTER/EXIT hint. */
    private suspend fun reverifyZone(app: ManulApplication, zoneId: String, attempt: Int) {
        val prefs = app.securePreferences
        val zone = app.database.geofenceZoneDao().getAll()
            .firstOrNull { it.enabled && it.id == zoneId }
        if (zone == null) {
            commitZoneDelta(app, emptySet(), emptySet(), setOf(zoneId))
            return
        }
        val wasActive = zoneId in prefs.getStringSet(ACTIVE_ZONES, emptySet()).orEmpty()
        val verdict = verdictFor(realGpsFix(app, null), zone)
        val drasticCellExit = verdict == RealLocationGate.Verdict.UNKNOWN &&
            wasActive &&
            prefs.getBoolean(CellZoneManager.enabledKey(zone.effectiveGroupId), false) &&
            CellZoneManager.isDrasticExit(
                prefs.getStringSet(CellZoneManager.prefKey(zone.effectiveGroupId), emptySet())
                    .orEmpty(),
                CellZoneManager.currentCells(app),
            )
        when {
            verdict == RealLocationGate.Verdict.INSIDE -> {
                val captures = if (
                    prefs.getBoolean(CellZoneManager.enabledKey(zone.effectiveGroupId), false)
                ) {
                    mapOf(zone.effectiveGroupId to CellZoneManager.currentCells(app))
                } else {
                    emptyMap()
                }
                if (commitZoneDelta(app, setOf(zoneId), emptySet(), emptySet(), captures)) {
                    ScheduleBoundaryReceiver.requestRefresh(app)
                }
            }
            verdict == RealLocationGate.Verdict.OUTSIDE || drasticCellExit -> {
                if (commitZoneDelta(app, emptySet(), setOf(zoneId), emptySet())) {
                    ScheduleBoundaryReceiver.requestRefresh(app)
                }
            }
            ZoneReverifyPolicy.shouldRetry(attempt + 1) -> {
                // Still no proof (indoors/shelter): keep the proven
                // state and try again later, bounded.
                scheduleReverify(app, zoneId, attempt + 1)
            }
            else -> app.recordLog(
                "INFO",
                "אימות אזור מיקום הסתיים בלי מיקום GPS אמיתי; המצב המוכח נשמר: ${zone.name}",
            )
        }
    }

    private suspend fun applyTransition(
        app: ManulApplication,
        transition: Int,
        ids: Set<String>,
        triggeringLocation: Location?,
    ) {
        val prefs = app.securePreferences
        val activeSnapshot = prefs.getStringSet(ACTIVE_ZONES, emptySet()).orEmpty().toSet()
        // ENTER, DWELL and EXIT from Play services are all only hints:
        // they are driven by network/Wi-Fi location. Verify with a
        // real GPS fix before changing the proven state in either
        // direction, so a mis-registered access point cannot activate
        // a zone in the wrong place and a shelter with no fix cannot
        // disconnect one without proof of exit. UNKNOWN keeps the
        // previous state exactly as it was.
        val zones = app.database.geofenceZoneDao().getAll()
            .filter { it.enabled && it.id in ids }
        // Places that no longer exist (deleted/disabled) hold no state;
        // that is an explicit configuration change, not UNKNOWN.
        val removed = ids - zones.mapTo(mutableSetOf()) { it.id }
        val fix = realGpsFix(app, triggeringLocation)
        // Cellular evidence is consulted only to prove a drastic exit
        // when GPS cannot decide; it never proves entry.
        val currentCells by lazy {
            if (transition == Geofence.GEOFENCE_TRANSITION_EXIT) {
                CellZoneManager.currentCells(app)
            } else {
                emptySet()
            }
        }
        val entered = mutableSetOf<String>()
        val exited = mutableSetOf<String>()
        val unproven = mutableListOf<String>()
        val cellCaptures = mutableMapOf<String, Set<String>>()
        for (zone in zones) {
            val verdict = verdictFor(fix, zone)
            val drasticCellExit = verdict == RealLocationGate.Verdict.UNKNOWN &&
                transition == Geofence.GEOFENCE_TRANSITION_EXIT &&
                zone.id in activeSnapshot &&
                prefs.getBoolean(CellZoneManager.enabledKey(zone.effectiveGroupId), false) &&
                CellZoneManager.isDrasticExit(
                    prefs.getStringSet(CellZoneManager.prefKey(zone.effectiveGroupId), emptySet())
                        .orEmpty(),
                    currentCells,
                )
            when {
                drasticCellExit -> {
                    app.recordLog(
                        "INFO",
                        "יציאה מאזור מיקום לפי סלולר: כל התאים שנשמרו נעלמו: ${zone.name}",
                    )
                    exited += zone.id
                }
                verdict == RealLocationGate.Verdict.INSIDE -> {
                    entered += zone.id
                    if (prefs.getBoolean(
                            CellZoneManager.enabledKey(zone.effectiveGroupId), false,
                        )
                    ) {
                        // Proven presence: this is the only moment
                        // cells may be captured for this place.
                        cellCaptures[zone.effectiveGroupId] =
                            CellZoneManager.currentCells(app)
                    }
                }
                verdict == RealLocationGate.Verdict.OUTSIDE -> exited += zone.id
                else -> {
                    // No real fix (indoors / shelter / GPS off) or the
                    // uncertain edge band: do not enter from Wi-Fi and
                    // do not leave without proof. DWELL gives a second
                    // chance after two minutes, and bounded
                    // re-verification retries after that, so arriving
                    // home without GPS is not stuck forever.
                    app.recordLog(
                        "INFO",
                        "מצב אזור מיקום לא שונה בלי מיקום GPS אמיתי: ${zone.name}",
                    )
                    val needsProof =
                        (transition != Geofence.GEOFENCE_TRANSITION_EXIT &&
                            zone.id !in activeSnapshot) ||
                            (transition == Geofence.GEOFENCE_TRANSITION_EXIT &&
                                zone.id in activeSnapshot)
                    if (needsProof) unproven += zone.id
                }
            }
        }
        if (!commitZoneDelta(app, entered, exited, removed, cellCaptures)) {
            val message = "לא ניתן לשמור את מצב אזור המיקום; המצב הקודם נשמר עד לרענון."
            Log.e(TAG, message)
            app.recordLog("ERROR", message)
            // A failed write is UNKNOWN too: never erase the state.
            prefs.edit()
                .putString(StageTenAutomation.PREF_GEOFENCE_ERROR, message)
                .apply()
            runCatching { ScheduleBoundaryReceiver.requestGeofenceFailureRefresh(app) }
                .onFailure { Log.e(TAG, "Could not reconcile failed geofence state write", it) }
            return
        }
        unproven.forEach { scheduleReverify(app, it, attempt = 0) }
        val transitionName = when (transition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> "כניסה"
            Geofence.GEOFENCE_TRANSITION_DWELL -> "שהייה"
            else -> "יציאה"
        }
        Log.i(TAG, "Geofence $transitionName: ${ids.joinToString()}")
        app.recordLog("INFO", "זוהתה $transitionName לאזור מיקום: ${ids.joinToString()}")
        ScheduleBoundaryReceiver.requestRefresh(app)
    }

    private fun isMock(location: Location): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) location.isMock
        else @Suppress("DEPRECATION") location.isFromMockProvider

    /**
     * A fresh satellite fix only. The triggering location is used solely
     * when it already is such a fix; otherwise one GPS fix is requested
     * with a short timeout. Network/Wi-Fi providers are never queried.
     */
    private suspend fun realGpsFix(app: ManulApplication, triggering: Location?): Location? {
        if (triggering != null &&
            triggering.provider == LocationManager.GPS_PROVIDER &&
            !isMock(triggering) &&
            System.currentTimeMillis() - triggering.time in 0..RealLocationGate.MAX_FIX_AGE_MS
        ) return triggering
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) return null
        val manager = app.getSystemService(LocationManager::class.java) ?: return null
        if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) return null
        val last = runCatching {
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        }.getOrNull()
        if (last != null && !isMock(last) &&
            System.currentTimeMillis() - last.time in 0..RealLocationGate.MAX_FIX_AGE_MS &&
            last.hasAccuracy() && last.accuracy <= RealLocationGate.MAX_ACCURACY_METERS
        ) return last
        return withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine { continuation ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val signal = CancellationSignal()
                    // Owned here and always shut down: a fresh
                    // executor per fix leaked a thread every time.
                    val executor = Executors.newSingleThreadExecutor()
                    continuation.invokeOnCancellation {
                        signal.cancel()
                        executor.shutdownNow()
                    }
                    runCatching {
                        manager.getCurrentLocation(
                            LocationManager.GPS_PROVIDER,
                            signal,
                            executor,
                        ) { location ->
                            executor.shutdown()
                            if (continuation.isActive) continuation.resume(location)
                        }
                    }.onFailure {
                        executor.shutdownNow()
                        if (continuation.isActive) continuation.resume(null)
                    }
                } else {
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            manager.removeUpdates(this)
                            if (continuation.isActive) continuation.resume(location)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
                        override fun onProviderEnabled(provider: String) = Unit
                        override fun onProviderDisabled(provider: String) {
                            manager.removeUpdates(this)
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }
                    continuation.invokeOnCancellation { manager.removeUpdates(listener) }
                    runCatching {
                        // Explicit main Looper: this runs on an IO
                        // coroutine thread with no Looper of its own, so
                        // a null Looper threw on the pre-API-30 path
                        // (the SDK 29 location crash) and no GPS fix
                        // was ever delivered there.
                        @Suppress("DEPRECATION")
                        manager.requestSingleUpdate(
                            LocationManager.GPS_PROVIDER,
                            listener,
                            Looper.getMainLooper(),
                        )
                    }.onFailure {
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            }
        }
    }

    companion object {
        const val ACTIVE_ZONES = "stage10_active_zones"
        const val ACTION_REVERIFY = "com.manul.lock.GEOFENCE_REVERIFY"
        private const val EXTRA_ZONE_ID = "zone_id"
        private const val EXTRA_ATTEMPT = "attempt"
        private const val MAX_CAPTURED_CELLS = 128
        private const val TAG = "ManulGeofence"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Guards every read-modify-write of [ACTIVE_ZONES]. */
        internal val activeZonesLock = Any()
    }
}
