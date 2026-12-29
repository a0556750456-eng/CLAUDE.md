package com.manul.lock

import android.Manifest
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
import android.os.UserManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.Looper
import android.provider.Settings
import android.telephony.CellInfo
import android.telephony.PhoneStateListener
import android.telephony.ServiceState
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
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
        // Battery: event listeners exist only while a zone is on.
        runCatching { syncEventListeners(context, zones.count { it.enabled }) }
            .onFailure { Log.e(TAG, "Could not sync location event listeners", it) }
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


    // --- Battery-cheap wake events: cell change + significant motion.
    // No continuous GPS, no polling, no Wi-Fi/Bluetooth scans, no
    // wakelock. A decisive event re-evaluates immediately; a GPS
    // burst is one short fix with a cooldown between bursts.
    private var cellCallback: TelephonyCallback? = null
    @Suppress("DEPRECATION")
    private var phoneListener: PhoneStateListener? = null
    private var motionListener: TriggerEventListener? = null
    @Volatile private var lastGpsBurstMs = 0L
    private val eventScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val GPS_BURST_COOLDOWN_MS = 5 * 60 * 1000L

    @Synchronized
    private fun syncEventListeners(context: Context, enabledZoneCount: Int) {
        val app = context.applicationContext as? ManulApplication ?: return
        if (enabledZoneCount == 0) {
            unregisterEventListeners(context)
            return
        }
        if (cellCallback == null && phoneListener == null) {
            val tm = context.getSystemService(TelephonyManager::class.java)
            if (tm != null && ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACCESS_FINE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val callback = object : TelephonyCallback(), TelephonyCallback.CellInfoListener,
                        TelephonyCallback.ServiceStateListener {
                        override fun onCellInfoChanged(cellInfo: MutableList<CellInfo>) =
                            onCellEvent(app)
                        override fun onServiceStateChanged(serviceState: ServiceState) =
                            onCellEvent(app)
                    }
                    runCatching {
                        tm.registerTelephonyCallback(Executors.newSingleThreadExecutor(), callback)
                        cellCallback = callback
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val listener = object : PhoneStateListener(Looper.getMainLooper()) {
                        override fun onCellInfoChanged(cellInfo: MutableList<CellInfo>?) =
                            onCellEvent(app)
                        override fun onServiceStateChanged(serviceState: ServiceState?) =
                            onCellEvent(app)
                    }
                    runCatching {
                        @Suppress("DEPRECATION")
                        tm.listen(
                            listener,
                            PhoneStateListener.LISTEN_CELL_INFO or
                                PhoneStateListener.LISTEN_SERVICE_STATE,
                        )
                        phoneListener = listener
                    }
                }
            }
        }
        if (motionListener == null) {
            val sensors = context.getSystemService(SensorManager::class.java)
            val sensor = sensors?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
            if (sensors != null && sensor != null) {
                val listener = object : TriggerEventListener() {
                    override fun onTrigger(event: TriggerEvent?) {
                        motionListener = null
                        // Re-arm for the next significant motion, then
                        // one short GPS burst to catch an exit outdoors.
                        runCatching { syncEventListeners(app, 1) }
                        gpsBurst(app)
                    }
                }
                if (runCatching { sensors.requestTriggerSensor(listener, sensor) }.getOrDefault(false)) {
                    motionListener = listener
                }
            }
        }
    }

    @Synchronized
    private fun unregisterEventListeners(context: Context) {
        val tm = context.getSystemService(TelephonyManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            cellCallback?.let { cb -> runCatching { tm?.unregisterTelephonyCallback(cb) } }
        }
        @Suppress("DEPRECATION")
        phoneListener?.let { listener ->
            runCatching { tm?.listen(listener, PhoneStateListener.LISTEN_NONE) }
        }
        cellCallback = null
        phoneListener = null
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
        if (sensors != null && sensor != null) {
            motionListener?.let { runCatching { sensors.cancelTriggerSensor(it, sensor) } }
        }
        motionListener = null
    }

    private fun onCellEvent(app: ManulApplication) {
        // City may have changed: re-evaluate now (release is immediate
        // in that same refresh), and if a zone is speaking by city,
        // one short GPS burst can prove an exit outdoors.
        ScheduleBoundaryReceiver.requestRefresh(app)
        val prefs = app.securePreferences
        val cityActive = prefs.all.keys.any {
            it.startsWith("city_zone_active_") && prefs.getBoolean(it, false)
        }
        if (cityActive) gpsBurst(app)
    }

    /** One short satellite burst; stops on a decisive fix, cooldown after. */
    internal fun gpsBurst(app: ManulApplication) {
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastGpsBurstMs < GPS_BURST_COOLDOWN_MS) return
        lastGpsBurstMs = nowMs
        eventScope.launch {
            val fix = GeofenceTransitionReceiver.realGpsFix(app, null) ?: return@launch
            GeofenceTransitionReceiver.applyGpsFix(app, fix)
        }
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
                "${it.id}:${it.latitude}:${it.longitude}:${it.radiusMeters}"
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
                require(zone.radiusMeters.isFinite() && zone.radiusMeters in 100f..100_000f)
                Geofence.Builder()
                    .setRequestId(zone.id)
                    .setCircularRegion(zone.latitude, zone.longitude, zone.radiusMeters)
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
                .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
                .addGeofences(geofences)
                .build()

            // Invalidate the cache before removing the old fences. If the
            // process dies between remove and add, the next refresh must
            // register again instead of trusting a stale signature.
            val registrationStart = preferences.edit()
                .remove(REGISTERED_SIGNATURE)
                .putInt(REGISTRATION_COUNT, 0)
            if (request.force) {
                registrationStart.putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet())
            }
            registrationStart.apply()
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
        preferences.edit()
            .remove(REGISTERED_SIGNATURE)
            .putInt(REGISTRATION_COUNT, 0)
            .putStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet())
            .putString(StageTenAutomation.PREF_GEOFENCE_ERROR, fullMessage)
            .apply()
        (context.applicationContext as? ManulApplication)?.recordLog("ERROR", "אזורי מיקום: $fullMessage")
        // Fail open for location-owned app restrictions and scheduled Home;
        // keep unrelated manual/remote/quota policies intact.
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
 * Pure decision for "real location only": a zone may turn on only from a
 * fresh satellite (GPS) fix that is really inside it. Network/Wi-Fi
 * locations are never proof of presence — a club or mall access point can
 * be registered in Google's database at a completely different place,
 * which made zones show "active now" in the wrong location.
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
        // Clearly outside even after allowing for the fix error.
        if (distanceMeters - accuracyMeters > radiusMeters) return Verdict.OUTSIDE
        // Inside, allowing the same error at the edge so a real arrival
        // at the boundary is not missed.
        if (distanceMeters <= radiusMeters + accuracyMeters) return Verdict.INSIDE
        return Verdict.UNKNOWN
    }
}

class GeofenceTransitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != GeofenceAutomation.ACTION_GEOFENCE) return
        val event = GeofencingEvent.fromIntent(intent) ?: return
        val app = context.applicationContext as ManulApplication
        if (event.hasError()) {
            Log.e(TAG, "Geofence transition error ${event.errorCode}")
            app.recordLog("ERROR", "שגיאת אזור מיקום: ${event.errorCode}")
            app.securePreferences.edit()
                .putStringSet(ACTIVE_ZONES, emptySet())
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

    private suspend fun applyTransition(
        app: ManulApplication,
        transition: Int,
        ids: Set<String>,
        triggeringLocation: Location?,
    ) {
        val prefs = app.securePreferences
        val active = prefs.getStringSet(ACTIVE_ZONES, emptySet()).orEmpty().toMutableSet()
        if (transition == Geofence.GEOFENCE_TRANSITION_EXIT) {
            // Leaving always releases immediately; no proof needed to open.
            active -= ids
        } else {
            // ENTER/DWELL from Play services is only a hint: it is driven
            // by network/Wi-Fi location. Verify with a real GPS fix before
            // turning a zone on, so a mis-registered access point cannot
            // activate a zone in the wrong place.
            val zones = app.database.geofenceZoneDao().getAll()
                .filter { it.enabled && it.id in ids }
            val fix = realGpsFixInstance(app, triggeringLocation)
            for (zone in zones) {
                val verdict = if (fix == null) {
                    RealLocationGate.Verdict.UNKNOWN
                } else {
                    val distance = FloatArray(1)
                    Location.distanceBetween(
                        fix.latitude, fix.longitude, zone.latitude, zone.longitude, distance,
                    )
                    RealLocationGate.decide(
                        provider = fix.provider,
                        isMock = isMock(fix),
                        fixAgeMs = System.currentTimeMillis() - fix.time,
                        accuracyMeters = if (fix.hasAccuracy()) fix.accuracy else Float.NaN,
                        distanceMeters = distance[0],
                        radiusMeters = zone.radiusMeters,
                    )
                }
                when (verdict) {
                    RealLocationGate.Verdict.INSIDE -> {
                        active += zone.id
                        markGpsOutside(prefs, zone.id, outside = false)
                        // Learn this city's cellular cells for the
                        // indoor fallback (cellular only, no Wi-Fi).
                        val cells = runCatching { CellZoneManager.currentCells(app) }
                            .getOrDefault(emptySet())
                        if (cells.isNotEmpty()) {
                            val key = cityCellsKey(zone.effectiveGroupId)
                            val merged = prefs.getStringSet(key, emptySet()).orEmpty() + cells
                            prefs.edit().putStringSet(key, merged.take(200).toSet()).apply()
                        }
                    }
                    RealLocationGate.Verdict.OUTSIDE -> {
                        // Proven exit: silent immediately, even in
                        // the same city, until the fix is stale.
                        active -= zone.id
                        markGpsOutside(prefs, zone.id, outside = true)
                        prefs.edit().putBoolean(cityActiveKey(zone.effectiveGroupId), false).apply()
                    }
                    RealLocationGate.Verdict.UNKNOWN -> {
                        // No real fix (indoors / GPS off): do not turn on
                        // from Wi-Fi. DWELL gives a second verification
                        // chance after staying two minutes.
                        // Also clears a stale "active" left by an old
                        // Wi-Fi-driven entry that was never verified.
                        active -= zone.id
                        app.recordLog(
                            "INFO",
                            "אזור מיקום לא הופעל בלי מיקום GPS אמיתי: ${zone.name}",
                        )
                    }
                }
            }
        }
        if (!prefs.edit().putStringSet(ACTIVE_ZONES, active).commit()) {
            val message = "לא ניתן לשמור את מצב אזור המיקום; הגבלות המיקום שוחררו עד לרענון."
            Log.e(TAG, message)
            app.recordLog("ERROR", message)
            prefs.edit()
                .putStringSet(ACTIVE_ZONES, emptySet())
                .putString(StageTenAutomation.PREF_GEOFENCE_ERROR, message)
                .apply()
            runCatching { ScheduleBoundaryReceiver.requestGeofenceFailureRefresh(app) }
                .onFailure { Log.e(TAG, "Could not reconcile failed geofence state write", it) }
            return
        }
        val transitionName = when (transition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> "כניסה"
            Geofence.GEOFENCE_TRANSITION_DWELL -> "שהייה"
            else -> "יציאה"
        }
        Log.i(TAG, "Geofence $transitionName: ${ids.joinToString()}; active=${active.joinToString()}")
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
    internal suspend fun realGpsFixInstance(app: ManulApplication, triggering: Location?): Location? {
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
                    continuation.invokeOnCancellation { signal.cancel() }
                    runCatching {
                        manager.getCurrentLocation(
                            LocationManager.GPS_PROVIDER,
                            signal,
                            Executors.newSingleThreadExecutor(),
                        ) { location ->
                            if (continuation.isActive) continuation.resume(location)
                        }
                    }.onFailure {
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
                        @Suppress("DEPRECATION")
                        manager.requestSingleUpdate(LocationManager.GPS_PROVIDER, listener, null)
                    }.onFailure {
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            }
        }
    }

    companion object {
        const val ACTIVE_ZONES = "stage10_active_zones"
        private const val GPS_OUTSIDE_ZONES = "stage10_gps_outside_zones"
        private const val GPS_OUTSIDE_AT = "stage10_gps_outside_at"
        fun cityCellsKey(groupId: String) = "city_zone_cells_$groupId"
        fun cityActiveKey(groupId: String) = "city_zone_active_$groupId"

        fun markGpsOutside(
            prefs: android.content.SharedPreferences,
            zoneId: String,
            outside: Boolean,
        ) {
            val current = prefs.getStringSet(GPS_OUTSIDE_ZONES, emptySet()).orEmpty().toMutableSet()
            if (outside) current += zoneId else current -= zoneId
            prefs.edit()
                .putStringSet(GPS_OUTSIDE_ZONES, current)
                .putLong(GPS_OUTSIDE_AT, System.currentTimeMillis())
                .apply()
        }

        /** GPS-outside proof only while the fix is still fresh. */
        fun freshGpsOutsideIds(prefs: android.content.SharedPreferences): Set<String> {
            val at = prefs.getLong(GPS_OUTSIDE_AT, 0L)
            if (System.currentTimeMillis() - at !in 0..RealLocationGate.MAX_FIX_AGE_MS) {
                return emptySet()
            }
            return prefs.getStringSet(GPS_OUTSIDE_ZONES, emptySet()).orEmpty()
        }

        internal suspend fun realGpsFix(app: ManulApplication, triggering: Location?): Location? =
            GeofenceTransitionReceiver().realGpsFixInstance(app, triggering)

        /** Apply one decisive GPS fix to every enabled zone, now. */
        internal suspend fun applyGpsFix(app: ManulApplication, fix: Location) {
            val prefs = app.securePreferences
            val active = prefs.getStringSet(ACTIVE_ZONES, emptySet()).orEmpty().toMutableSet()
            val zones = app.database.geofenceZoneDao().getAll().filter { it.enabled }
            var changed = false
            for (zone in zones) {
                val distance = FloatArray(1)
                Location.distanceBetween(
                    fix.latitude, fix.longitude, zone.latitude, zone.longitude, distance,
                )
                val verdict = RealLocationGate.decide(
                    provider = fix.provider,
                    isMock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) fix.isMock
                    else @Suppress("DEPRECATION") fix.isFromMockProvider,
                    fixAgeMs = System.currentTimeMillis() - fix.time,
                    accuracyMeters = if (fix.hasAccuracy()) fix.accuracy else Float.NaN,
                    distanceMeters = distance[0],
                    radiusMeters = zone.radiusMeters,
                )
                when (verdict) {
                    RealLocationGate.Verdict.INSIDE -> {
                        if (active.add(zone.id)) changed = true
                        markGpsOutside(prefs, zone.id, outside = false)
                    }
                    RealLocationGate.Verdict.OUTSIDE -> {
                        if (active.remove(zone.id)) changed = true
                        markGpsOutside(prefs, zone.id, outside = true)
                        prefs.edit().putBoolean(cityActiveKey(zone.effectiveGroupId), false).apply()
                        changed = true
                    }
                    RealLocationGate.Verdict.UNKNOWN -> Unit
                }
            }
            if (changed) {
                prefs.edit().putStringSet(ACTIVE_ZONES, active).commit()
                ScheduleBoundaryReceiver.requestRefresh(app)
            }
        }
        private const val TAG = "ManulGeofence"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
