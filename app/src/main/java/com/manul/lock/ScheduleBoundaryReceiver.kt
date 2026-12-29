package com.manul.lock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Build
import android.os.UserManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

class ScheduleBoundaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // BOOT_COMPLETED must never crash the process (issue #7): any
        // failure here is logged and swallowed, schedules re-arm on the
        // next trigger (package replaced, time change, app open).
        try {
            if (intent.action !in handledActions) return
            val app = context.applicationContext as? ManulApplication ?: return
            if ((app.getSystemService(Context.USER_SERVICE) as? UserManager)?.isUserUnlocked != true) return
            // Boot screen opening is BootCompletedReceiver's fast path;
            // this receiver only refreshes schedules asynchronously after
            // the first frame, correcting windows that changed while off.
            val pending = goAsync()
            scope.launch {
                try {
                refreshLock.withLock {
                    val bootRefresh = intent.action == ACTION_BOOT_REFRESH ||
                        intent.action == Intent.ACTION_BOOT_COMPLETED ||
                        intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
                    val locationModeChanged = intent.action == LocationManager.MODE_CHANGED_ACTION
                    val reRegisterGeofences = bootRefresh || locationModeChanged
                    if (reRegisterGeofences) {
                        // Reboot indoors starts unknown for open zones;
                        // closed zones with entry proof stay closed
                        // until exit proof. Refresh resolves by policy.
                        GeofenceTransitionReceiver.markRebootUnknown(app.securePreferences)
                    }
                    if (intent.action == Intent.ACTION_USER_PRESENT) {
                        GeofenceAutomation.onUseTrigger(app)
                    }
                    refresh(
                        app,
                        reRegisterGeofences = reRegisterGeofences,
                        skipGeofenceRegistration = intent.action == ACTION_GEOFENCE_FAILURE_REFRESH,
                    )
                }
                } catch (error: Throwable) {
                    Log.e(TAG, "Could not refresh schedule boundaries", error)
                    runCatching {
                        app.recordLog("ERROR", "עדכון גבולות לוחות הזמנים נכשל: ${error.message}")
                    }
                } finally {
                    runCatching { pending.finish() }
                }
            }
        } catch (error: Throwable) {
            Log.e(TAG, "Schedule boundary broadcast failed", error)
        }
    }

    companion object {
        private const val TAG = "ManulSchedule"
        private const val ACTION_BOUNDARY = "com.manul.lock.SCHEDULE_BOUNDARY"
        private const val ACTION_REFRESH = "com.manul.lock.SCHEDULE_REFRESH"
        private const val ACTION_BOOT_REFRESH = "com.manul.lock.SCHEDULE_BOOT_REFRESH"
        private const val ACTION_GEOFENCE_FAILURE_REFRESH = "com.manul.lock.GEOFENCE_FAILURE_REFRESH"
        private val handledActions = setOf(
            ACTION_BOUNDARY,
            ACTION_REFRESH,
            ACTION_BOOT_REFRESH,
            ACTION_GEOFENCE_FAILURE_REFRESH,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            LocationManager.MODE_CHANGED_ACTION,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            Intent.ACTION_USER_PRESENT,
        )
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val refreshLock = Mutex()

        internal fun requestRefresh(context: Context) {
            context.sendBroadcast(Intent(context, ScheduleBoundaryReceiver::class.java).setAction(ACTION_REFRESH))
        }

        /** Rebuild Play-services geofences after boot or a location-permission change. */
        internal fun requestForceGeofenceRefresh(context: Context) {
            context.sendBroadcast(Intent(context, ScheduleBoundaryReceiver::class.java).setAction(ACTION_BOOT_REFRESH))
        }

        /** Reconcile only the failed location source; do not immediately loop on a failed registration. */
        internal fun requestGeofenceFailureRefresh(context: Context) {
            context.sendBroadcast(Intent(context, ScheduleBoundaryReceiver::class.java).setAction(ACTION_GEOFENCE_FAILURE_REFRESH))
        }

        private fun boundaryIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, ScheduleBoundaryReceiver::class.java).setAction(ACTION_BOUNDARY),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        private suspend fun refresh(
            app: ManulApplication,
            reRegisterGeofences: Boolean,
            skipGeofenceRegistration: Boolean = false,
        ) {
            val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pending = boundaryIntent(app)
            val next = StageTenAutomation.refresh(app, reRegisterGeofences, skipGeofenceRegistration)
            if (next == null) {
                alarms.cancel(pending)
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
                // No exact-alarm permission: keep boundaries working
                // approximately instead of dropping them until the next
                // manual refresh (e.g. after a restart).
                Log.w(TAG, "Exact alarms unavailable; using inexact schedule boundary")
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toEpochMilli(), pending)
                return
            }
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toEpochMilli(), pending)
            } catch (error: SecurityException) {
                // Exact-alarm permission can be revoked between the check
                // above and this call; keep the boundary approximately
                // instead of losing it or crashing the refresh.
                Log.w(TAG, "Exact alarm rejected; using inexact schedule boundary", error)
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toEpochMilli(), pending)
            }
        }
    }
}
