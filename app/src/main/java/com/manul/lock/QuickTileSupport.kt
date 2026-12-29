package com.manul.lock

import android.Manifest
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import android.provider.Settings

/**
 * Shared diagnostics for the floating quick tiles.
 *
 * Root cause of the repeated "cannot enable from here" reports: several
 * tiles relied on grants Device/Profile Owner cannot give itself
 * (WRITE_SETTINGS is a special app-op, WRITE_SECURE_SETTINGS is a
 * development permission, and DevicePolicyManager.setGlobalSetting only
 * accepts a small whitelist that excludes airplane mode / low_power),
 * while every failure was swallowed by runCatching and reported as one
 * generic denial. These helpers check the real grant, try the owner
 * grant where Android allows it and verify by read-back, and log the
 * exact reason so the error log names what is missing.
 *
 * TileService is not a workaround for any of these tiles: it only lets
 * Manul publish its own Quick Settings tile and grants no power over
 * system Wi-Fi, mobile data, airplane mode, battery saver or hotspot.
 */
internal object QuickTileSupport {

    fun isDeviceOwner(context: Context): Boolean = runCatching {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as DevicePolicyManager
        dpm.isDeviceOwnerApp(context.packageName)
    }.getOrDefault(false)

    fun isOwner(context: Context): Boolean = runCatching {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as DevicePolicyManager
        dpm.isDeviceOwnerApp(context.packageName) ||
            dpm.isProfileOwnerApp(context.packageName)
    }.getOrDefault(false)

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * True only when WRITE_SECURE_SETTINGS really reads back granted.
     * Owner grant is attempted first (some builds accept it for the
     * development permission); never assumed. Without it, airplane /
     * battery-saver tiles honestly report the missing installer grant.
     */
    fun ensureWriteSecureSettings(context: Context): Boolean {
        if (hasWriteSecureSettings(context)) return true
        if (isOwner(context)) {
            runCatching {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
                    as DevicePolicyManager
                dpm.setPermissionGrantState(
                    manulAdminComponent(context),
                    context.packageName,
                    Manifest.permission.WRITE_SECURE_SETTINGS,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
                )
            }
        }
        return hasWriteSecureSettings(context)
    }

    fun canWriteSettings(context: Context): Boolean =
        runCatching { Settings.System.canWrite(context) }.getOrDefault(false)

    /**
     * True only when Settings.System.canWrite really reads back true.
     * Owner grant is attempted, never assumed: setPermissionGrantState
     * is a runtime-permission API and silently does nothing for the
     * WRITE_SETTINGS app-op on many builds.
     */
    fun ensureWriteSettings(context: Context): Boolean {
        if (canWriteSettings(context)) return true
        if (isOwner(context)) {
            runCatching {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
                    as DevicePolicyManager
                dpm.setPermissionGrantState(
                    manulAdminComponent(context),
                    context.packageName,
                    Manifest.permission.WRITE_SETTINGS,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
                )
            }
        }
        return canWriteSettings(context)
    }

    fun hasRestriction(context: Context, restriction: String): Boolean =
        runCatching {
            (context.getSystemService(Context.USER_SERVICE) as? UserManager)
                ?.hasUserRestriction(restriction) == true
        }.getOrDefault(false)

    fun isLockTaskActive(context: Context): Boolean = runCatching {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE)
            as ActivityManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            activityManager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        } else {
            @Suppress("DEPRECATION")
            activityManager.isInLockTaskMode
        }
    }.getOrDefault(false)

    /**
     * Opens Android's floating connectivity panel (Wi-Fi / mobile data /
     * airplane toggles above Manul) on Android 10+. Never from Lock
     * Task: the Settings package is not allowlisted there, so the start
     * would fail or become an escape hatch; the caller explains instead.
     */
    fun openConnectivityPanel(context: Context, wifiOnly: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        if (isLockTaskActive(context)) return false
        return runCatching {
            val action = if (wifiOnly) {
                Settings.Panel.ACTION_WIFI
            } else {
                Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            }
            context.startActivity(
                Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.getOrDefault(false)
    }

    /** Logs one precise, sanitized tile failure for the error log. */
    fun logFailure(
        context: Context,
        tile: String,
        target: Boolean?,
        reason: String,
        error: Throwable? = null,
    ) {
        val detail = buildString {
            append("אריח $tile נכשל")
            if (target != null) append(if (target) " בהפעלה" else " בכיבוי")
            append(": $reason")
            append(" [Android ${Build.VERSION.SDK_INT}")
            append(", deviceOwner=${isDeviceOwner(context)}")
            append(", owner=${isOwner(context)}")
            append(", writeSettings=${canWriteSettings(context)}")
            append(", writeSecureSettings=${hasWriteSecureSettings(context)}")
            if (error != null) {
                append(", ${error.javaClass.simpleName}: ${error.message}")
            }
            append("]")
        }
        runCatching {
            (context.applicationContext as? ManulApplication)
                ?.recordLog("ERROR", detail)
        }
    }
}

/** Pure decision used by tests: which grant a secure-setting tile lacks. */
internal fun secureSettingTileBlocker(
    hasWriteSecureSettings: Boolean,
    blockedByRestriction: Boolean,
): String? = when {
    blockedByRestriction -> "blocked_by_restriction"
    !hasWriteSecureSettings -> "missing_write_secure_settings"
    else -> null
}
