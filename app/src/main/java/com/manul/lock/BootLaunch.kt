package com.manul.lock

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.manul.lock.launcher.ManulHomeActivity

/**
 * Fast boot entry point.
 *
 * The first screen is chosen only from the device-protected boot cache
 * (resolved/manual Home mode + validity), never from encrypted
 * preferences, the schedule database, network/sync or an app scan. Those
 * run after the screen is already up: ScheduleBoundaryReceiver refreshes
 * automation asynchronously and switches the screen if a schedule window
 * started or ended while the device was off.
 *
 * Android limits background activity starts on Android 10+. Without an
 * exemption (overlay permission, Device Owner, default-Home status on
 * some builds) the direct start can be blocked, so a full-screen-intent
 * notification is posted as the entry point and cancelled as soon as a
 * Manul screen opens. Before the first unlock no activity can open at
 * all; LOCKED_BOOT_COMPLETED only aligns the silent owner Home policy.
 */
object BootLaunch {
    private const val TAG = "ManulBootLaunch"
    private const val CHANNEL_ID = "manul_boot_launch"
    const val NOTIFICATION_ID = 0xB007
    const val EXTRA_BOOT_FAST = "com.manul.lock.extra.BOOT_FAST"

    internal enum class BootTarget { INTERNAL_HOME, SEPARATE_HOME, HOME_SETTINGS, NONE }

    /**
     * Boot must never hijack a Home screen Manul does not own. With no
     * internal launcher mode, Manul stays in the background and only its
     * services restart; the separate Manul Home app (or the user's own
     * launcher) remains in front. This also fixes the emulator race where
     * BOOT_COMPLETED / USER_UNLOCKED arrived after Manul Home was already
     * opened and Manul jumped over it into MainActivity.
     */
    internal fun bootTarget(
        mode: String?,
        defaultHomePackage: String?,
        homeLayerDesired: Boolean = false,
    ): BootTarget = when {
        mode != null -> BootTarget.INTERNAL_HOME
        defaultHomePackage == "com.manul.home" -> BootTarget.SEPARATE_HOME
        // Regular/separate layer on but another Home is default (manual
        // change or lost role): surface the exact Home choice instead
        // of silently cancelling the layer or hijacking Home.
        homeLayerDesired -> BootTarget.HOME_SETTINGS
        defaultHomePackage == "com.manul.lock" -> BootTarget.HOME_SETTINGS
        else -> BootTarget.NONE
    }

    private fun defaultHomePackage(context: Context): String? = runCatching {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(home, 0)?.activityInfo?.packageName
    }.getOrNull()

    fun launchOnBoot(context: Context) {
        runCatching {
            val mode = ManulHomeLauncher.bootCachedMode(context)
            if (ManulHomeLauncher.isOwner(context)) {
                ManulHomeLauncher.applyOwnerHomeState(context, active = mode != null)
            }
            val target = bootTarget(
                mode,
                defaultHomePackage(context),
                ManulHomeLauncher.homeLayerDesired(context),
            )
            if (target == BootTarget.NONE) return
            val intent = when (target) {
                BootTarget.INTERNAL_HOME -> Intent(context, ManulHomeActivity::class.java)
                    .putExtra(ManulHomeActivity.EXTRA_BOOT_FAST, true)
                BootTarget.SEPARATE_HOME -> Intent().setComponent(
                    ComponentName("com.manul.home", "com.manul.home.HomeActivity"),
                ).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                BootTarget.HOME_SETTINGS -> {
                    // Leftover default, no mode, no ownership: do not
                    // silently keep the regular Home taken over.
                    Intent(Settings.ACTION_HOME_SETTINGS)
                }
                BootTarget.NONE -> return
            }.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            val directStartAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                Settings.canDrawOverlays(context) ||
                ManulHomeLauncher.isOwner(context) ||
                ((mode != null && ManulHomeLauncher.isDefaultHome(context)) || target == BootTarget.SEPARATE_HOME)
            if (!directStartAllowed) {
                postFullScreenFallback(context, intent)
            }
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
