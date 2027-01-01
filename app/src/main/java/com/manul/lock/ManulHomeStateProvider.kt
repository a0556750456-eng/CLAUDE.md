package com.manul.lock

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ApplicationInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * Signature-protected state link to the separate Manul Home app
 * (com.manul.home, same signing key). Manul stays the brain:
 * blocking, hiding, suspension, schedules and location all resolve
 * here; Home renders the result compacted, with no hole or sign
 * revealing a hidden app; stored places return exactly on unhide.
 * Protocol 1: rows of (package, protocol) for currently blocked apps.
 */
internal class ManulHomeStateProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    /**
     * Manifest read/write permissions do not cover call(), so verify
     * the caller explicitly: only Manul itself or an app holding the
     * signature-level HOME_STATE permission (the separate Home app,
     * same signing key) may read state or trigger owner actions.
     */
    private fun callerAllowed(): Boolean {
        val ctx = context ?: return false
        if (android.os.Binder.getCallingUid() == android.os.Process.myUid()) return true
        return ctx.checkCallingPermission("com.manul.permission.HOME_STATE") ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val cursor = MatrixCursor(arrayOf("package", "protocol"))
        if (!callerAllowed()) return cursor
        val ctx = context ?: return cursor
        val blocked = mutableSetOf<String>()
        blocked += manulHiddenAppRecords(ctx).map { it.packageName }
        runCatching {
            @Suppress("DEPRECATION")
            val apps = ctx.packageManager.getInstalledApplications(0)
            apps.forEach { info ->
                val suspended = info.flags and ApplicationInfo.FLAG_SUSPENDED != 0
                if (!info.enabled || suspended) blocked += info.packageName
            }
        }
        blocked.forEach { pkg -> cursor.addRow(arrayOf<Any>(pkg, 1)) }
        return cursor
    }

    /**
     * Device Owner actions Manul can really perform for the separate
     * Home app. No fake SystemUI/shade/lockscreen replacement:
     * Android does not allow that even for Device Owner.
     */
    override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle {
        val result = android.os.Bundle()
        if (!callerAllowed()) return result
        val ctx = context ?: return result
        if (method == "foreground_mode") {
            // Internal kiosk/console mode currently foreground, if
            // any. The separate Home uses this to close itself
            // instead of stacking over the kiosk.
            val prefs = (ctx.applicationContext as? ManulApplication)?.securePreferences
            result.putString(
                "mode",
                prefs?.let { ManulHomeLauncher.currentMode(it) },
            )
            return result
        }
        if (method != "apply_managed_home") return result
        val dpm = ctx.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        val admin = manulAdminComponent(ctx)
        val isOwner = dpm?.isDeviceOwnerApp(ctx.packageName) == true
        result.putBoolean("device_owner", isOwner)
        if (!isOwner || dpm == null) return result
        // Manul is Device Owner, the separate Home app is not: Manul
        // clears competing vendor/internal-launcher preferences and
        // sets com.manul.home, unless an internal kiosk/launcher mode
        // is active and must be turned off first.
        val (competing, preferred) = ManulHomeLauncher.applySeparateHomeAsOwner(ctx)
        result.putString("competing_mode", competing)
        result.putString("current_home_package", ManulHomeLauncher.currentHomePackage(ctx))
        result.putBoolean("home_preferred", preferred)
        runCatching {
            dpm.setUninstallBlocked(admin, "com.manul.home", true)
            result.putBoolean("uninstall_blocked", true)
        }
        // Regular Home is not kiosk: do not put Manul Home in Lock
        // Task. With LOCK_TASK_FEATURE_NONE left from a kiosk mode,
        // that killed the system Recents/Overview screen. Restore
        // Recents features instead; Manul Home itself stays out of
        // Recents via its manifest.
        ManulHomeLauncher.restoreRecentsFeatures(ctx)
        result.putBoolean("recents_restored", true)
        return result
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.manul.home_state"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
