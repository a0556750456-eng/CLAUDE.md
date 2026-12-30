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
 * here; Home only renders the result, leaving exact empty slots.
 * Protocol 1: rows of (package, protocol) for currently blocked apps.
 */
internal class ManulHomeStateProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val cursor = MatrixCursor(arrayOf("package", "protocol"))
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
        val ctx = context ?: return result
        if (method != "apply_managed_home") return result
        val dpm = ctx.getSystemService(android.app.admin.DevicePolicyManager::class.java)
        val admin = manulAdminComponent(ctx)
        val isOwner = dpm?.isDeviceOwnerApp(ctx.packageName) == true
        result.putBoolean("device_owner", isOwner)
        if (!isOwner || dpm == null) return result
        runCatching {
            val filter = android.content.IntentFilter(android.content.Intent.ACTION_MAIN).apply {
                addCategory(android.content.Intent.CATEGORY_HOME)
                addCategory(android.content.Intent.CATEGORY_DEFAULT)
            }
            dpm.addPersistentPreferredActivity(
                admin, filter,
                android.content.ComponentName("com.manul.home", "com.manul.home.HomeActivity"),
            )
            // Verify against the real resolved HOME activity; never
            // report success just because the call did not throw.
            val resolved = ctx.packageManager.resolveActivity(
                android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_HOME),
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
            )?.activityInfo?.packageName
            result.putString("current_home_package", resolved)
            result.putBoolean("home_preferred", resolved == "com.manul.home")
        }
        runCatching {
            dpm.setUninstallBlocked(admin, "com.manul.home", true)
            result.putBoolean("uninstall_blocked", true)
        }
        runCatching {
            // Lock Task may include the separate Home app; the shade
            // itself stays SystemUI and is only disabled in managed
            // lock-task through official features, never faked.
            val existing = dpm.getLockTaskPackages(admin).toMutableSet()
            existing += "com.manul.home"
            dpm.setLockTaskPackages(admin, existing.toTypedArray())
            result.putBoolean("lock_task_home", true)
        }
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
