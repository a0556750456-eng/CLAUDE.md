package com.manul.lock

import android.Manifest
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
                setOf(UserManager.DISALLOW_CONFIG_LOCATION, UserManager.DISALLOW_AIRPLANE_MODE),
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
    private const val GPS_EXIT_COOLDOWN_MS = 30 * 1000L
    private const val GPS_ENTRY_COOLDOWN_MS = 60 * 1000L
    private const val CELL_EVENT_DEBOUNCE_MS = 5 * 1000L
    @Volatile private var lastCellEventMs = 0L
    private var screenReceiver: BroadcastReceiver? = null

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
                    val listener = object : PhoneStateListener() {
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
        if (screenReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(receiverContext: Context, intent: Intent) {
                    // Window moment: screen on / unlock wakes one short
                    // GPS burst so a good fix decides immediately.
                    gpsBurst(app)
                    ScheduleBoundaryReceiver.requestRefresh(app)
                }
            }
            runCatching {
                context.registerReceiver(
                    receiver,
                    IntentFilter().apply {
                        addAction(Intent.ACTION_SCREEN_ON)
                        addAction(Intent.ACTION_USER_PRESENT)
                    },
                )
                screenReceiver = receiver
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
                        GeofenceTransitionReceiver.markMotionSuspect(app)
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
        screenReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        screenReceiver = null
    }

    private fun onCellEvent(app: ManulApplication) {
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastCellEventMs < CELL_EVENT_DEBOUNCE_MS) return
        lastCellEventMs = nowMs
        // Cellular data never enters a zone. It only tracks a possible
        // drastic exit after a hard GPS entry, and wakes one GPS burst.
        eventScope.launch {
            val exited = GeofenceTransitionReceiver.evaluateCellularExit(app)
            if (exited) ScheduleBoundaryReceiver.requestRefresh(app)
        }
        val prefs = app.securePreferences
        val inside = prefs.getStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet())
            .orEmpty().isNotEmpty()
        if (inside) gpsBurst(app)
    }

    /** Screen-on, unlock or managed-app launch: check location now. */
    internal fun onUseTrigger(context: Context) {
        val app = context.applicationContext as? ManulApplication ?: return
        if (app.securePreferences.getInt(REGISTRATION_COUNT, 0) <= 0) return
        gpsBurst(app)
    }

    /**
     * One short satellite burst collecting up to two fixes, so hard
     * entry can require two consistent readings and a grey first
     * reading gets one immediate second chance. Asymmetric cooldown:
     * exit checks repeat faster than entry checks; a failed burst
     * never blocks a window fix for five minutes.
     */
    internal fun gpsBurst(app: ManulApplication) {
        val nowMs = System.currentTimeMillis()
        val inside = app.securePreferences
            .getStringSet(GeofenceTransitionReceiver.ACTIVE_ZONES, emptySet())
            .orEmpty().isNotEmpty()
        val cooldown = if (inside) GPS_EXIT_COOLDOWN_MS else GPS_ENTRY_COOLDOWN_MS
        if (nowMs - lastGpsBurstMs < cooldown) return
        lastGpsBurstMs = nowMs
        eventScope.launch {
            val fixes = GeofenceTransitionReceiver.realGpsFixes(app, null)
            if (fixes.isNotEmpty()) {
                GeofenceTransitionReceiver.applyGpsFixes(app, fixes)
            }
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
                "${it.id}:${it.latitude}:${it.longitude}:${RealLocationGate.normalizeRadius(it.radiusMeters)}"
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
                require(zone.latitude.isFinite() && zone.longitude.isFinite())
                Geofence.Builder()
                    .setRequestId(zone.id)
                    .setCircularRegion(zone.latitude, zone.longitude, RealLocationGate.normalizeRadius(zone.radiusMeters))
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
 * Hard entry, easy exit. Entry needs fresh, accurate satellite GPS
 * deep inside the zone; exit needs only one reliable small movement
 * beyond the boundary. Grey readings decide nothing. Network/Wi-Fi
 * locations are never proof of presence.
 *
 * Radius is at least 500 m and may only be enlarged above that.
 * A 500 m zone is an area, not proof of a specific home or building.
 */
internal object RealLocationGate {
    enum class Verdict { INSIDE, OUTSIDE, UNKNOWN }

    const val MIN_RADIUS_METERS = 500f
    const val MAX_ENTRY_ACCURACY_METERS = 30f
    const val STRONG_ENTRY_ACCURACY_METERS = 10f
    const val MAX_EXIT_ACCURACY_METERS = 30f
    const val MAX_FIX_AGE_MS = 30 * 1000L
    const val ENTRY_CORE_FRACTION = 0.7f
    const val EXIT_BEYOND_METERS = 15f

    fun normalizeRadius(radiusMeters: Float): Float =
        if (radiusMeters.isFinite()) maxOf(radiusMeters, MIN_RADIUS_METERS)
        else MIN_RADIUS_METERS

    /** One reading is entry-eligible only deep inside with good accuracy. */
    fun entryEligible(
        provider: String?,
        isMock: Boolean,
        fixAgeMs: Long,
        accuracyMeters: Float,
        distanceMeters: Float,
        radiusMeters: Float,
    ): Boolean {
        if (provider != LocationManager.GPS_PROVIDER || isMock) return false
        if (fixAgeMs !in 0..MAX_FIX_AGE_MS) return false
        if (!accuracyMeters.isFinite() || accuracyMeters <= 0f ||
            accuracyMeters > MAX_ENTRY_ACCURACY_METERS
        ) return false
        if (!distanceMeters.isFinite() || distanceMeters < 0f) return false
        val radius = normalizeRadius(radiusMeters)
        return distanceMeters + accuracyMeters <= radius * ENTRY_CORE_FRACTION
    }

    /** A single exceptionally strong deep reading may enter alone. */
    fun strongEntry(
        provider: String?,
        isMock: Boolean,
        fixAgeMs: Long,
        accuracyMeters: Float,
        distanceMeters: Float,
        radiusMeters: Float,
    ): Boolean =
        entryEligible(provider, isMock, fixAgeMs, accuracyMeters, distanceMeters, radiusMeters) &&
            accuracyMeters <= STRONG_ENTRY_ACCURACY_METERS &&
            distanceMeters + accuracyMeters <= normalizeRadius(radiusMeters) * 0.5f

    /** Two entry readings agree when they are close in place and time. */
    fun entryReadingsAgree(
        firstDistanceMeters: Float,
        firstAccuracyMeters: Float,
        secondDistanceMeters: Float,
        secondAccuracyMeters: Float,
        gapMs: Long,
    ): Boolean =
        gapMs in 0..15_000L &&
            kotlin.math.abs(firstDistanceMeters - secondDistanceMeters) <=
            maxOf(30f, firstAccuracyMeters + secondAccuracyMeters)

    /**
     * Easy exit: one fresh accurate reading reliably beyond the
     * boundary, or at least 15 m beyond it while moving outward.
     */
    fun exitProven(
        provider: String?,
        isMock: Boolean,
        fixAgeMs: Long,
        accuracyMeters: Float,
        distanceMeters: Float,
        radiusMeters: Float,
        previousDistanceMeters: Float? = null,
    ): Boolean {
        if (provider != LocationManager.GPS_PROVIDER || isMock) return false
        if (fixAgeMs !in 0..MAX_FIX_AGE_MS) return false
        if (!accuracyMeters.isFinite() || accuracyMeters <= 0f ||
            accuracyMeters > MAX_EXIT_ACCURACY_METERS
        ) return false
        if (!distanceMeters.isFinite() || distanceMeters < 0f) return false
        val radius = normalizeRadius(radiusMeters)
        if (distanceMeters - accuracyMeters > radius) return true
        return distanceMeters >= radius + EXIT_BEYOND_METERS &&
            previousDistanceMeters != null &&
            distanceMeters > previousDistanceMeters
    }

    /**
     * Single-reading verdict for callers that already hold state:
     * INSIDE here means entry-eligible, not yet entered; entry still
     * needs a strong reading or two consistent readings.
     */
    fun decide(
        provider: String?,
        isMock: Boolean,
        fixAgeMs: Long,
        accuracyMeters: Float,
        distanceMeters: Float,
        radiusMeters: Float,
        previousDistanceMeters: Float? = null,
    ): Verdict = when {
        exitProven(
            provider, isMock, fixAgeMs, accuracyMeters,
            distanceMeters, radiusMeters, previousDistanceMeters,
        ) -> Verdict.OUTSIDE
        entryEligible(
            provider, isMock, fixAgeMs, accuracyMeters,
            distanceMeters, radiusMeters,
        ) -> Verdict.INSIDE
        else -> Verdict.UNKNOWN
    }
}

/**
 * Pure drastic-exit decision. Cellular data never enters; after a
 * hard GPS entry, disappearance of every learned serving cell plus a
 * stable unknown serving cell and motion proves a far exit. A small
 * antenna change at home, IP or a city name alone decides nothing.
 */
internal object DrasticCellExit {
    // A new serving cell indoors (shelter, lift, car park) is normal
    // antenna behaviour, not far-exit proof. Require a long stable
    // absence of every learned cell, repeated checks and motion.
    const val STABLE_MS = 30 * 60 * 1000L
    const val MAX_LEARNED_CELLS = 12
    const val LEARNED_TTL_MS = 30L * 24 * 60 * 60 * 1000

    fun isDrastic(
        learnedServingCells: Set<String>,
        currentServingCell: String?,
        candidateSinceMs: Long,
        candidateChecks: Int,
        motionSeen: Boolean,
        nowMs: Long,
    ): Boolean =
        learnedServingCells.isNotEmpty() &&
            !currentServingCell.isNullOrBlank() &&
            currentServingCell !in learnedServingCells &&
            candidateChecks >= 3 &&
            motionSeen &&
            nowMs - candidateSinceMs >= STABLE_MS

    /** Keep newest learned serving cells, prune old ones, cap the set. */
    fun pruneLearned(
        encoded: Set<String>,
        nowMs: Long,
    ): Set<String> = encoded
        .mapNotNull { entry ->
            val at = entry.substringAfterLast('|').toLongOrNull() ?: return@mapNotNull null
            val cell = entry.substringBeforeLast('|')
            if (cell.isBlank() || nowMs - at !in 0..LEARNED_TTL_MS) null else cell to at
        }
        .groupBy { it.first }
        .map { (cell, times) -> cell to times.maxOf { it.second } }
        .sortedByDescending { it.second }
        .take(MAX_LEARNED_CELLS)
        .mapTo(mutableSetOf()) { "${it.first}|${it.second}" }
}

class GeofenceTransitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != GeofenceAutomation.ACTION_GEOFENCE) return
        val event = GeofencingEvent.fromIntent(intent) ?: return
        val app = context.applicationContext as ManulApplication
        if (event.hasError()) {
            Log.e(TAG, "Geofence transition error ${event.errorCode}")
            app.recordLog("ERROR", "שגיאת אזור מיקום: ${event.errorCode}")
            // A Play-services error (common in a shelter) is not exit
            // proof: keep proven-inside zones exactly as they were.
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

    private suspend fun applyTransition(
        app: ManulApplication,
        transition: Int,
        ids: Set<String>,
        triggeringLocation: Location?,
    ) {
        // Geofence ENTER/DWELL/EXIT is only a wake hint. It may be
        // driven by Wi-Fi, so it never enters or exits by itself:
        // hard GPS entry and easy GPS exit decide, immediately.
        if (transition == Geofence.GEOFENCE_TRANSITION_EXIT) {
            markSuspect(app, ids)
        }
        val fixes = realGpsFixesInstance(app, triggeringLocation)
        if (fixes.isNotEmpty()) applyGpsFixes(app, fixes)
        val transitionName = when (transition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> "כניסה"
            Geofence.GEOFENCE_TRANSITION_DWELL -> "שהייה"
            else -> "יציאה"
        }
        Log.i(TAG, "Geofence hint $transitionName: ${ids.joinToString()}")
        ScheduleBoundaryReceiver.requestRefresh(app)
    }

    private fun isMock(location: Location): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) location.isMock
        else @Suppress("DEPRECATION") location.isFromMockProvider

    /**
     * Up to two fresh satellite fixes in one short burst. The
     * triggering location counts only when it already is such a fix.
     * Network/Wi-Fi providers are never queried.
     */
    internal suspend fun realGpsFixesInstance(
        app: ManulApplication,
        triggering: Location?,
    ): List<Location> {
        val collected = mutableListOf<Location>()
        fun add(location: Location?) {
            if (location == null || collected.size >= 2) return
            if (location.provider != LocationManager.GPS_PROVIDER || isMock(location)) {
                if (location != null && isMock(location)) {
                    app.recordLog("ERROR", "מיקום מזויף נדחה באזור מיקום")
                }
                return
            }
            if (System.currentTimeMillis() - location.time !in 0..RealLocationGate.MAX_FIX_AGE_MS) return
            if (collected.any { it.time == location.time }) return
            collected += location
        }
        add(triggering)
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) return collected
        val manager = app.getSystemService(LocationManager::class.java) ?: return collected
        if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) return collected
        add(runCatching { manager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull())
        if (collected.size >= 2) return collected
        withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine<Unit> { continuation ->
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        add(location)
                        if (collected.size >= 2) {
                            manager.removeUpdates(this)
                            if (continuation.isActive) continuation.resume(Unit)
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) {
                        manager.removeUpdates(this)
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                }
                continuation.invokeOnCancellation { manager.removeUpdates(listener) }
                runCatching {
                    manager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, 1_000L, 0f, listener,
                        Looper.getMainLooper(),
                    )
                }.onFailure {
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
        }
        return collected
    }

    companion object {
        const val ACTIVE_ZONES = "stage10_active_zones"
        private const val GPS_OUTSIDE_ZONES = "stage10_gps_outside_zones"
        private const val PREF_REBOOT_UNKNOWN = "location_reboot_unknown"
        // Open-in-zone permit is finite, but a normal shelter stay
        // must not expire it: 12h, ended early only by exit proof.
        const val OPEN_LEASE_MS = 12 * 60 * 60 * 1000L
        const val CLOSED_LEASE_MS = 12 * 60 * 60 * 1000L
        // Suspect (geofence EXIT hint / motion / cell change) alone
        // never disconnects; it only wakes GPS checks. Kept for
        // boundary scheduling compatibility, effectively unbounded.
        const val SUSPECT_GRACE_MS = 12 * 60 * 60 * 1000L

        fun leaseUntilKey(groupId: String) = "zone_lease_until_$groupId"
        fun provenInsideKey(groupId: String) = "zone_proven_inside_$groupId"
        fun provenAtKey(groupId: String) = "zone_proven_at_$groupId"
        fun exitProvenKey(groupId: String) = "zone_exit_proven_$groupId"
        fun suspectSinceKey(groupId: String) = "zone_suspect_since_$groupId"
        fun servingCellsKey(groupId: String) = "zone_serving_cells_$groupId"
        fun drasticCandidateKey(groupId: String) = "zone_drastic_candidate_$groupId"
        fun motionAtKey(groupId: String) = "zone_motion_at_$groupId"
        private fun lastDistanceKey(zoneId: String) = "zone_last_distance_$zoneId"
        private fun entryCandidateKey(zoneId: String) = "zone_entry_candidate_$zoneId"

        // Legacy keys kept only so old city state can be cleared.
        fun cityCellsKey(groupId: String) = "city_zone_cells_$groupId"
        fun cityActiveKey(groupId: String) = "city_zone_active_$groupId"

        fun markRebootUnknown(prefs: android.content.SharedPreferences) {
            prefs.edit().putBoolean(PREF_REBOOT_UNKNOWN, true).apply()
        }

        fun consumeRebootUnknown(prefs: android.content.SharedPreferences): Boolean {
            val value = prefs.getBoolean(PREF_REBOOT_UNKNOWN, false)
            if (value) prefs.edit().remove(PREF_REBOOT_UNKNOWN).apply()
            return value
        }

        internal fun markMotionSuspect(app: ManulApplication) {
            val prefs = app.securePreferences
            val nowMs = System.currentTimeMillis()
            val editor = prefs.edit()
            prefs.getStringSet(ACTIVE_ZONES, emptySet()).orEmpty().forEach { zoneId ->
                // Group is resolved in refresh; motion time is kept
                // per active place and mirrored by group there.
                editor.putLong(motionAtKey(zoneId), nowMs)
                if (!prefs.contains(suspectSinceKey(zoneId))) {
                    editor.putLong(suspectSinceKey(zoneId), nowMs)
                }
            }
            editor.apply()
        }

        private fun markSuspect(app: ManulApplication, zoneIds: Set<String>) {
            val prefs = app.securePreferences
            val nowMs = System.currentTimeMillis()
            val editor = prefs.edit()
            zoneIds.forEach { zoneId ->
                if (!prefs.contains(suspectSinceKey(zoneId))) {
                    editor.putLong(suspectSinceKey(zoneId), nowMs)
                }
            }
            editor.apply()
        }

        internal suspend fun realGpsFixes(
            app: ManulApplication,
            triggering: Location?,
        ): List<Location> = GeofenceTransitionReceiver().realGpsFixesInstance(app, triggering)

        internal suspend fun realGpsFix(app: ManulApplication, triggering: Location?): Location? =
            realGpsFixes(app, triggering).firstOrNull()

        private fun learnServingCell(app: ManulApplication, groupId: String) {
            val cell = runCatching { CellZoneManager.currentServingCell(app) }.getOrNull()
                ?: return
            val prefs = app.securePreferences
            val nowMs = System.currentTimeMillis()
            val learned = DrasticCellExit.pruneLearned(
                prefs.getStringSet(servingCellsKey(groupId), emptySet()).orEmpty() +
                    "$cell|$nowMs",
                nowMs,
            )
            prefs.edit().putStringSet(servingCellsKey(groupId), learned).apply()
        }

        private fun markInside(
            app: ManulApplication,
            zone: GeofenceZoneEntity,
            active: MutableSet<String>,
        ) {
            val prefs = app.securePreferences
            val nowMs = System.currentTimeMillis()
            val groupId = zone.effectiveGroupId
            active += zone.id
            val leaseMs = if (zone.appPolicy == ScheduledAppPolicy.ALLOW_ONLY_DURING_RANGE.name) {
                OPEN_LEASE_MS
            } else {
                CLOSED_LEASE_MS
            }
            prefs.edit()
                .putBoolean(provenInsideKey(groupId), true)
                .putLong(provenAtKey(groupId), nowMs)
                .putBoolean(exitProvenKey(groupId), false)
                .putLong(leaseUntilKey(groupId), nowMs + leaseMs)
                .remove(suspectSinceKey(groupId))
                .remove(suspectSinceKey(zone.id))
                .remove(drasticCandidateKey(groupId))
                .remove(entryCandidateKey(zone.id))
                .remove(cityActiveKey(groupId))
                .apply()
            learnServingCell(app, groupId)
        }

        private fun markOutside(
            app: ManulApplication,
            zone: GeofenceZoneEntity,
            active: MutableSet<String>,
        ) {
            val prefs = app.securePreferences
            val groupId = zone.effectiveGroupId
            active -= zone.id
            // Exit proof stays until a new hard GPS entry. Cellular
            // data in the same city can never revive the zone.
            prefs.edit()
                .putBoolean(provenInsideKey(groupId), false)
                .putBoolean(exitProvenKey(groupId), true)
                .remove(leaseUntilKey(groupId))
                .remove(suspectSinceKey(groupId))
                .remove(suspectSinceKey(zone.id))
                .remove(drasticCandidateKey(groupId))
                .remove(entryCandidateKey(zone.id))
                .remove(cityActiveKey(groupId))
                .apply()
        }

        /**
         * Apply one burst of GPS fixes to every enabled zone, now.
         * Entry is hard, exit is easy, grey readings change nothing.
         */
        internal suspend fun applyGpsFixes(app: ManulApplication, fixes: List<Location>) {
            if (fixes.isEmpty()) return
            val prefs = app.securePreferences
            val active = prefs.getStringSet(ACTIVE_ZONES, emptySet()).orEmpty().toMutableSet()
            val zones = app.database.geofenceZoneDao().getAll().filter { it.enabled }
            var changed = false
            for (zone in zones) {
                var previousDistance = prefs.getFloat(lastDistanceKey(zone.id), Float.NaN)
                    .takeIf { it.isFinite() }
                for (fix in fixes.sortedBy { it.time }) {
                    val distance = FloatArray(1)
                    Location.distanceBetween(
                        fix.latitude, fix.longitude, zone.latitude, zone.longitude, distance,
                    )
                    val accuracy = if (fix.hasAccuracy()) fix.accuracy else Float.NaN
                    val ageMs = System.currentTimeMillis() - fix.time
                    val mock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) fix.isMock
                    else @Suppress("DEPRECATION") fix.isFromMockProvider
                    if (mock) app.recordLog("ERROR", "מיקום מזויף נדחה באזור מיקום: ${zone.name}")
                    val radius = RealLocationGate.normalizeRadius(zone.radiusMeters)
                    when {
                        RealLocationGate.exitProven(
                            fix.provider, mock, ageMs, accuracy,
                            distance[0], radius, previousDistance,
                        ) -> {
                            val wasActive = zone.id in active
                            markOutside(app, zone, active)
                            if (wasActive) changed = true
                        }
                        RealLocationGate.strongEntry(
                            fix.provider, mock, ageMs, accuracy, distance[0], radius,
                        ) -> {
                            val wasActive = zone.id in active
                            markInside(app, zone, active)
                            if (!wasActive) changed = true
                        }
                        RealLocationGate.entryEligible(
                            fix.provider, mock, ageMs, accuracy, distance[0], radius,
                        ) -> {
                            val candidate = prefs.getString(entryCandidateKey(zone.id), null)
                                ?.split('|')
                            val candidateDistance = candidate?.getOrNull(0)?.toFloatOrNull()
                            val candidateAccuracy = candidate?.getOrNull(1)?.toFloatOrNull()
                            val candidateAt = candidate?.getOrNull(2)?.toLongOrNull()
                            val agrees = candidateDistance != null &&
                                candidateAccuracy != null && candidateAt != null &&
                                RealLocationGate.entryReadingsAgree(
                                    candidateDistance, candidateAccuracy,
                                    distance[0], accuracy,
                                    fix.time - candidateAt,
                                )
                            if (agrees || zone.id in active) {
                                val wasActive = zone.id in active
                                markInside(app, zone, active)
                                if (!wasActive) changed = true
                            } else {
                                prefs.edit().putString(
                                    entryCandidateKey(zone.id),
                                    "${distance[0]}|$accuracy|${fix.time}",
                                ).apply()
                            }
                        }
                        else -> Unit // Grey window reading: no flap.
                    }
                    // Only a trustworthy fix may become the previous
                    // distance; a grey/inaccurate shelter reading must
                    // not set up the next reading as a fake easy exit.
                    if (distance[0].isFinite() && !mock &&
                        fix.provider == LocationManager.GPS_PROVIDER &&
                        ageMs in 0..RealLocationGate.MAX_FIX_AGE_MS &&
                        accuracy.isFinite() && accuracy <= 30f
                    ) {
                        previousDistance = distance[0]
                        prefs.edit().putFloat(lastDistanceKey(zone.id), distance[0]).apply()
                    }
                }
            }
            prefs.edit().putStringSet(ACTIVE_ZONES, active).commit()
            if (changed) ScheduleBoundaryReceiver.requestRefresh(app)
        }

        internal suspend fun applyGpsFix(app: ManulApplication, fix: Location) =
            applyGpsFixes(app, listOf(fix))

        /**
         * Drastic cellular exit only. Returns true when a zone was
         * released. Never enters a zone and never revives one after
         * GPS exit proof.
         */
        internal suspend fun evaluateCellularExit(app: ManulApplication): Boolean {
            val prefs = app.securePreferences
            val active = prefs.getStringSet(ACTIVE_ZONES, emptySet()).orEmpty().toMutableSet()
            if (active.isEmpty()) return false
            val zones = app.database.geofenceZoneDao().getAll()
                .filter { it.enabled && it.id in active }
            if (zones.isEmpty()) return false
            val serving = runCatching { CellZoneManager.currentServingCell(app) }.getOrNull()
                ?: return false
            val nowMs = System.currentTimeMillis()
            var exited = false
            for (group in zones.groupBy { it.effectiveGroupId }.values) {
                val zone = group.first()
                val groupId = zone.effectiveGroupId
                if (!prefs.getBoolean(provenInsideKey(groupId), false)) continue
                val learnedEncoded = DrasticCellExit.pruneLearned(
                    prefs.getStringSet(servingCellsKey(groupId), emptySet()).orEmpty(),
                    nowMs,
                )
                prefs.edit().putStringSet(servingCellsKey(groupId), learnedEncoded).apply()
                val learned = learnedEncoded.mapTo(mutableSetOf()) {
                    it.substringBeforeLast('|')
                }
                if (learned.isEmpty() || serving in learned) {
                    prefs.edit()
                        .remove(drasticCandidateKey(groupId))
                        .remove(suspectSinceKey(groupId))
                        .apply()
                    continue
                }
                // Shortly after hard entry the phone often settles on
                // an indoor/shelter cell that was not serving outside.
                // Learn that one extra cell; learning is capped so a
                // long trip cannot teach every far cell as "home".
                val provenAt = prefs.getLong(provenAtKey(groupId), 0L)
                if (learned.size < 2 && provenAt > 0L && nowMs - provenAt <= 30 * 60 * 1000L) {
                    learnServingCell(app, groupId)
                    prefs.edit()
                        .remove(drasticCandidateKey(groupId))
                        .remove(suspectSinceKey(groupId))
                        .apply()
                    continue
                }
                val candidate = prefs.getString(drasticCandidateKey(groupId), null)?.split('|')
                val candidateCell = candidate?.getOrNull(0)
                val candidateSince = candidate?.getOrNull(1)?.toLongOrNull()
                val candidateChecks = candidate?.getOrNull(2)?.toIntOrNull() ?: 0
                val motionAt = maxOf(
                    prefs.getLong(motionAtKey(groupId), 0L),
                    group.maxOfOrNull { prefs.getLong(motionAtKey(it.id), 0L) } ?: 0L,
                )
                val motionSeen = candidateSince != null && motionAt >= candidateSince
                if (candidateCell == serving && candidateSince != null) {
                    val checks = candidateChecks + 1
                    prefs.edit().putString(
                        drasticCandidateKey(groupId),
                        "$serving|$candidateSince|$checks",
                    ).apply()
                    if (DrasticCellExit.isDrastic(
                            learned, serving, candidateSince, checks, motionSeen, nowMs,
                        )
                    ) {
                        group.forEach { markOutside(app, it, active) }
                        app.recordLog("INFO", "יציאה דרסטית לפי סלולר שחררה אזור מיקום: ${zone.name}")
                        exited = true
                    }
                } else {
                    prefs.edit()
                        .putString(drasticCandidateKey(groupId), "$serving|$nowMs|1")
                        .putLong(suspectSinceKey(groupId), nowMs)
                        .apply()
                }
            }
            if (exited) prefs.edit().putStringSet(ACTIVE_ZONES, active).commit()
            return exited
        }

        private const val TAG = "ManulGeofence"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
