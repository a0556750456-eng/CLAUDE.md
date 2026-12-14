package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.manul.lock.launcher.ManulHomeActivity

internal object ManulHomeLauncher {
    const val SINGLE_KIOSK_ACTIVE = "stage9_single_kiosk_active"
    const val MULTI_KIOSK_ACTIVE = "stage9_multi_kiosk_active"
    const val CONSOLE_ENABLED = "stage9_console_enabled"
    const val SINGLE_KIOSK_TARGET = "stage9_single_kiosk_target"
    const val SINGLE_KIOSK_WEBSITE = "stage9_single_kiosk_website"
    const val SCHEDULED_HOME_MODE = "stage10_scheduled_home_mode"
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
        if (enabled) activate(context)
    }

    private fun homeFilter() = IntentFilter(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
        addCategory(Intent.CATEGORY_DEFAULT)
    }

    private fun stockHomePackages(context: Context): List<String> =
        context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapNotNull { it.activityInfo?.packageName }
            .filter { it != context.packageName }
            .distinct()

    fun isDefaultHome(context: Context): Boolean {
        val resolved = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        return resolved?.activityInfo?.packageName == context.packageName
    }

    /** Makes Manul the Home app (silently as Device Owner, otherwise via the system chooser) and opens it. */
    fun activate(context: Context) {
        val home = ComponentName(context, ManulHomeActivity::class.java)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isDeviceOwnerApp(context.packageName)) {
            val admin = manulAdminComponent(context)
            stockHomePackages(context).forEach { dpm.clearPackagePersistentPreferredActivities(admin, it) }
            dpm.addPersistentPreferredActivity(admin, homeFilter(), home)
            context.startActivity(launcherIntent(context))
            return
        }
        context.startActivity(launcherIntent(context))
        if (isDefaultHome(context)) return
        val prompt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roles = context.getSystemService(Context.ROLE_SERVICE) as RoleManager
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME)) roles.createRequestRoleIntent(RoleManager.ROLE_HOME) else null
        } else null
        val intent = (prompt ?: Intent(Settings.ACTION_HOME_SETTINGS)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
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
                dpm.addPersistentPreferredActivity(admin, homeFilter(), home)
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
            preferences.getBoolean(CONSOLE_ENABLED, false) ||
            preferences.getString(SCHEDULED_HOME_MODE, null)?.let { it != "NORMAL" } == true

    fun launcherIntent(context: Context): Intent =
        Intent(context, ManulHomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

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
