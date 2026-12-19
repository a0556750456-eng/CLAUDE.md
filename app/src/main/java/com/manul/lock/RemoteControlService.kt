package com.manul.lock

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Foreground service that exists only for the duration of one consented
 * remote-control session (mediaProjection type, as Android 14+ requires).
 * It is never started at boot, never polls, and stops itself on disconnect,
 * on the hard time limit, on idle, or on connection failure.
 */
class RemoteControlService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var peer: RemoteControlPeer? = null
    private var sessionId: String = ""
    private var adminName: String = ""
    private var deadlineMs: Long = 0L
    @Volatile private var lastAdminMessageMs: Long = 0L
    @Volatile private var ending = false
    private var watchdogJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_END -> {
                endSession("disconnected_on_device")
                return START_NOT_STICKY
            }
            ACTION_START -> {
                if (peer != null) return START_NOT_STICKY // one session at a time
                sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
                adminName = intent.getStringExtra(EXTRA_ADMIN_NAME).orEmpty()
                val durationSeconds = RemoteControlLimits.clampDurationSeconds(
                    intent.getIntExtra(EXTRA_DURATION_SECONDS, RemoteControlLimits.MAX_SESSION_SECONDS),
                )
                @Suppress("DEPRECATION")
                val projectionIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_PROJECTION_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_PROJECTION_INTENT)
                }
                if (sessionId.isBlank() || projectionIntent == null ||
                    RemoteControlManager.activeSessionId != sessionId
                ) {
                    // No matching explicit consent: refuse to capture anything.
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                deadlineMs = System.currentTimeMillis() + durationSeconds * 1_000L
                lastAdminMessageMs = System.currentTimeMillis()
                startForegroundWithNotification(durationSeconds)
                RemoteControlManager.endHandler = { endSession("disconnected_on_device") }
                startPeer(projectionIntent)
                startWatchdog()
            }
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        endSession("service_destroyed", stopService = false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startPeer(projectionIntent: Intent) {
        val preferences = (application as ManulApplication).securePreferences
        val signaling = RemoteControlSignaling(preferences)
        val remotePeer = RemoteControlPeer(
            context = this,
            signaling = signaling,
            sessionId = sessionId,
            role = "MANAGED",
            onConnected = {
                lastAdminMessageMs = System.currentTimeMillis()
                RemoteControlManager.markActive(sessionId, deadlineMs)
                serviceScope.launch {
                    runCatching { signaling.updateSessionStatus(sessionId, "ACTIVE") }
                }
                updateNotification()
            },
            onDisconnected = { reason -> endSession(reason) },
            onControlMessage = { message -> handleControlMessage(message) },
        )
        peer = remotePeer
        remotePeer.startManaged(projectionIntent)
    }

    private fun handleControlMessage(message: JSONObject) {
        lastAdminMessageMs = System.currentTimeMillis()
        when (message.optString("type")) {
            "ping" -> Unit
            "end" -> endSession("disconnected_by_admin")
            else -> {
                // Touch injection is gated per event on a live, consented,
                // unexpired session; anything else is dropped silently.
                if (!RemoteControlManager.isInputAllowed()) return
                val event = RemoteInputEvent.parse(message) ?: return
                RemoteControlAccessibilityService.inject(event)
            }
        }
    }

    /** Hard deadline + idle disconnect; runs only while the session exists. */
    private fun startWatchdog() {
        watchdogJob = serviceScope.launch {
            while (isActive && !ending) {
                // Sleep until the nearest deadline instead of waking
                // every second; capped so state changes are noticed.
                val now = System.currentTimeMillis()
                val idleDeadline = if (
                    RemoteControlManager.state == RemoteControlManager.State.ACTIVE
                ) {
                    lastAdminMessageMs + RemoteControlLimits.IDLE_TIMEOUT_MS
                } else {
                    Long.MAX_VALUE
                }
                val sleepMs = minOf(deadlineMs, idleDeadline) - now
                delay(sleepMs.coerceIn(250L, 15_000L))
                val after = System.currentTimeMillis()
                when {
                    after >= deadlineMs -> endSession("time_limit")
                    RemoteControlManager.state == RemoteControlManager.State.ACTIVE &&
                        after - lastAdminMessageMs > RemoteControlLimits.IDLE_TIMEOUT_MS ->
                        endSession("idle_timeout")
                }
            }
        }
    }

    private fun endSession(reason: String, stopService: Boolean = true) {
        if (ending) {
            if (stopService) stopSelf()
            return
        }
        ending = true
        Log.i("ManulRemoteControl", "Session ended: $reason")
        watchdogJob?.cancel()
        peer?.close()
        peer = null
        RemoteControlManager.clear(sessionId)
        if (stopService) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startForegroundWithNotification(durationSeconds: Int) {
        val hebrew = (application as ManulApplication).securePreferences
            .getBoolean("hebrew", true)
        RemoteControlNotifications.createChannel(this, hebrew)
        val notification = buildNotification(hebrew, durationSeconds)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                RemoteControlNotifications.SESSION_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(RemoteControlNotifications.SESSION_NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        if (ending) return
        val hebrew = (application as ManulApplication).securePreferences
            .getBoolean("hebrew", true)
        val remainingSeconds = ((deadlineMs - System.currentTimeMillis()) / 1_000L)
            .coerceAtLeast(0L).toInt()
        val manager = getSystemService(android.app.NotificationManager::class.java) ?: return
        manager.notify(
            RemoteControlNotifications.SESSION_NOTIFICATION_ID,
            buildNotification(hebrew, remainingSeconds),
        )
    }

    private fun buildNotification(hebrew: Boolean, remainingSeconds: Int) =
        NotificationCompat.Builder(this, RemoteControlNotifications.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_manul)
            .setContentTitle(
                if (hebrew) "שליטה מרחוק פעילה" else "Remote control active",
            )
            .setContentText(
                if (hebrew) "$adminName רואה ושולט במסך"
                else "$adminName is viewing and controlling the screen",
            )
            // System-rendered countdown: no periodic notify() wakeups.
            .setWhen(deadlineMs)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                0,
                if (hebrew) "ניתוק" else "Disconnect",
                PendingIntent.getService(
                    this, 7642,
                    Intent(this, RemoteControlService::class.java).setAction(ACTION_END),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()

    companion object {
        const val ACTION_START = "com.manul.lock.action.START_REMOTE_CONTROL"
        const val ACTION_END = "com.manul.lock.action.END_REMOTE_CONTROL"
        const val EXTRA_SESSION_ID = "remote_control_session_id"
        const val EXTRA_ADMIN_NAME = "remote_control_admin_name"
        const val EXTRA_DURATION_SECONDS = "remote_control_duration_seconds"
        const val EXTRA_PROJECTION_INTENT = "remote_control_projection_intent"
    }
}
