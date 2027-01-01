package com.manul.lock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.util.Log
import android.widget.Toast
import android.net.VpnService
import androidx.core.content.ContextCompat

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            try {
                ManulHomeLauncher.reconcileLockedBoot(context)
            } catch (error: SecurityException) {
                Log.e("ManulBoot", "Could not restore Home during locked boot", error)
            } catch (error: IllegalStateException) {
                Log.e("ManulBoot", "Could not restore Home during locked boot", error)
            }
            return
        }
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_USER_UNLOCKED
        ) return
        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager?.isUserUnlocked != true) return
        // First frame first: correct screen immediately from the
        // device-protected boot cache, before encrypted preferences,
        // schedules, VPN/watchdog/remote restarts or any sync. Schedule
        // refresh then corrects a window that changed while off.
        BootLaunch.launchOnBoot(context)
        ScheduleBoundaryReceiver.requestForceGeofenceRefresh(context)
        val pending = goAsync()
        Thread {
            try {
                restartBootServices(context)
            } finally {
                pending.finish()
            }
        }.start()
    }

    private fun restartBootServices(context: Context) {
        val app = context.applicationContext as? ManulApplication ?: return
        val preferences = app.securePreferences
        if (preferences.getBoolean("update_protections_lifted", false)) restoreUpdateProtections(context)
        runCatching { scheduleSupabaseMaintenanceEnd(context, preferences) }
        try {
            ManulHomeLauncher.reconcile(context, preferences)
        } catch (error: SecurityException) {
            Log.e("ManulBoot", "Could not restore the Manul Home launcher", error)
            app.recordLog("ERROR", "שחזור מפעיל מנעול לאחר אתחול נכשל: ${error.message}")
        } catch (error: IllegalStateException) {
            Log.e("ManulBoot", "Could not restore the Manul Home launcher", error)
            app.recordLog("ERROR", "שחזור מפעיל מנעול לאחר אתחול נכשל: ${error.message}")
        }
        if (preferences.getBoolean("mobile_data", false) &&
            requestMobileDataOff(context) != MobileDataAttempt.DISABLED
        ) {
            app.recordLog("WARN", "לא אומת כיבוי נתונים סלולריים לאחר האתחול; יש לבדוק במכשיר.")
        }
        if (preferences.getBoolean(AccessibilityWatchdogService.ENABLED, false)) {
            try {
                context.startForegroundService(Intent(context, AccessibilityWatchdogService::class.java))
            } catch (error: IllegalStateException) {
                Log.e("ManulBoot", "Could not restart accessibility watchdog", error)
                app.recordLog("ERROR", "הפעלת ניטור הנגישות לאחר אתחול נכשלה: ${error.message}")
            } catch (error: SecurityException) {
                Log.e("ManulBoot", "Could not restart accessibility watchdog", error)
                app.recordLog("ERROR", "הפעלת ניטור הנגישות לאחר אתחול נכשלה: ${error.message}")
            }
        }
        if (preferences.getBoolean("watermark", false)) {
            try {
                context.startForegroundService(Intent(context, WatermarkOverlayService::class.java))
            } catch (error: IllegalStateException) {
                Log.e("ManulBoot", "Could not restart the watermark", error)
                app.recordLog("ERROR", "הפעלת סימן המים לאחר אתחול נכשלה: ${error.message}")
            } catch (error: SecurityException) {
                Log.e("ManulBoot", "Could not restart the watermark", error)
                app.recordLog("ERROR", "הפעלת סימן המים לאחר אתחול נכשלה: ${error.message}")
            }
        }
        if (preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)
        ) {
            if (VpnService.prepare(context) == null) {
                try {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, ManulVpnService::class.java).setAction(ManulVpnService.ACTION_START),
                    )
                } catch (error: IllegalStateException) {
                    Log.e("ManulBoot", "Could not restart DNS filtering VPN", error)
                    app.recordLog("ERROR", "הפעלת VPN מקומי לאחר אתחול נכשלה: ${error.message}")
                } catch (error: SecurityException) {
                    Log.e("ManulBoot", "Could not restart DNS filtering VPN", error)
                    app.recordLog("ERROR", "הפעלת VPN מקומי לאחר אתחול נכשלה: ${error.message}")
                }
            } else {
                app.recordLog("ERROR", "נדרשת הרשאת VPN להפעלה מחדש של VPN מקומי.")
            }
        }
        if (preferences.getString(SUPABASE_REMOTE_ROLE, null) == "managed") {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, SupabaseRemoteManagementService::class.java),
                )
            } catch (error: IllegalStateException) {
                Log.e("ManulBoot", "Could not restart Supabase remote management", error)
                app.recordLog("ERROR", "הפעלת ניהול Supabase לאחר אתחול נכשלה: ${error.message}")
            } catch (error: SecurityException) {
                Log.e("ManulBoot", "Could not restart Supabase remote management", error)
                app.recordLog("ERROR", "הפעלת ניהול Supabase לאחר אתחול נכשלה: ${error.message}")
            }
        }
        if (preferences.getBoolean("boot_message", false)) {
            val message = if (preferences.getBoolean("hebrew", true)) {
                "מנעול הופעלה לאחר אתחול המכשיר."
            } else {
                "Manul started after the device rebooted."
            }
            // restartBootServices runs on a background thread; Toast
            // needs the main looper.
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }
}
