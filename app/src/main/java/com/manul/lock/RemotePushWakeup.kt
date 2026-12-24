package com.manul.lock

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.Channel

/**
 * Push-driven wake-up for Supabase remote management.
 *
 * The managed/admin device does NOT poll Supabase. A short-lived management
 * service runs one sync batch on app open, pairing, boot restore, or FCM push,
 * then stops its foreground service. Between events there is no timer,
 * wakelock, persistent remote-sync service, or network traffic. Triggers are
 * conflated so a burst of pushes produces at most one additional sync pass.
 */
internal object RemotePushWakeup {
    const val PREF_FCM_TOKEN = "supabase_remote_fcm_token"
    const val PREF_FCM_TOKEN_REGISTERED = "supabase_remote_fcm_token_registered"

    /** Conflated trigger consumed by SupabaseRemoteManagementService. */
    val triggers = Channel<Unit>(Channel.CONFLATED)

    /** Ask the running service for one sync pass (no-op burst coalescing). */
    fun requestSync() {
        triggers.trySend(Unit)
    }

    /**
     * Wake from push: start the short-lived foreground sync service. It
     * drains pending work and stops; a new event starts it again.
     */
    fun wake(context: Context) {
        // onStartCommand queues exactly one conflated sync request. A
        // running service drains it; a stopped service is recreated by FCM.
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, SupabaseRemoteManagementService::class.java)
                    .setAction(SupabaseRemoteManagementService.ACTION_SYNC),
            )
        }.onFailure {
            // If the platform/OEM blocks a background service start, keep
            // the trigger for a running instance if one exists. Otherwise the
            // server-side 48-hour command queue preserves pending work until
            // the next permitted app/service start.
            requestSync()
            Log.w("ManulRemotePush", "Could not start remote service from push", it)
        }
    }
}
