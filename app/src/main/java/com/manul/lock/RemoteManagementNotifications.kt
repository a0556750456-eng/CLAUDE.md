package com.manul.lock

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject

internal object RemoteManagementNotifications {
    const val CHAT_CHANNEL_ID = "manul_remote_chat"
    const val CHANGES_CHANNEL_ID = "manul_remote_changes"
    const val SERVICE_CHANNEL_ID = "manul_remote_service"
    const val PAIRING_CHANNEL_ID = "manul_remote_pairing"

    const val PREF_CHAT_ENABLED = "supabase_notify_chat"
    const val PREF_CHANGES_ENABLED = "supabase_notify_changes"
    const val PREF_NOTIFIED_PAIRING_REQUESTS = "supabase_notified_pairing_request_ids"

    fun createChannels(context: Context, hebrew: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(
                    CHAT_CHANNEL_ID,
                    if (hebrew) "הודעות צ'אט" else "Chat messages",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply { description = if (hebrew) "הודעות בין המנהל למכשיר המנוהל" else "Messages between administrator and managed device" },
                NotificationChannel(
                    CHANGES_CHANNEL_ID,
                    if (hebrew) "שינויים בהגדרות" else "Settings changes",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { description = if (hebrew) "דיווח כאשר משתנות הגדרות במכשיר המנוהל" else "Reports when settings change on the managed device" },
                NotificationChannel(
                    PAIRING_CHANNEL_ID,
                    if (hebrew) "בקשות צימוד ואישור" else "Pairing and approval requests",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply { description = if (hebrew) "בקשות של מנהלים להתחבר למכשיר. כל בקשה דורשת אישור מפורש במכשיר." else "Administrator pairing requests. Every request requires explicit approval on this device." },
                NotificationChannel(
                    SERVICE_CHANNEL_ID,
                    if (hebrew) "סנכרון ניהול מרחוק" else "Remote management sync",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            ),
        )
    }

    fun showPairingRequest(
        context: Context,
        deviceId: String,
        requestId: String,
        adminName: String,
        hebrew: Boolean,
    ): Boolean {
        val title = if (hebrew) "בקשת צימוד חדשה" else "New pairing request"
        val message = if (hebrew) {
            "${adminName.ifBlank { "מנהל" }} מבקש להתחבר למכשיר. יש לפתוח את מנעול ולאשר או לדחות את הבקשה."
        } else {
            "${adminName.ifBlank { "Administrator" }} wants to pair with this device. Open Manul to approve or reject the request."
        }
        return show(
            context,
            PAIRING_CHANNEL_ID,
            "pairing-$deviceId-$requestId",
            title,
            message,
            hebrew,
        )
    }

    fun showChat(
        context: Context,
        preferences: SharedPreferences,
        stableId: String,
        title: String,
        message: String,
        hebrew: Boolean,
    ) {
        if (!preferences.getBoolean(PREF_CHAT_ENABLED, true)) return
        show(context, CHAT_CHANNEL_ID, stableId, title, message, hebrew)
    }

    fun showSettingsChange(
        context: Context,
        preferences: SharedPreferences,
        stableId: String,
        title: String,
        message: String,
        hebrew: Boolean,
    ) {
        if (!preferences.getBoolean(PREF_CHANGES_ENABLED, true)) return
        show(context, CHANGES_CHANNEL_ID, stableId, title, message, hebrew)
    }

    private fun show(
        context: Context,
        channelId: String,
        stableId: String,
        title: String,
        message: String,
        hebrew: Boolean,
    ): Boolean {
        createChannels(context, hebrew)
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val openApp = PendingIntent.getActivity(
            context,
            stableId.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_manul)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()
        NotificationManagerCompat.from(context).notify(stableId.hashCode(), notification)
        return true
    }

    fun changedSections(before: JSONObject, after: JSONObject, hebrew: Boolean): List<String> {
        val labels = linkedMapOf(
            "protections" to if (hebrew) "הגנות מערכת" else "system protections",
            "guard_rules" to if (hebrew) "כללי הגנה" else "guard rules",
            "appearance" to if (hebrew) "תצוגה והעדפות" else "display preferences",
            "remote" to if (hebrew) "ניהול מרחוק" else "remote management",
        )
        return labels.filterKeys { key ->
            before.optJSONObject(key)?.toString() != after.optJSONObject(key)?.toString()
        }.values.toList()
    }
}
