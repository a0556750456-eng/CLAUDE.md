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
