package com.manul.lock

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.Channel

/**
 * Push-driven wake-up for Supabase remote management.
 *
 * The managed/admin device does NOT poll Supabase. It syncs once when the
 * management service starts (app open / pairing / boot restore) and then
 * sits idle — no timer, no wakelock, no network — until Supabase sends a
 * data-only FCM message ("new remote changes are waiting") or the UI asks
 * for an explicit sync. Triggers are conflated: a burst of pushes causes
 * one extra sync pass, never a queue of them.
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
     * Wake from push: start the foreground management service if needed
     * (its initial sync applies the waiting changes automatically, with no
     * on-device approval after the one-time pairing), and trigger a sync
     * pass if it is already running idle.
     */
    fun wake(context: Context) {
        // Do not queue a trigger before starting: a freshly created service
        // already syncs in onCreate, and a running one syncs from
        // onStartCommand — queueing here too made every push wake run the
        // whole sync twice.
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, SupabaseRemoteManagementService::class.java)
                    .setAction(SupabaseRemoteManagementService.ACTION_SYNC),
            )
        }.onFailure {
            // Background-start restriction on some OEM builds: if the service
            // is already running idle this trigger still reaches it; if not,
            // the next service start / app open syncs, and the 48-hour
            // command queue keeps the change safe meanwhile.
            requestSync()
            Log.w("ManulRemotePush", "Could not start remote service from push", it)
        }
    }
}
