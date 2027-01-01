package com.manul.lock

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.io.InputStream
import java.io.OutputStream

// Hard caps so a hostile or corrupt archive cannot fill storage or
// wedge Manul: 1 GiB total payload, at most 128 split APKs.
private const val MAX_INSTALL_BYTES = 1024L * 1024 * 1024
private const val MAX_ARCHIVE_APKS = 128

private fun copyCapped(input: InputStream, output: OutputStream, already: Long): Long {
    val buffer = ByteArray(64 * 1024)
    var total = already
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > MAX_INSTALL_BYTES) throw IllegalStateException("הקובץ גדול מדי להתקנה דרך מנעול.")
        output.write(buffer, 0, read)
    }
    return total
}

fun installSelectedApk(context: Context, apkUri: Uri) {
    installSelectedPackageArchive(context, apkUri)
}

fun installSelectedPackageArchive(context: Context, uri: Uri) {
    val name = uri.lastPathSegment.orEmpty().lowercase()
    val isArchive = name.endsWith(".apks") || name.endsWith(".xapk") || name.endsWith(".apkm")
    val mimeType = context.contentResolver.getType(uri)
        ?: if (isArchive) "application/octet-stream" else "application/vnd.android.package-archive"

    if (isArchive || mimeType == "application/octet-stream" && name.endsWith(".apk").not()) {
        installArchive(context, uri)
    } else {
        installSingleApk(context, uri)
    }
}

private fun installSingleApk(context: Context, apkUri: Uri) {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    configureSessionParams(context, params)

    val sessionId = installer.createSession(params)
    try {
        installer.openSession(sessionId).use { session ->
            val input = context.contentResolver.openInputStream(apkUri)
                ?: throw IllegalStateException("Could not read the selected APK")
            input.use {
                session.openWrite("selected-app.apk", 0, -1).use { output ->
                    copyCapped(it, output, 0)
                    session.fsync(output)
                }
            }
            val statusIntent = Intent(context, UpdateInstallReceiver::class.java)
                .setAction(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
                .putExtra(UpdateInstallReceiver.EXTRA_INSTALL_KIND, UpdateInstallReceiver.KIND_APP)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val callback = PendingIntent.getBroadcast(context, sessionId, statusIntent, flags)
            session.commit(callback.intentSender)
        }
    } catch (error: Exception) {
        installer.abandonSession(sessionId)
        throw error
    }
}

private fun installArchive(context: Context, archiveUri: Uri) {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    configureSessionParams(context, params)
    val sessionId = installer.createSession(params)
    try {
        installer.openSession(sessionId).use { session ->
            context.contentResolver.openInputStream(archiveUri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    var entry: ZipEntry? = zip.nextEntry
                    var apkCount = 0
                    var totalBytes = 0L
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.lowercase().endsWith(".apk")) {
                            // Index-prefix: archives can contain the same
                            // basename in different folders (e.g. two
                            // base.apk splits); openWrite with a duplicate
                            // name would overwrite the earlier split.
                            val fileName = "$apkCount-" +
                                entry.name.substringAfterLast('/').ifBlank { "split.apk" }
                            if (apkCount >= MAX_ARCHIVE_APKS) throw IllegalStateException("הארכיון מכיל יותר מדי קבצים.")
                            session.openWrite(fileName, 0, -1).use { output ->
                                totalBytes = copyCapped(zip, output, totalBytes)
                                session.fsync(output)
                            }
                            apkCount++
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                    if (apkCount == 0) {
                        throw IllegalStateException("הארכיון לא מכיל קבצי APK.")
                    }
                }
            } ?: throw IllegalStateException("לא ניתן לקרוא את הארכיון.")

            val statusIntent = Intent(context, UpdateInstallReceiver::class.java)
                .setAction(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
                .putExtra(UpdateInstallReceiver.EXTRA_INSTALL_KIND, UpdateInstallReceiver.KIND_APP)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val callback = PendingIntent.getBroadcast(context, sessionId, statusIntent, flags)
            session.commit(callback.intentSender)
        }
    } catch (error: Exception) {
        installer.abandonSession(sessionId)
        throw error
    }
}

internal fun isDeepSystemManager(context: Context): Boolean {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    return dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName)
}

internal fun configureSilentSessionParams(
    context: Context,
    params: PackageInstaller.SessionParams,
    silentWhenOwner: Boolean = true,
) {
    val owner = silentWhenOwner && isDeepSystemManager(context)
    if (owner) {
        // Policy installs by a Device/Profile Owner commit silently, with no
        // user confirmation dialog, on every Android version Manul supports.
        params.setInstallReason(PackageManager.INSTALL_REASON_POLICY)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        params.setRequireUserAction(
            if (owner) {
                PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
            } else {
                PackageInstaller.SessionParams.USER_ACTION_REQUIRED
            },
        )
    }
}

private fun configureSessionParams(context: Context, params: PackageInstaller.SessionParams) {
    configureSilentSessionParams(context, params)
}

/**
 * Uninstalls [packageName] silently when Manul is Device/Profile Owner.
 * Without deep management Android requires the regular confirmation screen,
 * so we fall back to it gracefully. Returns true when the silent path ran.
 */
fun uninstallAppSilentlyOrPrompt(context: Context, packageName: String): Boolean {
    if (!isDeepSystemManager(context)) {
        context.startActivity(
            Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return false
    }
    val statusIntent = Intent(context, UpdateInstallReceiver::class.java)
        .setAction(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
        .putExtra(UpdateInstallReceiver.EXTRA_INSTALL_KIND, UpdateInstallReceiver.KIND_APP)
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    val callback = PendingIntent.getBroadcast(
        context,
        packageName.hashCode(),
        statusIntent,
        flags,
    )
    context.packageManager.packageInstaller.uninstall(packageName, callback.intentSender)
    return true
}
