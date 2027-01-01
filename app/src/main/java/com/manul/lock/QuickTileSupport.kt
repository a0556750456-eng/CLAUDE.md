package com.manul.lock

import android.Manifest
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.NotificationManager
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
 * generic denial. These helpers check the real grant by read-back (owner grant
 * attempts for these non-runtime permissions are a no-op at best
 * and can reset a granted app-op) and log the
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
     * It is signature|privileged|development, not a runtime
     * permission, so Device/Profile Owner cannot grant it to itself
     * (setPermissionGrantState is runtime-only); only the installer
     * pm grant provides it. Do not attempt an owner grant here: at
     * best it is a no-op, at worst it disturbs the installer grant.
     */
    fun ensureWriteSecureSettings(context: Context): Boolean =
        hasWriteSecureSettings(context)

    fun canWriteSettings(context: Context): Boolean =
        runCatching { Settings.System.canWrite(context) }.getOrDefault(false)

    /**
     * True only when Settings.System.canWrite really reads back true.
     * WRITE_SETTINGS is a signature|appop special access: the user
     * grants it on ACTION_MANAGE_WRITE_SETTINGS (All permissions >
     * Modify system settings) or the installer sets the app-op.
     * setPermissionGrantState is runtime-only and must not be called
     * for it, or the granted app-op can be reset to ignored.
     */
    fun ensureWriteSettings(context: Context): Boolean =
        canWriteSettings(context)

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

    /**
     * Opens the system hotspot/tethering settings. This is the honest
     * fallback when Android refuses a programmatic hotspot toggle
     * (API 36+ enforces TETHER_PRIVILEGED): the tile must not be a dead
     * button. Never from Lock Task: Settings is not allowlisted there
     * and opening it would be an escape hatch; the caller explains the
     * master-password exit instead.
     */
    fun openTetherSettings(context: Context): Boolean {
        if (isLockTaskActive(context)) return false
        for (action in tetherSettingsActions()) {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = runCatching {
                context.packageManager.resolveActivity(intent, 0)
            }.getOrNull()
            if (resolved == null) continue
            if (runCatching { context.startActivity(intent); true }
                    .getOrDefault(false)
            ) {
                return true
            }
        }
        return openConnectivityPanel(context, wifiOnly = false)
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

/** Grant a kiosk quick tile needs before it can really toggle. */
internal enum class KioskTileGrant {
    /** Installer/ADB WRITE_SECURE_SETTINGS (airplane, battery saver). */
    INSTALLER_WRITE_SECURE,
    /** Modify-system-settings app-op (hotspot, rotation). */
    WRITE_SETTINGS,
    /** Write-settings app-op, or owner setSystemSetting (brightness). */
    WRITE_SETTINGS_OR_OWNER,
    /** Device/Profile Owner silent toggle (Wi-Fi). */
    OWNER,
    /** Device Owner only (location, reboot). */
    DEVICE_OWNER,
    /** Signature MODIFY_PHONE_STATE / carrier privilege (cellular). */
    CARRIER,
    NOTIFICATION_POLICY,
    NOTIFICATION_LISTENER,
    ACCESSIBILITY,
    BLUETOOTH,
    CAMERA,
}

/** Read-back grant snapshot; pure decisions below take this, not Context. */
internal data class KioskTileGrants(
    val writeSecureSettings: Boolean = false,
    val writeSettings: Boolean = false,
    val owner: Boolean = false,
    val deviceOwner: Boolean = false,
    val carrier: Boolean = false,
    val notificationPolicy: Boolean = false,
    val notificationListener: Boolean = false,
    val accessibility: Boolean = false,
    val bluetooth: Boolean = false,
    val camera: Boolean = false,
)

/**
 * The grant [tileKey] is missing, or null when it can toggle.
 * Checked in kiosk settings before entering the mode, so a tile that
 * Android would refuse is warned about there (and hidden in the shade)
 * instead of failing on tap inside the kiosk. Runtime grants an owner
 * can give itself (Bluetooth/camera) count as present when owner.
 */
internal fun kioskTileMissingGrant(tileKey: String, grants: KioskTileGrants): KioskTileGrant? =
    when (tileKey) {
        "airplane", "battery_saver" ->
            KioskTileGrant.INSTALLER_WRITE_SECURE.takeUnless { grants.writeSecureSettings }
        "hotspot", "rotation" ->
            KioskTileGrant.WRITE_SETTINGS.takeUnless { grants.writeSettings }
        "brightness" ->
            KioskTileGrant.WRITE_SETTINGS_OR_OWNER
                .takeUnless { grants.writeSettings || grants.owner }
        "wifi" -> KioskTileGrant.OWNER.takeUnless { grants.owner }
        "location", "power" ->
            KioskTileGrant.DEVICE_OWNER.takeUnless { grants.deviceOwner }
        "cellular" -> KioskTileGrant.CARRIER.takeUnless { grants.carrier }
        "dnd" ->
            KioskTileGrant.NOTIFICATION_POLICY.takeUnless { grants.notificationPolicy }
        "media", "notifications" ->
            KioskTileGrant.NOTIFICATION_LISTENER.takeUnless { grants.notificationListener }
        "screenshot" ->
            KioskTileGrant.ACCESSIBILITY.takeUnless { grants.accessibility }
        "bluetooth" ->
            KioskTileGrant.BLUETOOTH.takeUnless { grants.bluetooth || grants.owner }
        "flashlight" ->
            KioskTileGrant.CAMERA.takeUnless { grants.camera || grants.owner }
        else -> null
    }

/**
 * True when a tile missing [grant] must not appear in the kiosk shade:
 * the grant cannot be obtained from inside the kiosk. Runtime
 * Bluetooth/camera stay visible — they can still be requested there.
 */
internal fun kioskTileHiddenInShade(grant: KioskTileGrant?): Boolean = when (grant) {
    null, KioskTileGrant.BLUETOOTH, KioskTileGrant.CAMERA -> false
    else -> true
}

internal fun kioskTileGrantLabel(grant: KioskTileGrant, hebrew: Boolean): String =
    when (grant) {
        KioskTileGrant.INSTALLER_WRITE_SECURE ->
            if (hebrew) "חסרה הרשאת מתקין" else "Installer grant missing"
        KioskTileGrant.WRITE_SETTINGS, KioskTileGrant.WRITE_SETTINGS_OR_OWNER ->
            if (hebrew) "חסרה הרשאת שינוי הגדרות מערכת" else "Modify system settings missing"
        KioskTileGrant.OWNER ->
            if (hebrew) "דורש מנהל מערכת" else "Needs Device/Profile Owner"
        KioskTileGrant.DEVICE_OWNER ->
            if (hebrew) "דורש Device Owner" else "Needs Device Owner"
        KioskTileGrant.CARRIER ->
            if (hebrew) "Android לא מאפשרת לאפליקציה" else "Android blocks apps from this"
        KioskTileGrant.NOTIFICATION_POLICY ->
            if (hebrew) "חסרה גישת נא לא להפריע" else "Do Not Disturb access missing"
        KioskTileGrant.NOTIFICATION_LISTENER ->
            if (hebrew) "חסרה גישה להתראות" else "Notification access missing"
        KioskTileGrant.ACCESSIBILITY ->
            if (hebrew) "שירות הנגישות כבוי" else "Accessibility service is off"
        KioskTileGrant.BLUETOOTH ->
            if (hebrew) "חסרה הרשאת Bluetooth" else "Bluetooth permission missing"
        KioskTileGrant.CAMERA ->
            if (hebrew) "חסרה הרשאת מצלמה" else "Camera permission missing"
    }

/** The one installer instruction, shown once — not per tile. */
internal fun kioskTileInstallerHint(hebrew: Boolean): String =
    if (hebrew) "אריחים עם ״חסרה הרשאת מתקין״: הרץ את מתקין מנעול פעם אחת והם יעבדו."
    else "Tiles marked \"installer grant missing\": run the Manul installer once and they will work."

/** Live read-back of every grant the tiles need; no grant attempts. */
internal fun readKioskTileGrants(context: Context): KioskTileGrants {
    val bluetoothPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Manifest.permission.BLUETOOTH_CONNECT
    } else {
        Manifest.permission.BLUETOOTH
    }
    return KioskTileGrants(
        writeSecureSettings = QuickTileSupport.hasWriteSecureSettings(context),
        writeSettings = QuickTileSupport.canWriteSettings(context),
        owner = QuickTileSupport.isOwner(context),
        deviceOwner = QuickTileSupport.isDeviceOwner(context),
        carrier = context.checkSelfPermission(Manifest.permission.MODIFY_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED,
        notificationPolicy = runCatching {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .isNotificationPolicyAccessGranted
        }.getOrDefault(false),
        notificationListener = ManulMediaNotificationListener.hasAccess(context),
        accessibility = runCatching {
            isManulAccessibilityServiceEnabled(context, AppLockAccessibilityService::class.java)
        }.getOrDefault(false),
        bluetooth = context.checkSelfPermission(bluetoothPermission) ==
            PackageManager.PERMISSION_GRANTED,
        camera = context.checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED,
    )
}

/**
 * Settings actions that land on the hotspot/tethering screen, best
 * first. `android.settings.TETHER_SETTINGS` is honoured by AOSP and
 * the major OEM skins (Xiaomi/Samsung included) even though it is not
 * a public Settings constant on every release; wireless settings is
 * the documented fallback.
 */
internal fun tetherSettingsActions(): List<String> = listOf(
    "android.settings.TETHER_SETTINGS",
    Settings.ACTION_WIRELESS_SETTINGS,
)
