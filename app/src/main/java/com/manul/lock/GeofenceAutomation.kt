package com.manul.lock

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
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

    private data class RegistrationRequest(
        val context: Context,
        val zones: List<GeofenceZoneEntity>,
        val force: Boolean,
    )

    private val registrationLock = Any()
    private var registrationInProgress = false
    private var queuedRequest: RegistrationRequest? = null

    fun replaceZones(context: Context, zones: List<GeofenceZoneEntity>, force: Boolean = false) {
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

    private fun applyRequest(request: RegistrationRequest) {
        val context = request.context
        val app = context as? ManulApplication
        val preferences = app?.securePreferences
        try {
            check(app != null && preferences != null) { "Manul application context is unavailable." }
            val zones = request.zones.filter { it.enabled }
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
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                    // A shorter responsiveness window makes entry actions
                    // noticeably quicker while remaining within Android's
                    // power-aware geofence model.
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
            val previousSignature = preferences.getString(REGISTERED_SIGNATURE, null)
            val registrationStart = preferences.edit()
                .remove(REGISTERED_SIGNATURE)
                .putInt(REGISTRATION_COUNT, 0)
            // A changed center/radius/zone set invalidates the old inside/outside
            // cache. INITIAL_TRIGGER_ENTER will rebuild it for the new geometry.
            if (request.force || previousSignature != signature) {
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
        val prefs = app.securePreferences
        val active = prefs.getStringSet(ACTIVE_ZONES, emptySet()).orEmpty().toMutableSet()
        when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> active += ids
            Geofence.GEOFENCE_TRANSITION_EXIT -> active -= ids
            else -> return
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
        val transitionName = if (event.geofenceTransition == Geofence.GEOFENCE_TRANSITION_ENTER) "כניסה" else "יציאה"
        Log.i(TAG, "Geofence $transitionName: ${ids.joinToString()}; active=${active.joinToString()}")
        app.recordLog("INFO", "זוהתה $transitionName לאזור מיקום: ${ids.joinToString()}")
        val pending = goAsync()
        scope.launch {
            try {
                // The same refresh applies/removes all source-owned policies
                // and schedules the next boundary alarm.
                ScheduleBoundaryReceiver.requestRefresh(app)
            } catch (error: Exception) {
                Log.e(TAG, "Could not apply geofence transition", error)
                app.recordLog("ERROR", "הפעלת אוטומציית מיקום נכשלה: ${error.message}")
                prefs.edit()
                    .putString(StageTenAutomation.PREF_GEOFENCE_ERROR, "הפעלת פעולות אזור המיקום נכשלה: ${error.message}")
                    .apply()
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTIVE_ZONES = "stage10_active_zones"
        private const val TAG = "ManulGeofence"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
