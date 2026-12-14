package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import com.manul.lock.launcher.ManulHomeActivity

internal object ManulHomeLauncher {
    const val SINGLE_KIOSK_ACTIVE = "stage9_single_kiosk_active"
    const val MULTI_KIOSK_ACTIVE = "stage9_multi_kiosk_active"
    const val CONSOLE_ENABLED = "stage9_console_enabled"
    const val SINGLE_KIOSK_TARGET = "stage9_single_kiosk_target"
    const val SINGLE_KIOSK_WEBSITE = "stage9_single_kiosk_website"
    private const val STRICT_KIOSK = "stage9_strict_kiosk"

    fun setMode(
        context: Context,
        preferences: SharedPreferences,
        mode: String,
        enabled: Boolean,
    ) {
        val key = when (mode) {
            SINGLE_KIOSK_ACTIVE -> SINGLE_KIOSK_ACTIVE
            MULTI_KIOSK_ACTIVE -> MULTI_KIOSK_ACTIVE
            CONSOLE_ENABLED -> CONSOLE_ENABLED
            else -> error("Unknown Manul home mode: $mode")
        }
        check(preferences.edit().putBoolean(key, enabled).commit()) {
            "Could not save Manul home mode."
        }
        reconcile(context, preferences)
    }

    fun reconcile(context: Context, preferences: SharedPreferences): Boolean {
        val active = isActive(preferences)
        val home = ComponentName(context, ManulHomeActivity::class.java)
        context.packageManager.setComponentEnabledSetting(
            home,
            if (active) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isDeviceOwnerApp(context.packageName)) {
            val admin = manulAdminComponent(context)
            if (active) {
                val homeFilter = IntentFilter(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addCategory(Intent.CATEGORY_DEFAULT)
                }
                dpm.addPersistentPreferredActivity(admin, homeFilter, home)
                if (preferences.getBoolean(STRICT_KIOSK, false)) {
                    dpm.setLockTaskPackages(admin, allowedLockTaskPackages(context, preferences))
                }
            } else {
                dpm.clearPackagePersistentPreferredActivities(admin, context.packageName)
                dpm.setLockTaskPackages(admin, emptyArray())
            }
        }
        if (!active) {
            context.sendBroadcast(
                Intent(ManulHomeActivity.ACTION_STOP_LOCK_TASK).setPackage(context.packageName),
            )
        }
        return active
    }

    fun isActive(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(SINGLE_KIOSK_ACTIVE, false) ||
            preferences.getBoolean(MULTI_KIOSK_ACTIVE, false) ||
            preferences.getBoolean(CONSOLE_ENABLED, false)

    fun launcherIntent(context: Context): Intent =
        Intent(context, ManulHomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun stockHomeIntent(): Intent =
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun allowedLockTaskPackages(
        context: Context,
        preferences: SharedPreferences,
    ): Array<String> {
        val allowed = mutableSetOf(context.packageName)
        preferences.getString(SINGLE_KIOSK_TARGET, null)
            ?.takeIf(String::isNotBlank)
            ?.let(allowed::add)
        preferences.getStringSet("stage9_multi_apps", emptySet())
            ?.let(allowed::addAll)
        return allowed.toTypedArray()
    }
}
