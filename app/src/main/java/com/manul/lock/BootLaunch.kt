package com.manul.lock

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.manul.lock.launcher.ManulHomeActivity

/**
 * Opens Manul immediately when the device finishes booting.
 *
 * A launcher/kiosk mode opens the Manul Home screen (never the regular
 * settings UI, which would break the kiosk); otherwise the main app
 * opens. Android 10+ restricts background activity starts, so when the
 * direct start may be blocked (no overlay permission) a full-screen
 * intent notification is posted as the entry point and cancelled as
 * soon as either Manul screen actually opens.
 */
object BootLaunch {
    private const val TAG = "ManulBootLaunch"
    private const val CHANNEL_ID = "manul_boot_launch"
    const val NOTIFICATION_ID = 0xB007

    fun launchOnBoot(context: Context, preferences: SharedPreferences) {
        runCatching {
            val modeActive = ManulHomeLauncher.currentMode(preferences) != null
            val target = if (modeActive) ManulHomeActivity::class.java else MainActivity::class.java
            val intent = Intent(context, target).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            val directStartAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                Settings.canDrawOverlays(context)
            if (!directStartAllowed) {
                postFullScreenFallback(context, intent)
            }
            // Best effort: with an exemption (overlay permission, older
            // Android, some OEM/device-owner builds) this opens Manul
            // immediately; otherwise the full-screen notification does.
            context.startActivity(intent)
        }.onFailure { Log.w(TAG, "Could not open Manul on boot", it) }
    }

    fun cancelFallback(context: Context) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(NOTIFICATION_ID)
        }
    }

    private fun postFullScreenFallback(context: Context, intent: Intent) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "פתיחת מנעול בהדלקה",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply { description = "פותח את מנעול מיד כשהמכשיר נדלק" },
            )
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_manul)
            .setContentTitle("מנעול")
            .setContentText("פותח את מנעול…")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setAutoCancel(true)
            .setTimeoutAfter(20_000L)
            .setContentIntent(pendingIntent)
            .setFullScreenIntent(pendingIntent, true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}
