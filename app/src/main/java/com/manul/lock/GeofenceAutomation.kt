package com.manul.lock

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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

internal object GeofenceAutomation {
    private const val TAG = "ManulGeofence"
    private const val REGISTERED_SIGNATURE = "stage10_registered_geofence_signature"

    fun replaceZones(context: Context, zones: List<GeofenceZoneEntity>, force: Boolean = false) {
        val preferences = (context.applicationContext as ManulApplication).securePreferences
        // Geometry only: editing packages/hours/preset must not tear
        // down and re-register every geofence with Play services.
        val signature = zones.sortedBy { it.id }.joinToString("|") {
            "${it.id}:${it.latitude}:${it.longitude}:${it.radiusMeters}"
        }
        if (zones.isEmpty()) {
            if (!force && preferences.getString(REGISTERED_SIGNATURE, null) == "") return
            LocationServices.getGeofencingClient(context).removeGeofences(pendingIntent(context))
                .addOnSuccessListener { preferences.edit().putString(REGISTERED_SIGNATURE, "").apply() }
                .addOnFailureListener { Log.e(TAG, "Could not remove geofences", it) }
            return
        }
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            "Precise location permission is required for geofencing."
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            check(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                "Background location permission is required for geofence automation."
            }
        }
        if (!force && preferences.getString(REGISTERED_SIGNATURE, null) == signature) return
        val geofences = zones.map { zone ->
            require(zone.latitude.isFinite() && zone.latitude in -90.0..90.0)
            require(zone.longitude.isFinite() && zone.longitude in -180.0..180.0)
            require(zone.radiusMeters.isFinite() && zone.radiusMeters in 100f..100_000f)
            Geofence.Builder()
                .setRequestId(zone.id)
                .setCircularRegion(zone.latitude, zone.longitude, zone.radiusMeters)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                .setNotificationResponsiveness(5 * 60 * 1000)
                .build()
        }
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
            .addGeofences(geofences)
            .build()
        val client = LocationServices.getGeofencingClient(context)
        val intent = pendingIntent(context)
        client.removeGeofences(intent).addOnCompleteListener { removed ->
            if (!removed.isSuccessful) {
                Log.e(TAG, "Could not replace prior geofences", removed.exception)
                (context.applicationContext as ManulApplication).recordLog(
                    "ERROR", "עדכון אזורי מיקום נכשל: ${removed.exception?.message}",
                )
                return@addOnCompleteListener
            }
            client.addGeofences(request, intent)
                .addOnSuccessListener {
                    preferences.edit().putString(REGISTERED_SIGNATURE, signature).apply()
                    Log.i(TAG, "Registered ${zones.size} geofences")
                }
                .addOnFailureListener { error ->
                    Log.e(TAG, "Could not register geofences", error)
                    (context.applicationContext as ManulApplication).recordLog(
                        "ERROR", "רישום אזורי מיקום נכשל: ${error.message}",
                    )
                }
        }
    }

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            41,
            Intent(context, GeofenceTransitionReceiver::class.java).setAction(ACTION_GEOFENCE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    const val ACTION_GEOFENCE = "com.manul.lock.GEOFENCE_TRANSITION"
}

class GeofenceTransitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != GeofenceAutomation.ACTION_GEOFENCE) return
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            Log.e(TAG, "Geofence transition error ${event.errorCode}")
            (context.applicationContext as ManulApplication).recordLog("ERROR", "שגיאת אזור מיקום: ${event.errorCode}")
            return
        }
        val ids = event.triggeringGeofences.orEmpty().mapTo(mutableSetOf()) { it.requestId }
        val app = context.applicationContext as ManulApplication
        val prefs = app.securePreferences
        val active = prefs.getStringSet(ACTIVE_ZONES, emptySet()).orEmpty().toMutableSet()
        when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> active += ids
            Geofence.GEOFENCE_TRANSITION_EXIT -> active -= ids
            else -> return
        }
        if (!prefs.edit().putStringSet(ACTIVE_ZONES, active).commit()) {
            Log.e(TAG, "Could not save active geofence state")
            return
        }
        val pending = goAsync()
        scope.launch {
            try {
                // requestRefresh runs the same automation refresh and
                // re-arms the next boundary alarm; running both was a
                // duplicate DB/usage/policy pass per transition.
                ScheduleBoundaryReceiver.requestRefresh(app)
            } catch (error: Exception) {
                Log.e(TAG, "Could not apply geofence transition", error)
                app.recordLog("ERROR", "הפעלת אוטומציית מיקום נכשלה: ${error.message}")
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
