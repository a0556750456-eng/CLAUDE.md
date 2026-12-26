package com.manul.lock

import android.util.Log
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * FCM receiver for remote-management wake-ups.
 *
 * Supabase (Edge Function `notify-remote-sync`, fired by database webhooks
 * on new remote commands/messages) sends a data-only, high-priority
 * message: { "type": "remote_sync" }. Nothing is shown to the user and no
 * settings travel in the push itself — it only says "something new is
 * waiting", and the device then pulls and applies it from Supabase
 * automatically. This replaces the old 15-second polling loop.
 *
 * Requires the Firebase project setup in REMOTE_PUSH_FCM.md
 * (google-services.json, google-services plugin, manifest declaration).
 * Without it no token is issued and sync happens on service start/app open.
 */
class ManulFirebaseMessagingService : FirebaseMessagingService() {

    override fun onCreate() {
        super.onCreate()
        // Proactively fetch the current token: onNewToken alone can miss a
        // token issued before the app was ready or a failed store.
        runCatching {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                if (!token.isNullOrBlank()) onNewToken(token)
            }
        }.onFailure { Log.w("ManulRemotePush", "Could not fetch FCM token", it) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] == "remote_sync") {
            RemotePushWakeup.wake(this)
        }
    }

    override fun onNewToken(token: String) {
        // Stored, then registered with Supabase on the next sync pass
        // (register_push_token RPC, migration 014). Trigger one now so a
        // fresh install becomes reachable without waiting for app open.
        runCatching {
            (application as ManulApplication).securePreferences.edit()
                .putString(RemotePushWakeup.PREF_FCM_TOKEN, token)
                .remove(RemotePushWakeup.PREF_FCM_TOKEN_REGISTERED)
                .commit()
        }.onFailure { Log.w("ManulRemotePush", "Could not store FCM token", it) }
        RemotePushWakeup.wake(this)
    }
}
